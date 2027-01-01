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


if __name__ == '__main__':
    unittest.main()
