"""Stateless TokenHarbor wire transport: text and typed function calls, no execution or retries."""
import base64
import json
import math
import re
import threading
import time
from pathlib import Path

import requests
from requests.adapters import HTTPAdapter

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


_HTTP_TLS = threading.local()


def _http_session():
    s = getattr(_HTTP_TLS, 'session', None)
    if s is None:
        s = requests.Session()
        s.trust_env = False
        adapter = HTTPAdapter(pool_connections=8, pool_maxsize=16, max_retries=0)
        s.mount('https://', adapter)
        s.mount('http://', adapter)
        if _demo is not None:
            _demo.configure(s)
        _HTTP_TLS.session = s
    elif _demo is not None:
        _demo.configure(s)
    return s


def _check_demo_model(mid):
    if _demo is not None and _demo.active() and not str(mid or '').endswith(':free'):
        raise HarborError('La démo publique utilise uniquement les modèles :free. Choisissez-en un dans TokenHarbor.')


def catalog(key):
    try:
        s = _http_session()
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
    out = positive(opts.get('output'))
    ctx_hint = positive(model.get('context')) or positive(opts.get('context'))
    effort = opts.get('effort') or ''
    if not out:
        out = 16384 if (not ctx_hint or ctx_hint >= 64000) else 8192
    payload['max_tokens'] = out
    # Ensure reasoning models with explicit effort aren't starved of output tokens
    effort_floor = {'medium': 16384, 'high': 24576, 'xhigh': 32768}.get(effort, 0)
    if effort_floor and out < effort_floor:
        if ctx_hint:
            est_in = _estimate_tokens_and_bytes(payload)[1]
            headroom = max(0, ctx_hint - est_in - 512)
            out = max(out, min(effort_floor, int(ctx_hint * 0.45), headroom))
        else:
            out = effort_floor
        payload['max_tokens'] = out
    temp=opts.get('temperature')
    if isinstance(temp,(int,float)) and not isinstance(temp,bool) and 0.0<=float(temp)<=2.0:
        payload['temperature']=round(float(temp),3)
    top_p=opts.get('top_p')
    if isinstance(top_p,(int,float)) and not isinstance(top_p,bool) and 0.05<=float(top_p)<=1.0:
        payload['top_p']=round(float(top_p),3)
    if effort:
        known=model.get('efforts'); possible=known if isinstance(known,list) else ['minimal','low','medium','high','xhigh']
        if (effort=='none' and model.get('can_disable') is not True) or (effort!='none' and effort not in possible):
            raise HarborError('Niveau de raisonnement incompatible avec le modèle. Choisissez Automatique.')
        payload['reasoning_effort']=effort
    check_budget(payload, opts)
    return payload


def _estimate_tokens_and_bytes(payload):
    size = tokens = 0
    def charge(s):
        nonlocal size, tokens
        n = len(s.encode('utf-8'))
        size += n
        tokens += 4 + math.ceil(n / 3)
    def obj(o):
        return json.dumps(o, ensure_ascii=False, separators=(',', ':'))
    if payload.get('tools'):
        charge(obj(payload['tools']))
    for m in payload['messages']:
        content = m.get('content')
        if isinstance(content, list):
            for part in content:
                if part.get('type') == 'text':
                    charge(part.get('text') or '')
        else:
            charge(content or '')
        if 'tool_calls' in m:
            charge(obj(m['tool_calls']))
        if 'tool_call_id' in m:
            charge(m['tool_call_id'])
    return size, tokens


def estimate_context(payload, opts):
    """Lightweight context usage telemetry for live UI display."""
    size, tokens = _estimate_tokens_and_bytes(payload)
    available = positive((opts.get('model') or {}).get('context'))
    limit = positive(opts.get('context'))
    if available:
        limit = min(available, limit) if limit else available
    out = positive(opts.get('output')) or 2048
    ratio = round(min(1.0, (tokens + out) / float(limit)), 3) if limit else 0.0
    return {'tokens': tokens, 'bytes': size, 'output': out, 'limit': limit, 'ratio': ratio}


_SIGNAL_LINE_RE = re.compile(r'(?i)(error|exception|traceback|failed|failure|fatal|warn(?:ing)?|denied|refused|timeout|exit[_ ]?code|not found|syntaxerror|typeerror|keyerror|valueerror)')


def _smart_trim_text(text, limit):
    """Preserve head, high-signal error/warning lines, and tail instead of blind prefix truncation."""
    s = str(text or '')
    if len(s) <= limit or limit < 200:
        return s[:limit]
    head_len = max(120, int(limit * 0.40))
    tail_len = max(120, int(limit * 0.28))
    mid_budget = max(0, limit - head_len - tail_len - 120)
    head = s[:head_len]
    tail = s[-tail_len:]
    middle = s[head_len:len(s) - tail_len]
    signal_lines = []
    used = 0
    if mid_budget > 80 and middle:
        for line in middle.splitlines():
            if _SIGNAL_LINE_RE.search(line):
                trimmed = line[:300]
                if used + len(trimmed) + 1 > mid_budget:
                    break
                signal_lines.append(trimmed)
                used += len(trimmed) + 1
    omitted = max(0, len(middle) - used)
    marker = f"\n… [{omitted} caractères omis — lignes clés conservées] …\n"
    if signal_lines:
        return head + marker + '\n'.join(signal_lines) + "\n… [fin de sortie] …\n" + tail
    return head + f"\n… [{omitted} caractères omis] …\n" + tail


def compact_messages(payload, opts, target_ratio=0.82):
    """Shrink oversized context cleanly while keeping system prompt, latest user turn, and recent tool results."""
    info = estimate_context(payload, opts)
    limit = info['limit']
    out = info['output']
    budget_tokens = int((limit - out) * target_ratio) if limit else 0
    if budget_tokens <= 0:
        budget_tokens = 24000
    messages = [dict(m) for m in payload['messages']]
    changed = False

    # Pass 1: compact bulky older tool observations (keep the 4 most recent tool messages intact).
    tool_indices = [i for i, m in enumerate(messages) if m.get('role') == 'tool']
    older_tools = tool_indices[:-4] if len(tool_indices) > 4 else []
    for i in older_tools:
        content = messages[i].get('content')
        if isinstance(content, str) and len(content) > 1400:
            compact = _smart_trim_text(content, 1100)
            messages[i]['content'] = json.dumps(
                {'compacted': True, 'excerpt': compact, 'note': 'Sortie ancienne compactée pour préserver la fenêtre de contexte.'},
                ensure_ascii=False, separators=(',', ':')
            )
            changed = True

    candidate = dict(payload, messages=messages)
    if _estimate_tokens_and_bytes(candidate)[1] <= budget_tokens:
        return candidate, changed

    # Pass 2: fold older middle user/assistant text turns into a concise factual digest.
    sys_end = 1 if messages and messages[0].get('role') == 'system' else 0
    keep_tail = min(len(messages) - sys_end, 10)
    # Never cut right between an assistant tool_calls message and its tool responses.
    cut_end = len(messages) - keep_tail
    while cut_end > sys_end and messages[cut_end].get('role') == 'tool':
        cut_end -= 1
    if cut_end > sys_end + 1:
        middle = messages[sys_end:cut_end]
        digest_lines = []
        digest_chars = 0
        for m in middle:
            role = m.get('role')
            if role not in ('user', 'assistant'):
                continue
            raw = m.get('content')
            if isinstance(raw, list):
                text = ' '.join(p.get('text', '') for p in raw if p.get('type') == 'text')
            else:
                text = str(raw or '')
            text = re.sub(r'\s+', ' ', text).strip()
            if not text:
                continue
            label = 'Utilisateur' if role == 'user' else 'Assistant'
            line = f"- {label} : {text[:240]}"
            if digest_chars + len(line) > 3600:
                break
            digest_lines.append(line)
            digest_chars += len(line)
        if digest_lines:
            digest_msg = {
                'role': 'user',
                'content': '[Résumé compacté des échanges précédents — contexte factuel conservé]\n' + '\n'.join(digest_lines),
            }
            messages = messages[:sys_end] + [digest_msg] + messages[cut_end:]
            changed = True

    candidate = dict(payload, messages=messages)
    # Pass 3: if still tight, aggressively compress any remaining large tool outputs except the last 2.
    if _estimate_tokens_and_bytes(candidate)[1] > budget_tokens:
        tool_indices = [i for i, m in enumerate(messages) if m.get('role') == 'tool']
        for i in tool_indices[:-2]:
            content = messages[i].get('content')
            if isinstance(content, str) and len(content) > 650:
                messages[i]['content'] = json.dumps(
                    {'compacted': True, 'excerpt': _smart_trim_text(content, 520)},
                    ensure_ascii=False, separators=(',', ':')
                )
                changed = True
        candidate = dict(payload, messages=messages)
    return candidate, changed


def _maybe_prompt_cache(payload, enable=False):
    """Apply multi-breakpoint Anthropic cache_control (tools + system + rolling history) safely."""
    model_id = str(payload.get('model') or '').lower()
    if not (enable or 'claude' in model_id or 'anthropic/' in model_id):
        return payload
    cached = dict(payload)

    # Breakpoint 1: cache the entire tools array (saves thousands of tokens every step!)
    tools = cached.get('tools')
    if isinstance(tools, list) and tools:
        new_tools = list(tools)
        last_tool = dict(new_tools[-1])
        last_tool['cache_control'] = {'type': 'ephemeral'}
        new_tools[-1] = last_tool
        cached['tools'] = new_tools

    msgs = cached.get('messages') or []
    if not msgs:
        return cached
    new_msgs = list(msgs)

    # Breakpoint 2: cache the system prompt prefix
    if new_msgs[0].get('role') == 'system' and isinstance(new_msgs[0].get('content'), str) and len(new_msgs[0]['content']) >= 512:
        new_msgs[0] = {
            'role': 'system',
            'content': [{'type': 'text', 'text': new_msgs[0]['content'], 'cache_control': {'type': 'ephemeral'}}],
        }

    # Breakpoint 3: rolling cache on the second-to-last message during multi-step tool loops
    if len(new_msgs) >= 4:
        idx = len(new_msgs) - 2
        m = new_msgs[idx]
        if m.get('role') in ('user', 'tool', 'assistant'):
            content = m.get('content')
            if isinstance(content, str) and content:
                copied = dict(m)
                copied['content'] = [{'type': 'text', 'text': content, 'cache_control': {'type': 'ephemeral'}}]
                new_msgs[idx] = copied
            elif isinstance(content, list) and content and isinstance(content[-1], dict):
                copied_list = [dict(p) if i == len(content) - 1 else p for i, p in enumerate(content)]
                copied_list[-1]['cache_control'] = {'type': 'ephemeral'}
                copied = dict(m)
                copied['content'] = copied_list
                new_msgs[idx] = copied

    cached['messages'] = new_msgs
    return cached


def check_budget(payload, opts):
    """Recheck every continuation; inline media have their own binary cap in make_payload."""
    size, tokens = _estimate_tokens_and_bytes(payload)
    if size > MAX_TEXT:
        raise HarborError('Contexte de ce tour supérieur à 3 Mio de texte. Aucun envoi ni troncature silencieuse.')
    available = positive((opts.get('model') or {}).get('context'))
    limit = positive(opts.get('context'))
    if available:
        limit = min(available, limit) if limit else available
    out = positive(opts.get('output'))
    if limit and tokens + out > limit:
        raise HarborError('Historique complet et outils trop longs (estimation texte : %d tokens, sortie réservée : %d, fenêtre : %d). Aucun message tronqué.' % (tokens, out, limit))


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


class ToolCallResult(dict):
    """Dict subclass carrying LLM generation metrics as attributes so wire JSON stays pure."""
    output_tokens = 0
    prompt_tokens = 0
    gen_ms = 0
    tokens_per_sec = 0.0
    tps_estimated = True
    used_model = ''


_REASONING_EXHAUSTED_RE = re.compile(
    r'(?i)(entire\s+max_tokens\s+budget\s+on\s+reasoning|reasoning\s+tokens\s+count\s+toward\s+max_tokens|'
    r'exhausted\b.*\bmax_tokens\b.*\breasoning)'
)


def is_reasoning_exhausted(text, limited=False):
    """Detect gateways reporting that reasoning consumed the entire max_tokens budget with no answer."""
    if not text:
        return False
    s = str(text)
    if len(s) > 1200:
        return False
    return bool((limited or 'max_tokens' in s) and _REASONING_EXHAUSTED_RE.search(s))


class TextResult(str):
    def __new__(cls, text, finish, output_tokens=0, gen_ms=0, tokens_per_sec=0.0, tps_estimated=True, prompt_tokens=0, used_model=''):
        obj = super().__new__(cls, text)
        obj.finish = finish
        obj.confirmed_stop = (finish == 'stop')
        obj.limited = (finish == 'length')
        obj.output_tokens = int(output_tokens or 0)
        obj.prompt_tokens = int(prompt_tokens or 0)
        obj.gen_ms = int(gen_ms or 0)
        obj.tokens_per_sec = float(tokens_per_sec or 0.0)
        obj.tps_estimated = bool(tps_estimated)
        obj.used_model = str(used_model or '')
        return obj


def _compute_metrics(usage_completion, stream_bytes, t_req_start, t_first, t_last):
    if usage_completion > 0:
        out_tokens = int(usage_completion)
        estimated = False
    elif stream_bytes > 0:
        out_tokens = max(1, math.ceil(stream_bytes / 4.0))
        estimated = True
    else:
        return 0, 0, 0.0, True
    if t_first is not None and t_last is not None and (t_last - t_first) >= 0.05:
        gen_ms = max(50, int((t_last - t_first) * 1000))
    else:
        gen_ms = max(50, int((time.monotonic() - t_req_start) * 1000))
    tps = round(out_tokens / (gen_ms / 1000.0), 1)
    return out_tokens, gen_ms, tps, estimated


def _sleep_cancelable(seconds, stop):
    deadline = time.monotonic() + max(0.0, min(seconds, 8.0))
    while time.monotonic() < deadline:
        if stop.is_set():
            return False
        time.sleep(min(0.15, max(0.02, deadline - time.monotonic())))
    return not stop.is_set()


_RETRYABLE_STATUSES = frozenset({429, 500, 502, 503, 504})


def complete(key, payload, progress, stop, base_url=None, fallback_model=None, prompt_cache=False, on_metrics=None):
    """Stream completion with keep-alive pooling, pre-stream exponential backoff on 429/5xx, and optional fallback model."""
    endpoint = resolve_base(base_url)
    is_custom = endpoint != BASE
    is_local = endpoint.startswith('http://127.0.0.1') or endpoint.startswith('http://localhost')
    headers = key_header(key, allow_local=is_local)
    headers['Accept'] = 'text/event-stream'
    headers['Cache-Control'] = 'no-store'

    primary_model = str(payload.get('model') or '')
    models_to_try = [primary_model]
    fb = str(fallback_model or '').strip()
    if fb and fb != primary_model:
        models_to_try.append(fb)

    last_error = None
    for model_idx, current_model in enumerate(models_to_try):
        if not is_custom:
            _check_demo_model(current_model)
        req_payload = dict(payload, model=current_model)
        use_stream_options = bool(req_payload.get('stream')) and 'stream_options' not in req_payload
        if use_stream_options:
            req_payload['stream_options'] = {'include_usage': True}
        if prompt_cache:
            req_payload = _maybe_prompt_cache(req_payload, enable=True)
        else:
            req_payload = _maybe_prompt_cache(req_payload, enable=False)
        max_attempts = 3 if model_idx == 0 else 2
        for attempt in range(max_attempts):
            if stop.is_set():
                raise HarborError('Envoi arrêté.')
            pieces = []; calls = _Calls(); size = 0; next_update = 0.0; next_metric = 0.0; done = False; finish = None
            emitted_idx = 0; partial_text = ''; usage_completion = 0; usage_prompt = 0; tool_stream_bytes = 0
            saw_stream_data = False
            t_req_start = time.monotonic(); t_first = None; t_last = None
            try:
                s = _http_session()
                with s.post(endpoint + '/chat/completions', json=req_payload, headers=headers, stream=True, timeout=(10, 90), allow_redirects=False) as r:
                    if r.status_code == 400 and use_stream_options and 'stream_options' in (r.text or '').lower():
                        use_stream_options = False
                        req_payload = dict(req_payload)
                        req_payload.pop('stream_options', None)
                        continue
                    if r.status_code in _RETRYABLE_STATUSES:
                        retry_after = 0.0
                        try:
                            retry_after = float(r.headers.get('Retry-After') or 0)
                        except (TypeError, ValueError):
                            retry_after = 0.0
                        if attempt + 1 < max_attempts:
                            wait_s = retry_after if 0 < retry_after <= 8.0 else min(6.0, 1.0 * (2 ** attempt))
                            if not _sleep_cancelable(wait_s, stop):
                                raise HarborError('Envoi arrêté.')
                            continue
                        if model_idx + 1 < len(models_to_try):
                            last_error = HarborError('Service temporairement indisponible (HTTP %d).' % r.status_code)
                            break
                    checked_status(r)
                    r.encoding = 'utf-8'
                    for line in r.iter_lines(chunk_size=4096, decode_unicode=True):
                        if stop.is_set():
                            raise HarborError('Envoi arrêté. Aucun renvoi automatique.')
                        if not line or not line.startswith('data:'):
                            continue
                        raw = line[5:].strip()
                        if raw == '[DONE]':
                            done = True
                            break
                        e = json.loads(raw)
                        if not isinstance(e, dict) or e.get('error'):
                            raise HarborError('Flux interrompu par TokenHarbor.')
                        saw_stream_data = True
                        usage = e.get('usage')
                        if isinstance(usage, dict):
                            ct = positive(usage.get('completion_tokens'))
                            pt = positive(usage.get('prompt_tokens'))
                            if ct > usage_completion:
                                usage_completion = ct
                            if pt > usage_prompt:
                                usage_prompt = pt
                        choices = e.get('choices') or []
                        if not choices:
                            continue
                        choice = choices[0]
                        if choice.get('index', 0) != 0:
                            continue
                        delta = choice.get('delta') or {}
                        piece = delta.get('content')
                        if 'function_call' in delta:
                            raise HarborError('Format d’appel ancien non pris en charge. Aucune action exécutée.')
                        tcs = delta.get('tool_calls')
                        if tcs is not None:
                            now = time.monotonic()
                            if t_first is None:
                                t_first = now
                            t_last = now
                            prev_size = calls.size
                            calls.extend(tcs)
                            tool_stream_bytes += max(0, calls.size - prev_size)
                            if on_metrics and t_last - t_first >= 0.15 and now >= next_metric:
                                next_metric = now + 0.35
                                try:
                                    _ot, _gm, _tps, _est = _compute_metrics(usage_completion, size + tool_stream_bytes, t_req_start, t_first, t_last)
                                    if _tps > 0:
                                        on_metrics(_ot, _gm, _tps, _est)
                                except Exception:
                                    pass
                        if isinstance(piece, str) and piece:
                            now = time.monotonic()
                            if t_first is None:
                                t_first = now
                            t_last = now
                            size += len(piece.encode('utf-8'))
                            if size > MAX_RESPONSE:
                                raise HarborError('Réponse trop volumineuse pour le client mobile.')
                            pieces.append(piece)
                            if now >= next_update:
                                partial_text += ''.join(pieces[emitted_idx:])
                                emitted_idx = len(pieces)
                                progress(partial_text)
                                next_update = now + (.32 if size > 16384 else .12)
                            if on_metrics and t_last - t_first >= 0.15 and now >= next_metric:
                                next_metric = now + 0.35
                                try:
                                    _ot, _gm, _tps, _est = _compute_metrics(usage_completion, size + tool_stream_bytes, t_req_start, t_first, t_last)
                                    if _tps > 0:
                                        on_metrics(_ot, _gm, _tps, _est)
                                except Exception:
                                    pass
                        finish = choice.get('finish_reason') or finish
                if stop.is_set():
                    raise HarborError('Envoi arrêté.')
                if not done:
                    raise HarborError('Flux TokenHarbor incomplet. Aucun renvoi automatique.')
                answer = partial_text + ''.join(pieces[emitted_idx:]) if emitted_idx else ''.join(pieces)
                out_tokens, gen_ms, tps, estimated = _compute_metrics(usage_completion, size + tool_stream_bytes, t_req_start, t_first, t_last)
                if calls.slots or finish == 'tool_calls':
                    if not payload.get('tools'):
                        raise HarborError('Appel d’outil non sollicité.')
                    msg = ToolCallResult(calls.message(answer, finish))
                    msg.output_tokens = out_tokens
                    msg.prompt_tokens = usage_prompt
                    msg.gen_ms = gen_ms
                    msg.tokens_per_sec = tps
                    msg.tps_estimated = estimated
                    msg.used_model = current_model
                    return msg
                if finish not in (None, 'stop', 'length'):
                    raise HarborError('Réponse du modèle interrompue ou refusée.')
                if not answer.strip():
                    raise HarborError('Aucune réponse texte reçue du modèle.')
                return TextResult(
                    answer + ('\n\n[Limite de sortie atteinte.]' if finish == 'length' else ''),
                    finish,
                    output_tokens=out_tokens,
                    gen_ms=gen_ms,
                    tokens_per_sec=tps,
                    tps_estimated=estimated,
                    prompt_tokens=usage_prompt,
                    used_model=current_model,
                )
            except requests.RequestException as e:
                if not saw_stream_data and not isinstance(e, requests.exceptions.SSLError):
                    if attempt + 1 < max_attempts:
                        if not _sleep_cancelable(min(4.0, 0.8 * (2 ** attempt)), stop):
                            raise HarborError('Envoi arrêté.')
                        continue
                    if model_idx + 1 < len(models_to_try):
                        last_error = network_error(e)
                        break
                raise network_error(e) from None
            except (json.JSONDecodeError, KeyError, TypeError, IndexError, AttributeError):
                raise HarborError('Réponse de TokenHarbor illisible.') from None
    raise last_error or HarborError('Service TokenHarbor indisponible.')
