import json
import os
import sys
import tempfile
import unittest

PY_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..'))
if PY_ROOT not in sys.path:
    sys.path.insert(0, PY_ROOT)

import types

if 'requests' not in sys.modules:
    try:
        import requests  # noqa: F401
    except ModuleNotFoundError:
        _req = types.ModuleType('requests')
        class _DummySession:
            def __init__(self): self.trust_env = False
            def mount(self, *a, **kw): pass
            def close(self): pass
        _exc = types.ModuleType('requests.exceptions')
        class _ReqErr(Exception): pass
        _exc.RequestException = _ReqErr
        _exc.SSLError = type('SSLError', (_ReqErr,), {})
        _exc.Timeout = type('Timeout', (_ReqErr,), {})
        _adapters = types.ModuleType('requests.adapters')
        _adapters.HTTPAdapter = lambda **kw: object()
        _req.Session = _DummySession
        _req.RequestException = _ReqErr
        _req.exceptions = _exc
        sys.modules['requests'] = _req
        sys.modules['requests.exceptions'] = _exc
        sys.modules['requests.adapters'] = _adapters

if 'certifi' not in sys.modules:
    try:
        import certifi  # noqa: F401
    except ModuleNotFoundError:
        _cert = types.ModuleType('certifi')
        _cert.where = lambda: ''
        sys.modules['certifi'] = _cert

import agent_capabilities
import mobile_agent
import tokenharbor_turn as tt
from providers import tokenharbor as th
import mcp_client


class EngineUpgradeTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        mobile_agent.configure(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def test_computer_use_repeat_limiter_is_autonomous(self):
        batch = [('c1', 'android_device', {'action': 'scroll', 'direction': 'down'})]
        # 1st call
        sig, total, unch, abort, hint = tt._evaluate_repeat(batch, None, 0, 0)
        self.assertIsNone(abort)
        self.assertIsNone(hint)
        # 2nd identical call (previously crashed!)
        sig, total, unch, abort, hint = tt._evaluate_repeat(batch, sig, total, unch)
        self.assertIsNone(abort)
        self.assertIsNone(hint)
        # 3rd unchanged call -> warns autonomously without aborting
        sig, total, unch, abort, hint = tt._evaluate_repeat(batch, sig, total, unch)
        self.assertIsNone(abort)
        self.assertIsNotNone(hint)
        # Screen changes -> reset unchanged counter and continue freely up to max_total
        unch = 0
        sig, total, unch, abort, hint = tt._evaluate_repeat(batch, sig, total, unch)
        self.assertIsNone(abort)
        self.assertIsNone(hint)
        # Unchanged stuck loop hits safety stop at 6
        for _ in range(5):
            sig, total, unch, abort, hint = tt._evaluate_repeat(batch, sig, total, unch)
        self.assertIsNotNone(abort)

    def test_smart_trim_preserves_error_and_tail(self):
        head = 'START_LINE ' + ('a' * 800) + '\n'
        mid = ('info ok\n' * 120) + 'FATAL: disk full error at sector 42\n' + ('info ok\n' * 120)
        tail = '\nEND_MARKER_999'
        trimmed = th._smart_trim_text(head + mid + tail, 1000)
        self.assertIn('START_LINE', trimmed)
        self.assertIn('FATAL: disk full error', trimmed)
        self.assertIn('END_MARKER_999', trimmed)
        self.assertLessEqual(len(trimmed), 1200)

    def test_context_compaction_shrinks_old_tools_and_history(self):
        msgs = [{'role': 'system', 'content': 'SYSTEM'}]
        for i in range(12):
            msgs.append({'role': 'user', 'content': f'user message {i} ' + ('x' * 300)})
            msgs.append({'role': 'assistant', 'content': f'assistant reply {i} ' + ('y' * 300)})
        for i in range(10):
            msgs.append({'role': 'tool', 'tool_call_id': f'id{i}', 'content': f'output {i} ' + ('z' * 2000)})
        payload = {'model': 'm', 'messages': msgs}
        opts = {'model': {'id': 'm', 'context': 8000}, 'output': 1000}
        before = th.estimate_context(payload, opts)['tokens']
        compacted, changed = th.compact_messages(payload, opts, target_ratio=0.70)
        after = th.estimate_context(compacted, opts)['tokens']
        self.assertTrue(changed)
        self.assertLess(after, before)
        self.assertEqual(compacted['messages'][0]['role'], 'system')

    def test_memory_v2_categories_search_and_consolidation(self):
        r1 = json.loads(mobile_agent.add_memory("Je préfère les réponses concises en français", category='', importance=3))
        self.assertTrue(r1['ok'])
        self.assertEqual(r1['category'], 'preferences')
        r2 = json.loads(mobile_agent.add_memory("Je travaille sur le projet Android NEMESIS en Kotlin", category='projets'))
        self.assertTrue(r2['ok'])
        # Near duplicate for consolidation
        mobile_agent.add_memory("Je travaille sur le projet Android NEMESIS en Kotlin.")
        found = json.loads(mobile_agent.list_memory(query='NEMESIS Kotlin'))
        self.assertTrue(any('NEMESIS' in m['content'] for m in found))
        cons = json.loads(mobile_agent.consolidate_memory())
        self.assertTrue(cons['ok'])
        self.assertGreaterEqual(cons['removed'], 1)
        by_cat = json.loads(mobile_agent.list_memory(category='preferences'))
        self.assertTrue(all(m['category'] == 'preferences' for m in by_cat))

    def test_session_truncate_fork_and_search(self):
        s = json.loads(mobile_agent.create_session('work'))
        sid = s['id']
        mobile_agent._message(sid, 'user', 'Bonjour alpha keyword')
        mobile_agent._message(sid, 'assistant', 'Réponse une')
        mobile_agent._message(sid, 'user', 'Suite beta')
        mobile_agent._message(sid, 'assistant', 'Réponse deux')
        hits = json.loads(mobile_agent.search_messages('alpha keyword'))
        self.assertTrue(any(h['id'] == sid for h in hits))
        data = json.loads(mobile_agent.get_session(sid, 20, True))
        second_id = data['messages'][1]['id']
        forked = json.loads(mobile_agent.fork_session(sid, second_id))
        self.assertTrue(forked['ok'])
        self.assertEqual(forked['count'], 2)
        trunc = json.loads(mobile_agent.truncate_from_message(sid, data['messages'][3]['id']))
        self.assertTrue(trunc['ok'])
        self.assertEqual(trunc['prompt'], 'Suite beta')

    def test_mcp_accepts_local_stdio(self):
        client = mcp_client.McpClient('local_stdio', 'echo {}', 'srv-1')
        self.assertEqual(client.transport, 'local_stdio')
        client.close()

    def test_scope_tools_cuts_bloat_and_auto_unlocks_by_intent(self):
        full = agent_capabilities.inventory(
            'work', local=True, ssh=False, public=False, memory=True,
            project=True, google=True, mcp=True, github=True, allow_subagents=True,
        )
        # Video task should stay lean without Google/GitHub/Android/Auto/MCP/Office bloat
        video_scoped = agent_capabilities.scope_tools(full, 'Crée une vidéo animée bakery en MP4 avec voix off', 'work')
        self.assertLess(len(video_scoped), len(full) // 2)
        self.assertIn('bash', video_scoped)
        self.assertIn('write_file', video_scoped)
        self.assertIn('memory_add', video_scoped)
        self.assertNotIn('gmail_search', video_scoped)
        self.assertNotIn('github_list_repos', video_scoped)
        self.assertNotIn('android_device', video_scoped)
        self.assertNotIn('mcp_call', video_scoped)
        self.assertNotIn('create_pdf', video_scoped)

        # Intent keywords or @mentions auto-unlock Google and GitHub seamlessly
        google_scoped = agent_capabilities.scope_tools(full, 'Cherche mes derniers emails dans Gmail', 'work')
        self.assertIn('gmail_search', google_scoped)
        self.assertIn('google_drive_search', google_scoped)

        mention_scoped = agent_capabilities.scope_tools(full, '@github liste les PR ouvertes', 'work', has_explicit_github=True)
        self.assertIn('github_list_prs', mention_scoped)

        # Multi-turn continuity keeps previously used domain tools unlocked
        cont_scoped = agent_capabilities.scope_tools(full, 'Continue maintenant', 'work', recent_tools={'appscript_get'})
        self.assertIn('appscript_list', cont_scoped)
        self.assertIn('appscript_get', cont_scoped)

    def test_prompt_cache_sets_three_anthropic_breakpoints_without_mutation(self):
        payload = {
            'model': 'anthropic/claude-haiku-4.5',
            'tools': [
                {'type': 'function', 'function': {'name': 'bash', 'parameters': {}}},
                {'type': 'function', 'function': {'name': 'read_file', 'parameters': {}}},
            ],
            'messages': [
                {'role': 'system', 'content': 'S' * 600},
                {'role': 'user', 'content': 'Fais une vidéo'},
                {'role': 'assistant', 'content': 'OK je regarde.'},
                {'role': 'tool', 'tool_call_id': 'c1', 'content': '{"ok":true}'},
                {'role': 'user', 'content': 'Continue'},
            ],
        }
        cached = th._maybe_prompt_cache(payload)
        # Breakpoint 1: last tool
        self.assertEqual(cached['tools'][-1].get('cache_control'), {'type': 'ephemeral'})
        self.assertNotIn('cache_control', payload['tools'][-1])
        # Breakpoint 2: system prompt
        self.assertIsInstance(cached['messages'][0]['content'], list)
        self.assertEqual(cached['messages'][0]['content'][0].get('cache_control'), {'type': 'ephemeral'})
        self.assertIsInstance(payload['messages'][0]['content'], str)
        # Breakpoint 3: rolling second-to-last message
        self.assertIsInstance(cached['messages'][-2]['content'], list)
        self.assertEqual(cached['messages'][-2]['content'][0].get('cache_control'), {'type': 'ephemeral'})
        self.assertIsInstance(payload['messages'][-2]['content'], str)

        # Non-Claude models remain untouched when not explicitly requested
        other = dict(payload, model='openai/gpt-4o')
        self.assertIs(th._maybe_prompt_cache(other), other)

    def test_active_background_jobs_parses_json_strings(self):
        orig_list = mobile_agent.proot_runtime.bg_list
        orig_logs = mobile_agent.proot_runtime.bg_logs
        try:
            mobile_agent.proot_runtime.bg_list = lambda session_id='': json.dumps({
                'success': True,
                'jobs': [{'job_id': 'j1', 'command': 'ffmpeg -i in.mp4 out.mp4', 'status': 'running', 'elapsed_s': 12}],
            })
            mobile_agent.proot_runtime.bg_logs = lambda job_id, tail_lines=80: json.dumps({
                'success': True, 'job_id': job_id, 'logs': 'frame=120',
            })
            with mobile_agent._BG_CACHE_LOCK:
                mobile_agent._BG_CACHE.clear()
            res = json.loads(mobile_agent.active_background_jobs('s1'))
            self.assertEqual(res['count'], 1)
            self.assertEqual(res['jobs'][0]['job_id'], 'j1')
            logs = json.loads(mobile_agent.bg_logs_preview('j1'))
            self.assertTrue(logs['success'])
            self.assertEqual(logs['logs'], 'frame=120')
        finally:
            mobile_agent.proot_runtime.bg_list = orig_list
            mobile_agent.proot_runtime.bg_logs = orig_logs
            with mobile_agent._BG_CACHE_LOCK:
                mobile_agent._BG_CACHE.clear()

    def test_reasoning_exhaustion_detection_and_budget_boost(self):
        err_msg = (
            'The model used its entire max_tokens budget on reasoning and returned no answer. '
            'Reasoning tokens count toward max_tokens: raise max_tokens (or lower the reasoning effort) '
            'and try again.\n\n[Limite de sortie atteinte.]'
        )
        self.assertTrue(th.is_reasoning_exhausted(err_msg, limited=True))
        self.assertFalse(th.is_reasoning_exhausted('Voici la réponse finale en français.', limited=False))

        # Small saved max_tokens (4096) with high reasoning effort is safely lifted
        opts = {
            'model': {'id': 'claude-haiku-4.5', 'context': 128000},
            'output': 4096,
            'effort': 'high',
            'tools_enabled': False,
        }
        payload = th.make_payload([], {'role': 'user', 'text': 'Crée une vidéo', 'attachments': []}, opts, self.tmp.name, 'SYS', ())
        self.assertEqual(payload['max_tokens'], 24576)

        # Unset max_tokens defaults to 16384 on >=64k context
        opts_default = {'model': {'id': 'm', 'context': 128000}, 'tools_enabled': False}
        payload_default = th.make_payload([], {'role': 'user', 'text': 'Bonjour', 'attachments': []}, opts_default, self.tmp.name, 'SYS', ())
        self.assertEqual(payload_default['max_tokens'], 16384)


if __name__ == '__main__':
    unittest.main()
