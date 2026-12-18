import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
import local


class LocalReleaseTests(unittest.TestCase):
    def test_platform_baselines(self):
        releases = [{'tagName':'v3.1.0'}, {'tagName':'v3.0.0'}]
        def remote(op, *args):
            if op == 'list':
                return json.dumps(releases)
            app = 'Mac' if args[0] == 'v3.1.0' else 'Android'
            return json.dumps({'assets':[{'name':f'C2-Link-{app}-3.zip'}],
                               'targetCommitish':'a'*40 if app == 'Mac' else 'b'*40})
        with patch.object(local, 'gh', remote), patch.object(local, 'fingerprint') as key:
            for apps in ([], ['mac'], ['android'], ['android','mac']):
                def source(app, ref='HEAD', checks=True):
                    self.assertFalse(checks)
                    if ref != 'HEAD':
                        self.assertEqual(ref, ('a' if app == 'mac' else 'b')*40)
                    return ref == 'HEAD' and app in apps
                key.side_effect = source
                self.assertEqual(local.changed(), apps)

    def test_linux_mac_build_fails_closed(self):
        with tempfile.TemporaryDirectory() as tmp:
            dest = Path(tmp)/'cache'/'C2-Link-Mac-test.zip'
            with patch.object(local.sys, 'platform', 'linux'), \
                 patch.object(local, 'artifact', return_value=dest), \
                 patch.object(local, 'run', side_effect=[None, RuntimeError('missing SDK')]) as run:
                with self.assertRaisesRegex(RuntimeError, 'missing SDK'):
                    local.build('mac', False, True)
                self.assertEqual([c.args for c in run.call_args_list],
                                 [('bash', 'mac/linux/host-tests.sh'), ('bash', 'mac/build.sh')])
                self.assertFalse(dest.exists())
                self.assertFalse(dest.with_suffix('.sha256').exists())

    def test_mac_sdk_cache_isolation(self):
        with patch.object(local, 'fingerprint', return_value='same-source'), \
             patch.dict(local.os.environ, C2_MAC_SDK_VERSION='26.1'):
            old = local.artifact('mac')
            android = local.artifact('android')
            local.os.environ['C2_MAC_SDK_VERSION'] = '27.0'
            self.assertNotEqual(old, local.artifact('mac'))
            self.assertEqual(android, local.artifact('android'))
            local.os.environ['C2_MAC_SDK_VERSION'] = 'unsupported'
            with self.assertRaises(SystemExit):
                local.artifact('mac')

    def test_cache_corruption(self):
        with tempfile.TemporaryDirectory() as tmp:
            file = Path(tmp)/'example.apk'
            file.write_bytes(b'original')
            file.with_suffix('.sha256').write_text(local.digest(file))
            self.assertTrue(local.cached(file))
            file.write_bytes(b'changed')
            self.assertFalse(local.cached(file))

    def test_draft_verification(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            packages = folder/'packages'
            packages.mkdir()
            notes = folder/'notes'
            notes.write_text('Example')
            apk = packages/'C2-Link-Android-3.1.apk'
            apk.write_bytes(b'signed')
            sums = packages/'SHA256SUMS'
            sums.write_text(local.digest(apk)+'  '+apk.name+'\n')
            manifest = dict(tag='v3.1.0', commit='abc', apps=['android'], sums=local.digest(sums))
            (folder/'source.json').write_text(json.dumps(manifest))
            calls = []
            def remote(op, *args):
                calls.append(op)
                if op == 'view':
                    return json.dumps(dict(isDraft=True, targetCommitish='abc',
                                           assets=[dict(name=p.name) for p in (apk, sums)]))
                if op == 'download':
                    for path in (apk, sums):
                        (Path(args[-1])/path.name).write_bytes(path.read_bytes())
                    if corrupt:
                        (Path(args[-1])/apk.name).write_bytes(b'changed')
                return 'simulated'
            for corrupt in (True, False):
                calls.clear()
                with patch.object(local, 'gh', remote), patch.object(local, 'version', return_value='3.1'), \
                     patch.object(local, 'output', side_effect=['abc', '', 'abc']):
                    if corrupt:
                        with self.assertRaisesRegex(SystemExit, 'download mismatch'):
                            local.publish(folder, notes, 'abc')
                        self.assertNotIn('edit', calls)
                    else:
                        local.publish(folder, notes, 'abc')
                        self.assertEqual(calls, ['create','view','download','edit'])


if __name__ == '__main__':
    unittest.main()
