import unittest

from link_sdk import compatible


class LinkSDKTests(unittest.TestCase):
    def test_preserves_ordinary_target_sets(self):
        original = 'targets: [ x86_64-macos, arm64e-macos ]'
        self.assertEqual(compatible(original), original)

    def test_narrows_only_target_lists(self):
        original = ('targets: [ x86_64-macos, arm64e-macos,\n'
                    '           arm64e.x1-macos, arm64e.x1-maccatalyst ]\n'
                    'symbols: [ _arm64e.x1 ]')
        self.assertEqual(compatible(original),
                         'targets: [ x86_64-macos, arm64e-macos ]\nsymbols: [ _arm64e.x1 ]')

    def test_rejects_exclusive_exports(self):
        with self.assertRaises(ValueError):
            compatible('targets: [ arm64e.x1-macos ]')


if __name__ == '__main__':
    unittest.main()
