"""Fail-closed runtime inventory and source fingerprint tests."""
import json
from pathlib import Path
import subprocess
import tempfile
import unittest

from check_runtime_results import MANIFEST, fingerprint, labels, verify


class RuntimeResultsTests(unittest.TestCase):
    def setUp(self):
        self.expected = json.loads(MANIFEST.read_text(encoding='utf-8'))
        self.compose = self.expected['compose'].copy()
        self.kube = self.expected['kubernetes'].copy()

    def test_full_inventory(self):
        self.assertEqual(verify(self.expected, self.compose, self.kube), 381)

    def test_compose_inventory(self):
        self.assertEqual(verify(self.expected, self.compose), 170)

    def test_missing_assertion(self):
        with self.assertRaisesRegex(ValueError, 'Compose assertion'):
            verify(self.expected, self.compose[:-1], self.kube)

    def test_duplicate_assertion(self):
        self.kube[1] = self.kube[0]
        with self.assertRaisesRegex(ValueError, 'Kubernetes assertion'):
            verify(self.expected, self.compose, self.kube)

    def test_reordered_assertions(self):
        self.compose[0], self.compose[1] = self.compose[1], self.compose[0]
        with self.assertRaisesRegex(ValueError, 'Compose assertion'):
            verify(self.expected, self.compose, self.kube)

    def test_renamed_assertion(self):
        self.kube[-1] += ' changed'
        with self.assertRaisesRegex(ValueError, 'Kubernetes assertion'):
            verify(self.expected, self.compose, self.kube)

    def test_bad_manifest(self):
        self.expected['compose'][1] = self.expected['compose'][0]
        with self.assertRaisesRegex(ValueError, 'Invalid manifest uniqueness'):
            verify(self.expected, self.compose, self.kube)

    def test_empty_kubernetes_log_is_not_skipped(self):
        with self.assertRaisesRegex(ValueError, 'Kubernetes assertion'):
            verify(self.expected, self.compose, [])

    def test_transcript_utf8_bom_crlf(self):
        with tempfile.TemporaryDirectory() as temp:
            log = Path(temp) / 'test.log'
            log.write_bytes(b'\xef\xbb\xbfHeader\r\n [PASS] first\r\n[PASS] second\r\nFooter\r\n')
            self.assertEqual(labels(log), ['first', 'second'])

    def test_fingerprint_detects_changes_not_ignored_outputs(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            subprocess.run(['git', 'init', '-q'], cwd=root, check=True)
            (root / '.gitignore').write_text('*.log\n', encoding='utf-8')
            path = root / 'README.md'
            path.write_text('before', encoding='utf-8')
            initial = fingerprint(root)
            (root / 'test.log').write_text('ignored', encoding='utf-8')
            self.assertEqual(fingerprint(root), initial)
            path.write_text('after', encoding='utf-8')
            self.assertNotEqual(fingerprint(root), initial)


if __name__ == '__main__':
    unittest.main()
