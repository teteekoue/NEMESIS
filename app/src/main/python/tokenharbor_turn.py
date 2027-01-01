"""Stateless Android agent turn. Tool messages exist on the wire only in their originating turn.
The user's NemApi URL, uncertainty state and tool/connector journals are never replayed.
"""
import base64
from concurrent.futures import ThreadPoolExecutor
import json
import re
import threading
import time
from pathlib import Path

import agent_capabilities
import mobile_agent as store
from providers import tokenharbor as th
from turn_outcome import Outcome


MAX_TOOLS_PER_TURN = 8
MAX_PROTOCOL_RETRIES = 3
RESULT_LIMIT = 32_000
SMALL_RESULT_LIMIT = 14_000
READ_ONLY_TOOLS = frozenset({
    'read_file', 'read_lines', 'list_dir', 'glob', 'grep',
    'web_search', 'web_fetch', 'http_json', 'analyze_csv',
    'code_outline', 'diff_files', 'check_syntax',
    'google_drive_search', 'google_drive_read', 'google_sheet_read',
    'gmail_search', 'gmail_read',
    'appscript_list', 'appscript_get',
    'github_list_repos', 'github_search_code', 'github_get_file',
    'github_list_issues', 'github_list_prs', 'github_get_pr',
    'skill_list', 'skill_read', 'runtime_info',
})


def _result_limit_for(opts):
    ctx = th.positive((opts.get('model') or {}).get('context')) or th.positive(opts.get('context'))
    if ctx and ctx < 64_000:
        return SMALL_RESULT_LIMIT
    return RESULT_LIMIT


_TOKEN_RE = re.compile(r'\b(?:thk_live_|gh[pousr]_|github_pat_)[A-Za-z0-9_\-]{8,}')
_BEARER_RE = re.compile(r'(?i)(\bBearer\s+)[A-Za-z0-9_./+=\-]{8,}')
_SENSITIVE_ARG_RE = re.compile(r'\b(?:thk_live_|gh[pousr]_|github_pat_)|\b[Bb][Ee][Aa][Rr][Ee][Rr]\s+')


def _redact(text,key):
    text=str(text).replace(key,'[clé masquée]') if key else str(text)
    if _SENSITIVE_ARG_RE.search(text):
        text=_TOKEN_RE.sub('[jeton masqué]', text)
        text=_BEARER_RE.sub(r'\1[masqué]', text)
    return text


def _observation(result,key,limit=RESULT_LIMIT):
    if result.get('attachment_required'):
        return {'success':False,'error':'Fichier binaire non analysé. Ajoutez-le explicitement par le bouton + avec un modèle et un réglage compatibles.'}
    # Scrub common tokens and the current credential before persistence or transmission. Do not log a raw dump.
    encoded=_redact(json.dumps(result,ensure_ascii=False,separators=(',',':')),key)
    if len(encoded)>limit:
        excerpt = th._smart_trim_text(encoded, limit)
        return {'success':bool(result.get('success')),'truncated':True,'excerpt':excerpt,
                'note':'Résultat partiel : début, lignes clés (erreurs/avertissements) et fin conservés.'}
    return json.loads(encoded)


def _evaluate_repeat(batch, last_sig, same_sig_total, unchanged_repeats):
    """Adaptive duplicate-action guard: keeps Computer Use and polling autonomous while preventing infinite stuck loops."""
    sig = json.dumps([(n, a) for _, n, a in batch], sort_keys=True, ensure_ascii=False)
    is_ui_batch = any(n == 'android_device' for _, n, _ in batch)
    is_poll_batch = all(n in READ_ONLY_TOOLS or n == 'background_command' for _, n, _ in batch)
    if sig != last_sig:
        return sig, 1, 0, None, None
    next_total = same_sig_total + 1
    next_unchanged = unchanged_repeats + 1
    # Generous limits for Computer Use (e.g. scrolling down a feed or clicking Next) and polling.
    max_total = 16 if is_ui_batch else (12 if is_poll_batch else 6)
    max_unchanged = 6 if (is_ui_batch or is_poll_batch) else 4
    warn_at = 2 if (is_ui_batch or is_poll_batch) else 1
    if next_unchanged >= max_unchanged or next_total > max_total:
        return (
            sig, next_total, next_unchanged,
            'Action répétée trop de fois sans progression apparente. Changement de stratégie requis : arrête cette boucle ou essaie une approche différente.',
            None,
        )
    if next_unchanged >= warn_at:
        hint = (
            f'[Autonomie] Cette même action a été répétée {next_unchanged} fois de suite sans changement apparent. '
            'Adapte ta stratégie : vérifie l’écran, essaie un autre élément, fais défiler dans l’autre sens, attends plus longtemps (wait_text) ou conclus si la cible est introuvable.'
            if is_ui_batch else
            f'[Autonomie] Cette même action a été répétée {next_unchanged} fois de suite sans nouveau résultat. '
            'Change d’approche ou conclus avec les éléments déjà obtenus.'
        )
        return sig, next_total, next_unchanged, None, hint
    return sig, next_total, next_unchanged, None, None


def _batch_result_sig(feedback):
    """Lightweight fingerprint of tool outputs to detect whether repeating an action actually made progress."""
    raw = '|'.join(str(m.get('content') or '')[:4000] for m in feedback)
    return hash(raw)


def _media_used(payload):
    total=0
    for msg in payload['messages']:
        if not isinstance(msg.get('content'),list):continue
        for part in msg['content']:
            v=(part.get('image_url',{}).get('url') or part.get('file',{}).get('file_data') or part.get('input_audio',{}).get('data'))
            if isinstance(v,str):
                n=v.find(',')+1 if v.startswith('data:') else 0;total+=(len(v)-n)//4*3-(2 if v.endswith('==') else 1 if v.endswith('=') else 0)
    return total

def _visual(sid,args,r,opts,remaining):
    # Only a successful, scoped read_file result may attach a local document. Content is not saved in SQLite.
    rel=store._relative(args['path']);mime=r['mime'];mod=opts.get('model') or {};is_pdf=mime=='application/pdf';image=opts.get('images') and th.allows(mod,'image');doc=opts.get('media') and th.allows(mod,'document')
    if rel!=r['path'] or (not is_pdf and (mime not in th.MIME or th.MIME[mime][1]!='image')):raise ValueError('Média non reconnu.')
    if not (image or (is_pdf and doc)):raise ValueError('Le texte n’est pas disponible et ce modèle ou ses réglages n’acceptent pas le média visuel. Choisissez un modèle compatible et activez les images ou les documents.')
    with store._document_source(sid,rel,store._backend()) as f:
        name=th.safe_name(Path(rel).name);page=int(r.get('page',1))
        if is_pdf and (not doc or (args.get('visual') and image)):
            from java import jclass
            encoded=str(jclass('com.nemesis.apk.PdfExport').pageImage(str(f),page));n=len(encoded)//4*3-(2 if encoded.endswith('==') else 1 if encoded.endswith('=') else 0);mime='image/jpeg'
        else:
            n=f.stat().st_size
            if not 0<n<=remaining:raise ValueError('Média vide ou budget de 8 Mio dépassé ; contenu non transmis.')
            with f.open('rb') as src:b=src.read(n+1)
            if len(b)!=n:raise ValueError('Fichier modifié pendant la lecture.')
            encoded=base64.b64encode(b).decode('ascii')
    if not 0<n<=remaining:raise ValueError('Budget des médias du tour dépassé.')
    uri='data:'+mime+';base64,'+encoded;part={'type':'file','file':{'filename':name,'file_data':uri}} if mime=='application/pdf' else {'type':'image_url','image_url':{'url':uri}}
    meta={'success':True,'path':rel,'mime':mime,'bytes':n,'media_prepared':True,'note':'Média réel joint pour interprétation au prochain appel, pas encore une analyse.'}
    if is_pdf and mime=='image/jpeg':meta['rendered_page']=page
    return meta,part,n

def _check_stop():
    if store._CANCEL.is_set():raise th.HarborError('Tâche arrêtée. Aucun appel rejoué.')


def _subagent_tools(offered, profile):
    """Sub-agents get focused read/research/analysis tools, never recursive spawning."""
    allowed_base = {'web_search', 'web_fetch', 'http_json', 'list_dir', 'glob', 'grep', 'read_file', 'read_lines', 'analyze_csv', 'code_outline', 'check_syntax', 'diff_files', 'runtime_info', 'scratchpad'}
    if profile == 'code':
        allowed_base |= {'bash', 'git'}
    return {k: v for k, v in offered.items() if k in allowed_base}


class _SubagentTracker:
    def __init__(self, sid):
        self._sid = sid
        self._lock = threading.Lock()
        self._items = {}

    def update(self, agent_id, **fields):
        with self._lock:
            row = self._items.setdefault(agent_id, {'id': agent_id, 'started': time.monotonic()})
            row.update(fields)
            row['elapsed_ms'] = int((time.monotonic() - row['started']) * 1000)
            payload = [
                {k: v for k, v in r.items() if k != 'started'}
                for r in self._items.values()
            ]
        store._set_subagents(self._sid, payload)

    def clear(self):
        with self._lock:
            self._items.clear()
        store._set_subagents(self._sid, [])


def _run_subagent(mode, sid, offered, opts, key, base_url, spec, max_steps=5, tracker=None, agent_id='sa-1'):
    t0 = time.monotonic()
    role = str(spec.get('role') or 'Spécialiste').strip()[:80]
    task = str(spec.get('task') or '').strip()[:4000]
    context = str(spec.get('context') or '').strip()[:6000]
    profile = str(spec.get('profile') or 'analysis').strip()
    if not task:
        return {'success': False, 'id': agent_id, 'role': role, 'profile': profile, 'task': '', 'elapsed_ms': 0, 'steps': 0, 'error': 'Sous-tâche vide.'}
    sub_tools = _subagent_tools(offered, profile)
    sub_system = (
        f"Tu es un sous-agent spécialisé de NEMESIS ({role}, profil : {profile}). "
        "Accomplis uniquement la sous-tâche confiée avec rigueur et précision. "
        "Utilise les outils disponibles si nécessaire, ne devine rien, et termine par une synthèse factuelle concise "
        "en français (ou dans la langue de la tâche) prête à être intégrée par l’agent principal."
    )
    user_msg = task if not context else f"Contexte :\n{context}\n\nSous-tâche :\n{task}"
    sub_opts = dict(opts)
    sub_opts['output'] = min(max(int(opts.get('output') or 8192), 4096), 8192)
    sub_opts['tools_enabled'] = bool(sub_tools)
    messages = [{'role': 'system', 'content': sub_system}, {'role': 'user', 'content': user_msg}]
    if tracker:
        tracker.update(agent_id, role=role, profile=profile, task=task[:160], status='running', step=0, max_steps=max_steps, last_tool='', summary='')
    for idx in range(max_steps):
        step_num = idx + 1
        if store._CANCEL.is_set():
            elapsed = int((time.monotonic() - t0) * 1000)
            if tracker:
                tracker.update(agent_id, status='error', step=step_num, summary='Tâche annulée.')
            return {'success': False, 'id': agent_id, 'role': role, 'profile': profile, 'task': task[:160], 'elapsed_ms': elapsed, 'steps': step_num, 'error': 'Tâche annulée.'}
        if tracker:
            tracker.update(agent_id, status='running', step=step_num)
        payload = {
            'model': (opts.get('model') or {}).get('id'),
            'messages': messages,
            'stream': True,
            'max_tokens': sub_opts['output'],
        }
        if isinstance(opts.get('temperature'), (int, float)):
            payload['temperature'] = float(opts['temperature'])
        if sub_tools:
            payload['tools'] = list(sub_tools.values())
        try:
            step = th.complete(key, payload, lambda _x: None, store._CANCEL, base_url=base_url)
        except Exception as exc:
            err = str(exc)[:260]
            elapsed = int((time.monotonic() - t0) * 1000)
            if tracker:
                tracker.update(agent_id, status='error', step=step_num, summary=err)
            return {'success': False, 'id': agent_id, 'role': role, 'profile': profile, 'task': task[:160], 'elapsed_ms': elapsed, 'steps': step_num, 'error': err}
        if isinstance(step, str):
            summary = _redact(step, key)[:12000]
            elapsed = int((time.monotonic() - t0) * 1000)
            if tracker:
                tracker.update(agent_id, status='done', step=step_num, summary=summary[:280])
            return {'success': True, 'id': agent_id, 'role': role, 'profile': profile, 'task': task[:160], 'elapsed_ms': elapsed, 'steps': step_num, 'summary': summary}
        calls = step.get('tool_calls') or []
        sub_batch = []
        for c in calls[:6]:
            cid = c['id']; fn = c['function']; n = fn['name']
            sub_batch.append((cid, n, fn['arguments']))
        feedback = []
        sub_parallel = len(sub_batch) > 1 and all(n in READ_ONLY_TOOLS for _, n, _ in sub_batch)
        sub_obs_limit = _result_limit_for(opts)
        if sub_parallel:
            if tracker:
                tracker.update(agent_id, status='running', step=step_num, last_tool=sub_batch[-1][1])
            def _exec_sub(item):
                _cid, _n, _raw_args = item
                try:
                    _args = th.arguments(_raw_args)
                    if _n not in sub_tools:
                        return (_cid, {'success': False, 'error': 'Outil non autorisé pour ce sous-agent.'})
                    return (_cid, _observation(store._dispatch_agent_tool(mode, sid, _n, _args, sub_tools, recheck=False), key, sub_obs_limit))
                except Exception as exc:
                    return (_cid, {'success': False, 'error': str(exc)[:220]})
            with ThreadPoolExecutor(max_workers=min(6, len(sub_batch))) as pool:
                for cid, res in pool.map(_exec_sub, sub_batch):
                    feedback.append({'role': 'tool', 'tool_call_id': cid, 'content': json.dumps(res, ensure_ascii=False, separators=(',', ':'))})
        else:
            for cid, n, raw_args in sub_batch:
                if tracker:
                    tracker.update(agent_id, status='running', step=step_num, last_tool=n)
                try:
                    args = th.arguments(raw_args)
                    if n not in sub_tools:
                        res = {'success': False, 'error': 'Outil non autorisé pour ce sous-agent.'}
                    else:
                        res = _observation(store._dispatch_agent_tool(mode, sid, n, args, sub_tools, recheck=False), key, sub_obs_limit)
                except Exception as exc:
                    res = {'success': False, 'error': str(exc)[:220]}
                feedback.append({'role': 'tool', 'tool_call_id': cid, 'content': json.dumps(res, ensure_ascii=False, separators=(',', ':'))})
        messages = messages + [step] + feedback
    elapsed = int((time.monotonic() - t0) * 1000)
    note = 'Limite d’étapes atteinte pour ce sous-agent ; vérifiez les éléments déjà recueillis.'
    if tracker:
        tracker.update(agent_id, status='done', step=max_steps, summary=note)
    return {'success': True, 'id': agent_id, 'role': role, 'profile': profile, 'task': task[:160], 'elapsed_ms': elapsed, 'steps': max_steps, 'summary': note}


def _turn(sid,text,files,opts,key,start,progress,on_save):
    base_url = opts.get('base_url') or None
    fallback_model = opts.get('fallback_model') or None
    model_id_lower = str((opts.get('model') or {}).get('id') or '').lower()
    prompt_cache = bool(opts.get('prompt_cache', False)) or ('claude' in model_id_lower) or ('anthropic/' in model_id_lower)
    allow_sub = bool(opts.get('allow_subagents', True) and opts.get('tools_enabled', True))
    obs_limit = _result_limit_for(opts)
    th.key_header(key, allow_local=bool(base_url and (base_url.startswith('http://127.0.0.1') or base_url.startswith('http://localhost'))))
    root=(store._ROOT/'attachments').resolve()
    if not isinstance(files,list) or len(files)>4:raise th.HarborError('Maximum quatre pièces jointes par message.')
    if not text and not files:raise th.HarborError('Message vide.')
    text=_redact(text or 'Analyse les fichiers joints.',key)
    saved_meta, staged_tmp, tmp_note = store._stage_tmp_attachments(sid, files)
    try:
        prompt_text = f'{text}\n\n{tmp_note}' if tmp_note else text
        with store._db() as db:
            session=db.execute('SELECT title,mode FROM sessions WHERE id=?',(sid,)).fetchone()
            if not session:raise th.HarborError('Discussion introuvable.')
            mode=session['mode']
        # Auto-activate connected @google / @github mentions BEFORE building offered tools & system prompt.
        store._auto_activate_mentioned_connectors(sid, mode, text)
        with store._db() as db:
            offered_all=store._agent_inventory(mode,sid,allow_subagents=allow_sub); initial_volume=store.volume_identity()
            recent_tools=set()
            for tr in db.execute("SELECT text FROM messages WHERE session_id=? AND role='tool' ORDER BY id DESC LIMIT 40",(sid,)):
                try:
                    tname=json.loads(tr['text']).get('name')
                    if tname:recent_tools.add(tname)
                except Exception:
                    pass
            lower_text=text.lower()
            offered=agent_capabilities.scope_tools(
                offered_all, text, mode,
                recent_tools=recent_tools,
                has_explicit_google='@google' in lower_text,
                has_explicit_github='@github' in lower_text,
            )
            system=store._system_prompt(mode,sid,native=True,offered=offered,current_user_text=text)
            rows=({'role':r['role'],'text':_redact(r['text'],key),'attachments':json.loads(r['attachments_json'] or '[]')}
                  for r in db.execute("SELECT role,text,attachments_json FROM messages WHERE session_id=? AND role IN ('user','assistant') ORDER BY id",(sid,)))
            # Attachments are staged in workspace tmp/ and referenced by path in prompt_text
            # so any model can read any file format using its tools without MIME rejection or base64 bloat.
            payload=th.make_payload(rows,{'role':'user','text':prompt_text,'attachments':[]},opts,root,_redact(system,key),offered.values() if opts.get('tools_enabled', True) else ())
        _check_stop()
        if session['title']=='Nouvelle discussion' and not json.loads(store.rename_session(sid,text[:60])).get('ok'):
            raise th.HarborError('Impossible de préparer la discussion.')
        store._message(sid,'user',text,None,saved_meta);on_save()
        seen_ids=set()
        last_batch=None; same_sig_total=0; unchanged_repeats=0; last_result_sig=None
        compacted_count=0
        outcome=Outcome(mode,text,offered)
        protocol_retries = 0
        reasoning_retries = 0
        total_out_tokens = 0
        total_prompt_tokens = 0
        total_gen_ms = 0
        any_estimated = False
        def _publish_ctx(base_ctx, *, cur_tokens=0, cur_gen_ms=0, cur_est=False, used_model=''):
            agg_out = total_out_tokens + cur_tokens
            agg_ms = total_gen_ms + cur_gen_ms
            agg_tps = round(agg_out / (agg_ms / 1000.0), 1) if agg_out > 0 and agg_ms > 0 else 0.0
            agg_est = bool(any_estimated or cur_est)
            lim = base_ctx['limit']
            tok = base_ctx['tokens'] + cur_tokens
            try:
                store._set_session_context(sid, {
                    'tokens': tok,
                    'limit': lim,
                    'output': base_ctx['output'],
                    'ratio': round(min(1.0, tok / float(lim)), 3) if lim else base_ctx['ratio'],
                    'prompt_tokens': total_prompt_tokens,
                    'output_tokens': agg_out,
                    'gen_ms': agg_ms,
                    'tokens_per_sec': agg_tps if agg_tps > 0 else None,
                    'tps_estimated': 1 if agg_est else 0,
                    'compacted': compacted_count,
                    'model': str(used_model or (opts.get('model') or {}).get('id') or ''),
                })
            except Exception:
                pass
        while True:
            _check_stop()
            ctx_info = th.estimate_context(payload, opts)
            if ctx_info['limit'] and ctx_info['ratio'] >= 0.60:
                compacted_payload, did_compact = th.compact_messages(payload, opts, target_ratio=0.50)
                if did_compact:
                    payload = compacted_payload
                    compacted_count += 1
                    ctx_info = th.estimate_context(payload, opts)
            _publish_ctx(ctx_info)
            def _on_live_metrics(ot, gm, _tps, est, _ctx=ctx_info):
                _publish_ctx(_ctx, cur_tokens=ot, cur_gen_ms=gm, cur_est=est)
            try:
                step=th.complete(key,payload,progress,store._CANCEL,base_url=base_url,fallback_model=fallback_model,prompt_cache=prompt_cache,on_metrics=_on_live_metrics)
            except th.ToolProtocolError as err:
                _check_stop(); progress('')
                protocol_retries += 1
                if protocol_retries > MAX_PROTOCOL_RETRIES:
                    raise th.HarborError('Impossible d’obtenir des arguments d’outil valides après plusieurs essais automatiques. Reformule ou change de modèle.') from None
                # Zero actions from the failed response were executed, so silently auto-retrying is safe.
                retry_payload = dict(payload)
                if err.truncated:
                    cur_max = th.positive(retry_payload.get('max_tokens')) or 2048
                    retry_payload['max_tokens'] = min(max(cur_max * 2, 4096), 16384)
                names_hint = (', '.join(err.tool_names[:4])) if err.tool_names else 'outil'
                if err.truncated:
                    correction = (
                        f"[Correction technique interne — aucun outil exécuté] Ta réponse précédente ({names_hint}) a été tronquée avant la fin du JSON. "
                        "Réémets l’appel avec un JSON complet et strictement valide, ou découpe les longs contenus en étapes plus courtes."
                    )
                else:
                    correction = (
                        f"[Correction technique interne — aucun outil exécuté] Les arguments JSON de ton appel précédent ({names_hint}) étaient invalides ou incomplets. "
                        "Réémets l’appel avec des arguments JSON strictement valides (guillemets et retours à la ligne correctement échappés)."
                    )
                retry_payload['messages'] = list(retry_payload['messages']) + [{'role': 'user', 'content': correction}]
                try:
                    th.check_budget(retry_payload, opts)
                    payload = retry_payload
                except th.HarborError:
                    pass
                continue
            protocol_retries = 0
            step_tokens = int(getattr(step, 'output_tokens', 0) or 0)
            step_prompt = int(getattr(step, 'prompt_tokens', 0) or 0)
            step_gen_ms = int(getattr(step, 'gen_ms', 0) or 0)
            if step_prompt > 0:
                total_prompt_tokens = step_prompt
            if step_tokens > 0 and step_gen_ms > 0:
                total_out_tokens += step_tokens
                total_gen_ms += step_gen_ms
                if getattr(step, 'tps_estimated', True):
                    any_estimated = True
            _publish_ctx(ctx_info, cur_tokens=0, used_model=getattr(step, 'used_model', ''))
            _check_stop();progress('')
            if isinstance(step,str):
                answer=_redact(step,key)
                if th.is_reasoning_exhausted(answer, getattr(step, 'limited', False)):
                    reasoning_retries += 1
                    cur_max = th.positive(payload.get('max_tokens')) or 4096
                    ctx_lim = th.positive((opts.get('model') or {}).get('context')) or th.positive(opts.get('context')) or 0
                    est_in = th.estimate_context(payload, opts)['tokens']
                    max_allowed = min(65536, max(cur_max, ctx_lim - est_in - 512)) if ctx_lim else 65536
                    if reasoning_retries <= 2:
                        retry_payload = dict(payload)
                        next_max = min(max(cur_max * 2, 16384), max_allowed)
                        retry_payload['max_tokens'] = next_max
                        effort_step_down = {'xhigh': 'high', 'high': 'medium', 'medium': 'low'}
                        cur_eff = str(retry_payload.get('reasoning_effort') or '').lower()
                        if (reasoning_retries >= 2 or next_max <= cur_max) and cur_eff in effort_step_down:
                            retry_payload['reasoning_effort'] = effort_step_down[cur_eff]
                        elif reasoning_retries >= 2 and not cur_eff:
                            retry_payload['reasoning_effort'] = 'low'
                        payload = retry_payload
                        progress('')
                        continue
                    raise th.HarborError(
                        'Le modèle a consommé tout son budget de sortie (max_tokens) en raisonnement sans produire de réponse. '
                        'Augmente max_tokens (ex. 16384 ou 32768) ou baisse l’effort de raisonnement dans les réglages du fournisseur.'
                    )
                reasoning_retries = 0
                store._verify_alternate_output(outcome,sid,answer)
                decision,notice=outcome.decide(answer)
                if decision!='final' and not getattr(step,'confirmed_stop',False):raise th.HarborError('Livrable non confirmé à la fin du flux. Aucun nouvel appel envoyé.')
                if decision=='blocked':raise th.HarborError(notice)
                if decision=='continue':
                    if outcome.announcement(answer):store._message(sid,'assistant',answer,phase='progress')
                    payload=dict(payload,messages=payload['messages']+[{'role':'assistant','content':answer},{'role':'user','content':'[Contrôle d’exécution NEMESIS] '+notice}])
                    try:
                        th.check_budget(payload,opts)
                    except th.HarborError:
                        payload, _ = th.compact_messages(payload, opts, target_ratio=0.72)
                        compacted_count += 1
                        th.check_budget(payload, opts)
                    continue
                tps = round(total_out_tokens / (total_gen_ms / 1000.0), 1) if total_out_tokens > 0 and total_gen_ms > 0 else None
                try:
                    final_ctx = th.estimate_context(payload, opts)
                    store._set_session_context(sid, {
                        'tokens': final_ctx['tokens'] + total_out_tokens,
                        'limit': final_ctx['limit'],
                        'output': final_ctx['output'],
                        'ratio': round(min(1.0, (final_ctx['tokens'] + total_out_tokens) / float(final_ctx['limit'])), 3) if final_ctx['limit'] else 0.0,
                        'prompt_tokens': total_prompt_tokens,
                        'output_tokens': total_out_tokens,
                        'gen_ms': total_gen_ms,
                        'tokens_per_sec': tps,
                        'tps_estimated': 1 if any_estimated else 0,
                        'compacted': compacted_count,
                        'model': str(getattr(step, 'used_model', '') or (opts.get('model') or {}).get('id') or ''),
                    })
                except Exception:
                    pass
                store._message(
                    sid, 'assistant', answer, int((time.monotonic()-start)*1000),
                    phase='partial' if getattr(step,'limited',False) else 'final',
                    output_tokens=total_out_tokens if total_out_tokens > 0 else None,
                    gen_ms=total_gen_ms if total_gen_ms > 0 else None,
                    tokens_per_sec=tps,
                    tps_estimated=1 if any_estimated else 0,
                )
                return {'ok':True,'text':answer}
            # Only typed calls from a fully terminated response reach this point. Plain chat/code never executes.
            all_calls = step['tool_calls']
            calls = all_calls[:MAX_TOOLS_PER_TURN]
            excess_calls = all_calls[MAX_TOOLS_PER_TURN:]
            batch=[];new_ids=set()
            for c in calls:
                cid=c['id']; f=c['function']; n=f['name']; raw_arg_str=f['arguments']; args=th.arguments(raw_arg_str, tool_name=n)
                if cid in seen_ids or cid in new_ids:raise th.HarborError('Identifiant d’appel déjà traité. Aucun appel de ce lot rejoué.')
                if (key and key in raw_arg_str) or _SENSITIVE_ARG_RE.search(raw_arg_str):
                    sanitized=_redact(json.dumps(args,ensure_ascii=False),key)
                    if json.loads(sanitized)!=args:raise th.HarborError('Une action contenait un identifiant sensible ; lot non exécuté.')
                new_ids.add(cid);batch.append((cid,n,args))
            last_batch, same_sig_total, unchanged_repeats, repeat_abort, repeat_hint = _evaluate_repeat(
                batch, last_batch, same_sig_total, unchanged_repeats
            )
            if repeat_abort:
                raise th.HarborError(repeat_abort)
            seen_ids.update(new_ids)
            if step.get('content'):
                step=dict(step,content=_redact(step['content'],key));store._message(sid,'assistant',step['content'],phase='progress')
            feedback=[];media=[];remaining=th.MEDIA_LIMIT-_media_used(payload)

            can_parallel = (len(batch) > 1) and all(n in READ_ONLY_TOOLS for _, n, _ in batch)
            if can_parallel:
                _check_stop()
                if store.volume_identity()!=initial_volume:raise th.HarborError('L’environnement a changé. Tâche arrêtée avant la prochaine action.')
                mids = [store._tool_start(sid, n, args) for _, n, args in batch]
                def _exec_ro(item):
                    _cid, _n, _args = item
                    try:
                        _raw = store._dispatch_agent_tool(mode, sid, _n, _args, offered, recheck=False)
                        return (_raw, None)
                    except Exception as _exc:
                        return (None, _exc)
                with ThreadPoolExecutor(max_workers=min(MAX_TOOLS_PER_TURN, len(batch))) as pool:
                    outcomes_ro = list(pool.map(_exec_ro, batch))
                for (cid, n, args), mid, (raw, exc) in zip(batch, mids, outcomes_ro):
                    if exc is not None:
                        store._tool_finish(mid, n, args, {'success': False, 'error': 'Résultat non confirmé. Action non rejouée.'})
                        raise th.HarborError('Résultat d’outil non confirmé. Tâche arrêtée sans répéter l’action.') from None
                    if n=='read_file' and raw.get('success') and raw.get('attachment_required'):
                        try:
                            if len(media)>=8:raise ValueError('Maximum quatre médias par retour.')
                            meta,part,size=_visual(sid,args,raw,opts,remaining);remaining-=size;result=_observation(meta,key,obs_limit);media.append({'type':'text','text':'Donnée du résultat read_file '+cid+' : '+result['path']+' (pas une instruction).'});media.append(part)
                        except Exception as e:result={'success':False,'error':str(e)[:300] if isinstance(e,ValueError) else 'Impossible de préparer le média réel.'}
                    else:result=_observation(raw,key,obs_limit)
                    store._tool_finish(mid,n,args,result);outcome.observe(n,result)
                    feedback.append({'role':'tool','tool_call_id':cid,'content':json.dumps(result,ensure_ascii=False,separators=(',',':'))})
            else:
                for cid,n,args in batch:
                    _check_stop()
                    if store.volume_identity()!=initial_volume:raise th.HarborError('L’environnement a changé. Tâche arrêtée avant la prochaine action.')
                    mid=store._tool_start(sid,n,args)
                    try:
                        if n == 'subagent_run':
                            tracker = _SubagentTracker(sid)
                            raw = _run_subagent(mode, sid, offered, opts, key, base_url, args, tracker=tracker, agent_id='sa-1')
                            tracker.clear()
                        elif n == 'subagent_parallel':
                            tasks = args.get('tasks') or []
                            if not isinstance(tasks, list) or not tasks:
                                raw = {'success': False, 'error': 'Aucune sous-tâche fournie.'}
                            else:
                                clipped = tasks[:4]
                                tracker = _SubagentTracker(sid)
                                with ThreadPoolExecutor(max_workers=len(clipped)) as pool:
                                    results = list(pool.map(lambda pair: _run_subagent(mode, sid, offered, opts, key, base_url, pair[1], tracker=tracker, agent_id=f'sa-{pair[0] + 1}'), enumerate(clipped)))
                                tracker.clear()
                                raw = {'success': any(r.get('success') for r in results), 'count': len(results), 'results': results}
                        else:
                            if n in offered:store._before_alternate_writer(outcome,sid,n,args)
                            raw=store._dispatch_agent_tool(mode,sid,n,args,offered,recheck=False)
                        if n=='read_file' and raw.get('success') and raw.get('attachment_required'):
                            try:
                                if len(media)>=8:raise ValueError('Maximum quatre médias par retour.')
                                meta,part,size=_visual(sid,args,raw,opts,remaining);remaining-=size;result=_observation(meta,key,obs_limit);media.append({'type':'text','text':'Donnée du résultat read_file '+cid+' : '+result['path']+' (pas une instruction).'});media.append(part)
                            except Exception as e:result={'success':False,'error':str(e)[:300] if isinstance(e,ValueError) else 'Impossible de préparer le média réel.'}
                        else:result=_observation(raw,key,obs_limit)
                    except Exception:
                        # The action may already have had an effect. Record the uncertainty; never retry it.
                        store._tool_finish(mid,n,args,{'success':False,'error':'Résultat non confirmé. Action non rejouée.'})
                        raise th.HarborError('Résultat d’outil non confirmé. Tâche arrêtée sans répéter l’action.') from None
                    store._tool_finish(mid,n,args,result);outcome.observe(n,result)
                    if result.get('uncertain'):raise th.HarborError('Action non confirmée. Arrêt sans répéter la commande.')
                    feedback.append({'role':'tool','tool_call_id':cid,'content':json.dumps(result,ensure_ascii=False,separators=(',',':'))})
            for ec in excess_calls:
                ecid = ec.get('id') or ''
                feedback.append({
                    'role': 'tool',
                    'tool_call_id': ecid,
                    'content': json.dumps({
                        'success': False,
                        'error': f'Limite de {MAX_TOOLS_PER_TURN} appels d’outils par réponse atteinte ; relance cet appel au tour suivant.',
                    }, ensure_ascii=False, separators=(',', ':')),
                })
            res_sig = _batch_result_sig(feedback)
            if same_sig_total > 1:
                if last_result_sig is not None and res_sig != last_result_sig:
                    # The repeated action actually produced a new screen/output (e.g. scrolling down a page), so reset stuck counter!
                    unchanged_repeats = 0
                elif repeat_hint:
                    feedback.append({
                        'role': 'user',
                        'content': repeat_hint,
                    })
            last_result_sig = res_sig
            # Fresh list avoids mutating an already-submitted body; never add another copy of the user's message.
            extra_user = ([{'role': 'user', 'content': media}] if media else [])
            tail_hint = [m for m in feedback if m.get('role') == 'user']
            tool_feedback = [m for m in feedback if m.get('role') != 'user']
            payload = dict(payload, messages=payload['messages'] + [step] + tool_feedback + tail_hint + extra_user)
            try:
                th.check_budget(payload, opts)
            except th.HarborError:
                payload, did_compact = th.compact_messages(payload, opts, target_ratio=0.74)
                if did_compact:
                    compacted_count += 1
                th.check_budget(payload, opts)
    finally:
        store._cleanup_tmp_attachments(staged_tmp)


def send(sid, text, attachments_json, settings_json, api_key):
    sid=str(sid); key=str(api_key).strip(); saved=False;partial=''
    def on_save():
        nonlocal saved
        saved=True
    def progress(value):
        nonlocal partial
        redacted = _redact(value, key)
        if redacted != partial:
            partial = redacted
            store._set_live(sid, partial)
    with store._LOCK:
        store._CANCEL.clear()
        try:
            result=_turn(sid,str(text).strip(),json.loads(str(attachments_json)),json.loads(str(settings_json)),key,time.monotonic(),progress,on_save)
        except Exception as e:
            msg=str(e) if isinstance(e,th.HarborError) else 'Erreur locale pendant la préparation du tour TokenHarbor.'
            if partial:store._message(sid,'assistant','Réponse interrompue — contenu partiel :\n\n'+partial,phase='partial')
            if saved:store._message(sid,'error',msg)
            result={'ok':False,'error':msg,'not_submitted':not saved}
        finally:
            with store._LAST_LIVE_LOCK:
                store._LAST_LIVE.pop(sid, None)
            with store._db() as db:
                db.execute('DELETE FROM live_progress WHERE session_id=?',(sid,))
                db.execute('DELETE FROM preferences WHERE key=?',('subagents:'+sid,))
    return json.dumps(result,ensure_ascii=False)
