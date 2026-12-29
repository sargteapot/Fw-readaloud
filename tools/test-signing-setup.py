#!/usr/bin/env python3
"""Exercise the real signing preflight with fake GitHub calls and disposable keys."""
import base64
import json
import os
import pathlib
import shlex
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1]
MOCK = r'''
import base64,json,os,pathlib,sys
p=pathlib.Path(os.environ['MOCK_REMOTE']);state=json.loads(p.read_text());a=sys.argv[1:]
if a[:2]==['auth','status']: pass
elif a[:1]==['api'] and a[1].endswith('/actions/variables'): print(state.get('pin',''))
elif a[:1]==['api'] and a[1].endswith('/contents/fw-app.json'):
 print(base64.b64encode(json.dumps({'certificateSha256':state.get('public','SET_BY_PRIVATE_SIGNING_SETUP')}).encode()).decode())
elif a[:1]==['api']: print('sargteapot/Fw-readaloud')
elif a[:2]==['secret','list']: print('\n'.join(state.get('secrets',[])))
elif a[:2]==['release','list']: print(state.get('release',''))
elif a[:2]==['secret','set']:
 sys.stdin.buffer.read();state.setdefault('writes',[]).append(a[2]);state.setdefault('secrets',[]).append(a[2]);p.write_text(json.dumps(state))
elif a[:2]==['variable','set']:
 state['pin']=a[a.index('--body')+1];state.setdefault('writes',[]).append(a[2]);p.write_text(json.dumps(state))
else: raise SystemExit('Unexpected GitHub action: '+str(a))
'''

class SetupTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.base = pathlib.Path(self.tmp.name)
        self.remote = self.base / 'remote.json'
        self.remote.write_text('{}')
        self.keydir = self.base / 'signing' / 'readaloud'
        self.bindir = self.base / 'bin'
        self.bindir.mkdir()
        gh = self.bindir / 'gh'
        gh.write_text('#!' + sys.executable + '\n' + MOCK)
        gh.chmod(0o700)
        signer = self.bindir / 'apksigner'
        signer.write_text('#!/bin/sh\nexit 0\n')
        signer.chmod(0o700)
        self.env = dict(os.environ, MOCK_REMOTE=str(self.remote), PATH=str(self.bindir) + ':' + os.environ['PATH'])
        # Run only the key-identity preflight, before build dispatch or publication.
        source = (ROOT / 'tools/setup-termux.sh').read_text().split('# Activate the public certificate marker')[0]
        source = source.replace('dir="$HOME/.fw-signing/readaloud"', 'dir=' + shlex.quote(str(self.keydir)))
        source = source.replace('mkdir -p "$HOME/.fw-signing"', 'mkdir -p ' + shlex.quote(str(self.keydir.parent)))
        self.script = self.base / 'setup.sh'
        self.script.write_text(source)

    def run_setup(self):
        return subprocess.run(['bash', str(self.script)], env=self.env, text=True, capture_output=True)

    def test_generate_and_rerun_preserves_private_identity(self):
        first = self.run_setup()
        self.assertEqual(first.returncode, 0, first.stderr)
        original = (self.keydir / 'readaloud.p12').read_bytes()
        pin = json.loads(self.remote.read_text())['pin']
        second = self.run_setup()
        self.assertEqual(second.returncode, 0, second.stderr)
        self.assertEqual(original, (self.keydir / 'readaloud.p12').read_bytes())
        self.assertEqual(pin, json.loads(self.remote.read_text())['pin'])

    def test_remote_secrets_reused_without_new_private_key(self):
        self.remote.write_text(json.dumps({'pin': 'a' * 64, 'public': 'a' * 64,
            'secrets': ['FW_READALOUD_KEYSTORE_B64', 'FW_READALOUD_STORE_PASSWORD']}))
        result = self.run_setup()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(self.keydir.exists())
        self.assertNotIn('writes', json.loads(self.remote.read_text()))

    def test_incomplete_remote_setup_stops_without_generating_key(self):
        self.remote.write_text(json.dumps({'pin': 'a' * 64, 'secrets': ['FW_READALOUD_KEYSTORE_B64']}))
        self.assertNotEqual(self.run_setup().returncode, 0)
        self.assertFalse(self.keydir.exists())
        self.assertNotIn('writes', json.loads(self.remote.read_text()))

    def test_published_key_conflict_cannot_replace_remote_secrets(self):
        self.assertEqual(self.run_setup().returncode, 0)
        state = json.loads(self.remote.read_text())
        state['public'] = 'b' * 64
        state['writes'] = []
        self.remote.write_text(json.dumps(state))
        self.assertNotEqual(self.run_setup().returncode, 0)
        self.assertEqual(json.loads(self.remote.read_text())['writes'], [])

if __name__ == '__main__':
    unittest.main()
