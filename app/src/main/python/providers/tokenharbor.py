"""Stateless TokenHarbor wire transport: text and typed function calls, no execution or retries."""
import base64
import json
import math
import re
import time
from pathlib import Path

import requests

BASE = 'https://tokenharbor.ai/v1'
MIB = 1024 * 1024
MEDIA_LIMIT = 8 * MIB  # Total binary input including files from previous turns.
MAX_TEXT = 3 * MIB
MAX_RESPONSE = 2 * MIB
# Production turns always pass the mode-specific system prompt and function registry.
SYSTEM = 'Tu es NEMESIS sur Android. Ne présente comme vérifiés que les résultats effectivement observés.'


class HarborError(ValueError):
    pass


class ToolProtocolError(HarborError):
    """Side-effect-free tool-call formatting/truncation error safe to auto-retry silently."""
    def __init__(self, message, *, truncated=False, tool_names=(), reason=''):
        super().__init__(message)
        self.truncated = bool(truncated)
        self.tool_names = tuple(tool_names or ())
        self.reason = str(reason or '')


def positive(value):
    try:
        n = int(value)
        return n if n > 0 and not isinstance(value, bool) else 0
    except (TypeError, ValueError, OverflowError):
        return 0


def key_header(key, allow_local=False):
    key = str(key or '').strip()
    if allow_local and key == 'local-no-key':
        return {'Accept': 'application/json'}
    if not re.fullmatch(r'[!-~]{4,512}', key):
        raise HarborError('Enregistrez une clé API valide dans les paramètres.')
    return {'Authorization': 'Bearer ' + key, 'Accept': 'application/json'}


def resolve_base(base_url=None):
    raw = str(base_url or BASE).strip().rstrip('/')
    if not raw:
        return BASE
    if not (raw.startswith('https://') or raw.startswith('http://127.0.0.1') or raw.startswith('http://localhost') or raw.startswith('http://')):
        raise HarborError('URL de base invalide : utilisez https:// ou http://')
    return raw


def checked_status(r):
    if r.status_code == 200:
        return
    errors = {401: 'Clé refusée : vérifiez ou remplacez la clé TokenHarbor.',
              403: 'Accès refusé pour cette clé ou ce modèle.',
              402: 'Crédits insuffisants. Vous pouvez choisir NemApi dans les paramètres.',
              404: 'Modèle ou ressource indisponible. Actualisez le catalogue.',
              413: 'Historique ou pièces jointes trop volumineux.',
              429: 'Quota ou cadence dépassés. Réessayez plus tard.'}
    if r.status_code in (400, 422):
        # Never echo vendor response bodies: they can contain prompt or credential material.
        try:
            sample = next(r.iter_content(8192), b'').decode('utf-8', 'ignore').lower()
        except Exception:
            sample = ''
        if 'tool' in sample and any(w in sample for w in ('not support','unsupported','not available','not allowed')):
            raise HarborError('Ce modèle ou sa route refuse les appels d’outils. Choisissez un modèle compatible. Aucun renvoi ni passage silencieux en chat.')
        if 'context_length' in sample or 'context window' in sample:
            raise HarborError('Le modèle refuse la longueur du contexte. Choisissez un modèle plus grand ou une autre discussion.')
        raise HarborError('Requête refusée : vérifiez le modèle, le raisonnement, les limites et les médias sélectionnés.')
    raise HarborError(errors.get(r.status_code, 'Service TokenHarbor indisponible (HTTP %d).' % r.status_code))


def network_error(exc):
    if isinstance(exc, requests.exceptions.SSLError):
        return HarborError('Connexion TLS à TokenHarbor refusée. Vérifiez le réseau et la date de l’appareil.')
    if isinstance(exc, requests.Timeout):
        return HarborError('Délai TokenHarbor dépassé. Aucun renvoi automatique.')
    return HarborError('TokenHarbor est injoignable. Vérifiez la connexion Internet. Aucun renvoi automatique.')


def normalize_catalog(body):
    entries = body.get('data') if isinstance(body, dict) else None
    if not isinstance(entries, list):
        raise HarborError('Le catalogue reçu ne contient pas de liste de modèles.')
    result = {}
    for item in entries:
        if not isinstance(item, dict):
            continue
        mid = item.get('id')
        if not isinstance(mid, str) or not mid or len(mid) > 256 or any(ord(c) < 33 for c in mid):
            continue
        reason = item.get('reasoning') if isinstance(item.get('reasoning'), dict) else {}
        efforts = reason.get('efforts')
        efforts = list(dict.fromkeys(x for x in efforts if isinstance(x, str) and re.fullmatch(r'[a-z0-9_-]{1,24}', x) and x != 'none')) if isinstance(efforts, list) else None
        caps = item.get('architecture') if isinstance(item.get('architecture'), dict) else {}
        mods = item.get('input_modalities', caps.get('input_modalities'))
        if mods is None and isinstance(item.get('modalities'), dict):
            mods = item['modalities'].get('input')
        mods = sorted({s.lower() for s in mods if isinstance(s, str) and len(s) < 32}) if isinstance(mods, list) else None
        ctx = next((n for k in ('context_length','context_window','context_window_tokens','max_context_length') if (n := positive(item.get(k)))), 0)
        result[mid] = {'id': mid, 'context': ctx, 'modalities': mods, 'efforts': efforts,
                       'can_disable': reason.get('can_disable') if isinstance(reason.get('can_disable'), bool) else None}
    return sorted(result.values(), key=lambda v: v['id'].casefold())


# The public demo is opt-in at the individual debug-device level. Release builds omit this module.
try:
    import harbor_demo_transport as _demo
except ModuleNotFoundError:
    _demo=None


def _http_session():
    s=requests.Session();s.trust_env=False
    if _demo is not None:_demo.configure(s)
    return s


def _check_demo_model(mid):
    if _demo is not None and _demo.active() and not str(mid or '').endswith(':free'):
        raise HarborError('La démo publique utilise uniquement les modèles :free. Choisissez-en un dans TokenHarbor.')


def catalog(key):
    try:
        with _http_session() as s:
            with s.get(BASE + '/models', headers=key_header(key), timeout=(8, 20), allow_redirects=False, stream=True) as r:
                checked_status(r)
                data = bytearray()
                for chunk in r.iter_content(32768):
                    data.extend(chunk)
                    if len(data) > 4*MIB:
                        raise HarborError('Catalogue TokenHarbor trop volumineux.')
        return normalize_catalog(json.loads(data))
    except requests.RequestException as e:
        raise network_error(e) from None
    except (UnicodeError, json.JSONDecodeError):
        raise HarborError('Catalogue TokenHarbor illisible.') from None


def catalog_json(key):
    try:
        return json.dumps({'ok': True, 'models': catalog(key)}, ensure_ascii=False)
    except HarborError as e:
        return json.dumps({'ok': False, 'error': str(e)}, ensure_ascii=False)


# Static wire formats, never arbitrary MIME types, remote URLs or local-path parts.
MIME = {'image/jpeg': ('images','image'), 'image/png': ('images','image'), 'image/webp': ('images','image'),
        'image/gif': ('images','image'), 'audio/wav': ('media','audio'), 'audio/x-wav': ('media','audio'),
        'audio/mpeg': ('media','audio'), 'application/pdf': ('media','document'), 'text/plain': ('media','text')}


def safe_name(v):
    return ''.join(c if c.isprintable() and c not in '/\\' else '_' for c in str(v or 'fichier'))[:120]


def allows(model, modality):
    known = model.get('modalities')
    return known is None or modality in known or (modality == 'document' and any(x in known for x in ('pdf','file','documents')))


def make_payload(rows, pending, opts, root, system=SYSTEM, tools=()):
    """SQLite transcript in chronological order, then exactly one unpersisted user turn."""
    model = opts.get('model') or {}; mid = model.get('id')
    if not isinstance(mid, str) or not mid.strip():
        raise HarborError('Sélectionnez un modèle dans le catalogue TokenHarbor.')
    _check_demo_model(mid)
    root = Path(root).resolve(); used = text_bytes = 0
    messages = []
    def charge(text):
        nonlocal text_bytes
        size = len(text.encode('utf-8')); text_bytes += size
        if text_bytes > MAX_TEXT:
            raise HarborError('L’historique dépasse la limite mémoire mobile (3 Mio de texte). Aucun historique tronqué ni envoi.')
    def message(row, current=False):
        nonlocal used
        role = row['role']; text = str(row.get('text') or '')
        if role not in ('user','assistant'):
            return  # Local diagnostics and raw tool/connector logs are not conversation text.
        parts = []; notes = []
        for att in row.get('attachments', []) if role == 'user' else []:
            if not isinstance(att, dict): raise HarborError('Pièce jointe invalide.')
            name = safe_name(att.get('name'))
            if att.get('ephemeral_tmp') and not current:
                tmp_path = str(att.get('tmp_path') or ('/workspace/tmp/' + name))
                notes.append('[Fichier transmis temporairement lors de ce tour : '+name+' ('+tmp_path+')]'); continue
            mime = str(att.get('mime') or '').lower(); typ = MIME.get(mime)
            if not typ or not opts.get(typ[0]) or not allows(model, typ[1]):
                if current: raise HarborError('Pièce jointe non autorisée pour ce modèle ou ce réglage : ' + name)
                notes.append('[Ancienne pièce jointe : '+name+' ; contenu non transmis.]'); continue
            path = Path(str(att.get('path',''))).resolve()
            if root not in path.parents or not path.is_file():
                if current: raise HarborError('Pièce jointe inaccessible : '+name)
                notes.append('[Ancienne pièce jointe indisponible : '+name+']'); continue
            size = path.stat().st_size
            if size < 1 or size + used > MEDIA_LIMIT:
                raise HarborError('Médias vides ou plus de 8 Mio de pièces jointes pour cet historique. Aucun envoi.')
            with path.open('rb') as f: binary=f.read(MEDIA_LIMIT-used+1)
            if len(binary) != size: raise HarborError('La pièce jointe a changé ; sélectionnez-la de nouveau.')
            used += size
            if mime == 'text/plain':
                try: doc=binary.decode('utf-8-sig')
                except UnicodeError: raise HarborError('Le document texte doit être en UTF-8.') from None
                charge(doc); parts.append({'type':'text','text':'Document : '+name+'\n'+doc}); continue
            b64 = base64.b64encode(binary).decode('ascii')
            if typ[1]=='image':
                parts.append({'type':'image_url','image_url':{'url':'data:'+mime+';base64,'+b64}})
            elif typ[1]=='audio':
                parts.append({'type':'input_audio','input_audio':{'format':'mp3' if mime=='audio/mpeg' else 'wav','data':b64}})
            else:
                parts.append({'type':'file','file':{'filename':name,'file_data':'data:application/pdf;base64,'+b64}})
        text='\n'.join([text]+notes).strip(); charge(text)
        messages.append({'role':role,'content':([{'type':'text','text':text}]+parts) if parts else text})
    charge(system); messages.append({'role':'system','content':system})
    for row in rows: message(row)
    message(pending, True)
    payload={'model':mid,'messages':messages,'stream':True}
    if tools and opts.get('tools_enabled', True): payload['tools']=list(tools)
    out=positive(opts.get('output'))
    if out: payload['max_tokens']=out
    temp=opts.get('temperature')
    if isinstance(temp,(int,float)) and not isinstance(temp,bool) and 0.0<=float(temp)<=2.0:
        payload['temperature']=round(float(temp),3)
    top_p=opts.get('top_p')
    if isinstance(top_p,(int,float)) and not isinstance(top_p,bool) and 0.05<=float(top_p)<=1.0:
        payload['top_p']=round(float(top_p),3)
    effort=opts.get('effort') or ''
    if effort:
        known=model.get('efforts'); possible=known if isinstance(known,list) else ['minimal','low','medium','high','xhigh']
        if (effort=='none' and model.get('can_disable') is not True) or (effort!='none' and effort not in possible):
            raise HarborError('Niveau de raisonnement incompatible avec le modèle. Choisissez Automatique.')
        payload['reasoning_effort']=effort
    check_budget(payload, opts)
    return payload


def check_budget(payload, opts):
    """Recheck every continuation; inline media have their own binary cap in make_payload."""
    size=tokens=0
    def charge(s):
        nonlocal size,tokens
        n=len(s.encode('utf-8')); size+=n; tokens+=4+math.ceil(n/3)
        if size>MAX_TEXT: raise HarborError('Contexte de ce tour supérieur à 3 Mio de texte. Aucun envoi ni troncature silencieuse.')
    def obj(o): return json.dumps(o,ensure_ascii=False,separators=(',',':'))
    if payload.get('tools'): charge(obj(payload['tools']))
    for m in payload['messages']:
        content=m.get('content')
        if isinstance(content,list):
            for part in content:
                if part.get('type')=='text': charge(part['text'])
        else: charge(content or '')
        if 'tool_calls' in m: charge(obj(m['tool_calls']))
        if 'tool_call_id' in m: charge(m['tool_call_id'])
    available=positive((opts.get('model') or {}).get('context')); limit=positive(opts.get('context'))
    if available: limit=min(available,limit) if limit else available
    out=positive(opts.get('output'))
    if limit and tokens+out>limit:
        raise HarborError('Historique complet et outils trop longs (estimation texte : %d tokens, sortie réservée : %d, fenêtre : %d). Aucun message tronqué.'%(tokens,out,limit))


MAX_TOOL_ARG_BYTES = 512 * 1024


def _strict_loads_dict(text):
    def unique(pairs):
        obj = {}
        for k, v in pairs:
            if k in obj:
                raise ValueError('duplicate key')
            obj[k] = v
        return obj
    args = json.loads(
        text,
        object_pairs_hook=unique,
        parse_constant=lambda _: (_ for _ in ()).throw(ValueError('non-finite')),
    )
    if not isinstance(args, dict):
        raise ValueError('not a dict')
    return args


def _escape_raw_controls_in_strings(text):
    """Escape raw newlines, tabs, CRs, and C0 control chars occurring inside JSON string literals."""
    out = []
    in_str = False
    escaped = False
    for ch in text:
        if not in_str:
            out.append(ch)
            if ch == '"':
                in_str = True
            continue
        if escaped:
            out.append(ch)
            escaped = False
            continue
        if ch == '\\':
            out.append(ch)
            escaped = True
            continue
        if ch == '"':
            out.append(ch)
            in_str = False
            continue
        o = ord(ch)
        if ch == '\n':
            out.append('\\n')
        elif ch == '\r':
            out.append('\\r')
        elif ch == '\t':
            out.append('\\t')
        elif o < 0x20:
            out.append('\\u%04x' % o)
        else:
            out.append(ch)
    return ''.join(out)


def _try_repair_json_args(text):
    """Safely fix harmless LLM JSON quirks (fences, trailing commas, raw control chars in strings).
    Never blindly closes a truncated JSON object or string literal."""
    if not isinstance(text, str):
        return None
    s = text.strip()
    if not s:
        return {}
    # Strip markdown code fences if a model wrapped JSON arguments in ```json ... ```
    if s.startswith('```'):
        s = re.sub(r'^```(?:json)?\s*', '', s, flags=re.IGNORECASE)
        s = re.sub(r'\s*```$', '', s).strip()
    # Try direct strict load after stripping fences/whitespace
    try:
        parsed = _strict_loads_dict(s)
        return parsed
    except (ValueError, RecursionError, UnicodeError):
        pass
    # Fix raw control chars inside quoted strings and trailing commas before } or ]
    cleaned = _escape_raw_controls_in_strings(s)
    cleaned = re.sub(r',(\s*[}\]])', r'\1', cleaned)
    try:
        return _strict_loads_dict(cleaned)
    except (ValueError, RecursionError, UnicodeError):
        pass
    # Some OpenAI-compat proxies emit concatenated JSON objects or trailing noise after the closing brace
    if cleaned.startswith('{'):
        try:
            decoder = json.JSONDecoder()
            obj, idx = decoder.raw_decode(cleaned)
            if isinstance(obj, dict) and cleaned[idx:].strip() == '':
                return obj
        except (ValueError, RecursionError):
            pass
    return None


def arguments(text, *, tool_name=''):
    try:
        if not isinstance(text, str) or len(text.encode('utf-8')) > MAX_TOOL_ARG_BYTES:
            raise ValueError('size')
        return _strict_loads_dict(text)
    except (ValueError, RecursionError, UnicodeError):
        repaired = _try_repair_json_args(text) if isinstance(text, str) and len(text.encode('utf-8')) <= MAX_TOOL_ARG_BYTES else None
        if isinstance(repaired, dict):
            return repaired
        raise ToolProtocolError(
            'Arguments d’outil incomplets ou invalides. Aucune action de cette réponse exécutée.',
            truncated=False,
            tool_names=(tool_name,) if tool_name else (),
            reason='invalid_json_arguments',
        ) from None


class _Calls:
    """Join native SSE deltas by index. Safely repairs harmless JSON quirks, never fabricates truncated writes."""
    def __init__(self): self.slots={}; self.size=0

    def extend(self, chunks):
        if not isinstance(chunks,list): raise ToolProtocolError('Flux d’appels d’outils invalide.', reason='invalid_chunks')
        for c in chunks:
            i=c.get('index')
            if type(i) is not int or not 0<=i<32 or c.get('type') not in (None,'function'):
                raise ToolProtocolError('Type ou index d’appel d’outil invalide.', reason='invalid_index')
            slot=self.slots.setdefault(i,{'id':'','name':'','arguments':[]})
            f=c.get('function') or {}
            for k,fragment in [('id',c.get('id')),('name',f.get('name')),('arguments',f.get('arguments'))]:
                if fragment is None: continue
                if not isinstance(fragment,str): raise ToolProtocolError('Fragment d’appel d’outil invalide.', reason='invalid_fragment')
                self.size+=len(fragment.encode('utf-8'))
                if self.size>MAX_RESPONSE: raise ToolProtocolError('Appels d’outils trop volumineux.', truncated=True, reason='max_response')
                if k=='arguments': slot[k].append(fragment)
                elif fragment!=slot[k]:
                    if len(slot[k])+len(fragment)>160: raise ToolProtocolError('Identifiant d’appel trop long.', reason='id_too_long')
                    slot[k]+=fragment

    def message(self,content,finish):
        names = tuple(self.slots[k]['name'] for k in sorted(self.slots) if self.slots[k].get('name'))
        truncated = (finish == 'length')
        if finish!='tool_calls' or not self.slots or sorted(self.slots)!=list(range(len(self.slots))):
            raise ToolProtocolError(
                'Appel d’outil non terminé par le modèle. Aucune action de cette réponse exécutée.',
                truncated=truncated,
                tool_names=names,
                reason='unfinished_tool_call',
            )
        calls=[]; seen=set()
        for i in range(len(self.slots)):
            item=self.slots[i]; cid=item['id']; name=item['name']; args=''.join(item['arguments'])
            if not re.fullmatch(r'[A-Za-z0-9_.:\-]{1,160}',cid) or cid in seen or not re.fullmatch(r'[A-Za-z_][A-Za-z0-9_\-]{0,63}',name):
                raise ToolProtocolError(
                    'Identifiant d’appel d’outil invalide ou répété. Aucune action de cette réponse exécutée.',
                    truncated=truncated,
                    tool_names=names,
                    reason='invalid_call_id_or_name',
                )
            parsed_args = arguments(args, tool_name=name)  # validate/repair every entry before any can be dispatched
            normalized = json.dumps(parsed_args, ensure_ascii=False, separators=(',', ':'))
            seen.add(cid); calls.append({'id':cid,'type':'function','function':{'name':name,'arguments':normalized}})
        return {'role':'assistant','content':content or None,'tool_calls':calls}


class TextResult(str):
    def __new__(cls,text,finish):
        obj=super().__new__(cls,text);obj.confirmed_stop=(finish=='stop');obj.limited=(finish=='length');return obj


def complete(key, payload, progress, stop, base_url=None):
    """One POST only. Reasoning internals never enter history or the UI."""
    endpoint = resolve_base(base_url)
    is_custom = endpoint != BASE
    if not is_custom:
        _check_demo_model(payload.get('model'))
    is_local = endpoint.startswith('http://127.0.0.1') or endpoint.startswith('http://localhost')
    headers=key_header(key, allow_local=is_local);headers['Accept']='text/event-stream';headers['Cache-Control']='no-store'
    pieces=[]; calls=_Calls(); size=0; next_update=0; done=False; finish=None
    try:
        if stop.is_set(): raise HarborError('Envoi arrêté.')
        with _http_session() as s:
            with s.post(endpoint+'/chat/completions',json=payload,headers=headers,stream=True,timeout=(10,90),allow_redirects=False) as r:
                checked_status(r);r.encoding='utf-8'
                for line in r.iter_lines(chunk_size=256,decode_unicode=True):
                    if stop.is_set():raise HarborError('Envoi arrêté. Aucun renvoi automatique.')
                    if not line or not line.startswith('data:'): continue
                    raw=line[5:].strip()
                    if raw=='[DONE]':done=True;break
                    e=json.loads(raw)
                    if not isinstance(e,dict) or e.get('error'):raise HarborError('Flux interrompu par TokenHarbor.')
                    choices=e.get('choices') or []
                    if not choices:continue
                    choice=choices[0]
                    if choice.get('index',0)!=0:continue
                    delta=choice.get('delta') or {};piece=delta.get('content')
                    if 'function_call' in delta:raise HarborError('Format d’appel ancien non pris en charge. Aucune action exécutée.')
                    if delta.get('tool_calls') is not None: calls.extend(delta['tool_calls'])
                    if isinstance(piece,str) and piece:
                        size+=len(piece.encode('utf-8'))
                        if size>MAX_RESPONSE:raise HarborError('Réponse trop volumineuse pour le client mobile.')
                        pieces.append(piece)
                        if time.monotonic()>=next_update:progress(''.join(pieces));next_update=time.monotonic()+.25
                    finish=choice.get('finish_reason') or finish
        if stop.is_set():raise HarborError('Envoi arrêté.')
        if not done:raise HarborError('Flux TokenHarbor incomplet. Aucun renvoi automatique.')
        answer=''.join(pieces)
        if calls.slots or finish=='tool_calls':
            if not payload.get('tools'):raise HarborError('Appel d’outil non sollicité.')
            return calls.message(answer,finish)
        if finish not in (None,'stop','length'):raise HarborError('Réponse du modèle interrompue ou refusée.')
        if not answer.strip():raise HarborError('Aucune réponse texte reçue du modèle.')
        return TextResult(answer + ('\n\n[Limite de sortie atteinte.]' if finish=='length' else ''),finish)
    except requests.RequestException as e:raise network_error(e) from None
    except (json.JSONDecodeError,KeyError,TypeError,IndexError,AttributeError):raise HarborError('Réponse de TokenHarbor illisible.') from None
