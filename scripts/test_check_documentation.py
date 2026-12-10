"""Positive and negative tests of the repository-specific documentation gate."""
from pathlib import Path
import subprocess
import contextlib
import io
import tempfile
import unittest
from unittest.mock import patch

from check_documentation import (SERVICES, check_links, controller_routes,
                                 parse_markdown, render_diagrams, source_paths,
                                 verify_licenses, verify_routes, verify_versions, ROOT, MERMAID_IMAGE)

CONTROLLER = 'user-service/src/main/java/example/controller/UserController.java'
SOURCE = '@RequestMapping("/api/users")\nclass UserController {\n@GetMapping("/{id}")\n@PostMapping\n}'
API = '| GET | `/api/users/{id}` | 200 |\n| POST | `/api/users` | 201 |'


class DocumentationTests(unittest.TestCase):
    def test_closed_fences_and_anchors(self):
        headings, prose, diagrams, count = parse_markdown('readme.md', '# Title\n## Details\n```text\n# Hidden\n[x](missing)\n```\n')
        self.assertEqual(headings, {'title', 'details'})
        self.assertNotIn('missing', prose)
        self.assertEqual((diagrams, count), ([], 1))

    def test_unclosed_fence(self):
        with self.assertRaisesRegex(ValueError, 'Unclosed'):
            parse_markdown('README.md', '# Title\n```text\nhello')

    def test_mismatched_fence(self):
        with self.assertRaisesRegex(ValueError, 'Unclosed'):
            parse_markdown('README.md', '# Title\n````\n```')

    def test_skipped_heading(self):
        with self.assertRaisesRegex(ValueError, 'Skipped'):
            parse_markdown('README.md', '# Title\n### Skipped')

    def test_duplicate_anchor(self):
        with self.assertRaisesRegex(ValueError, 'Duplicate'):
            parse_markdown('README.md', '# Title\n## Foo!\n## Foo')

    def test_valid_relative_links(self):
        self.assertEqual(check_links({'docs/a.md': '[b](b.md#section) ![x](../pic.png) [web](https://example.invalid)'},
                                     {'docs/b.md': {'section'}}, {'docs/b.md', 'pic.png'}), 2)

    def test_missing_link(self):
        with self.assertRaisesRegex(ValueError, 'Missing relative'):
            check_links({'README.md': '[x](missing.md)'}, {}, set())

    def test_wrong_case_link(self):
        with self.assertRaisesRegex(ValueError, 'Missing relative'):
            check_links({'README.md': '[x](Docs.md)'}, {}, {'docs.md'})

    def test_missing_anchor(self):
        with self.assertRaisesRegex(ValueError, 'Missing Markdown anchor'):
            check_links({'README.md': '[x](#bad)'}, {'README.md': {'good'}}, {'README.md'})

    def test_outside_repository_link(self):
        with self.assertRaises(ValueError):
            check_links({'README.md': '[x](../outside.md)'}, {}, {'README.md'})

    def test_route_parity(self):
        self.assertEqual(verify_routes({CONTROLLER: SOURCE}, API), 2)

    def test_missing_route(self):
        with self.assertRaisesRegex(ValueError, 'API route table'):
            verify_routes({CONTROLLER: SOURCE}, API.splitlines()[0])

    def test_duplicate_documented_route(self):
        with self.assertRaisesRegex(ValueError, 'API route table'):
            verify_routes({CONTROLLER: SOURCE}, API + '\n' + API)

    def test_unsupported_mapping(self):
        with self.assertRaisesRegex(ValueError, 'Unsupported method mapping'):
            controller_routes({CONTROLLER: SOURCE.replace('@PostMapping', '@PostMapping(path="/new")')})

    def test_license_policy(self):
        docs = {f'{s}/README.md': '[LICENSE](../LICENSE)' for s in SERVICES}
        verify_licenses(docs, 'PROPRIETARY SOFTWARE')
        docs['user-service/README.md'] += '\nLicensed under the MIT license'
        with self.assertRaisesRegex(ValueError, 'Stale license'):
            verify_licenses(docs, 'PROPRIETARY SOFTWARE')

    def test_missing_license_link(self):
        with self.assertRaisesRegex(ValueError, 'Missing canonical'):
            verify_licenses({}, 'PROPRIETARY SOFTWARE')

    def test_mermaid_inventory(self):
        _, _, blocks, n = parse_markdown('README.md', '# Title\n```mermaid\nflowchart LR\nA-->B\n```')
        self.assertEqual((blocks, n), (['flowchart LR\nA-->B\n'], 1))

    def test_empty_mermaid(self):
        with self.assertRaisesRegex(ValueError, 'Empty Mermaid'):
            parse_markdown('README.md', '# Title\n```mermaid\n```')

    @patch('check_documentation.subprocess.run')
    def test_renderer_isolation(self, run):
        with contextlib.redirect_stdout(io.StringIO()):
            render_diagrams([('README.md', 1, 'flowchart LR\nA-->B\n')])
        args, kwargs = run.call_args
        self.assertIn(MERMAID_IMAGE, args[0])
        self.assertIn('--network', args[0]); self.assertIn('none', args[0])
        self.assertNotIn('-v', args[0]); self.assertNotIn('--mount', args[0])
        self.assertTrue(kwargs['check']); self.assertEqual(kwargs['input'], b'flowchart LR\nA-->B\n')

    @patch('check_documentation.subprocess.run', side_effect=subprocess.CalledProcessError(1, 'docker'))
    def test_renderer_failure_propagates(self, _run):
        with self.assertRaises(subprocess.CalledProcessError):
            render_diagrams([('README.md', 1, 'bad diagram')])

    def test_current_version_claims(self):
        verify_versions(ROOT, (ROOT / 'README.md').read_text(encoding='utf-8'))

    def test_stale_java_version(self):
        text = (ROOT / 'README.md').read_text(encoding='utf-8')
        table = '| Backend | Java 0, Spring Boot 4.2.0, Spring Cloud 2026.0.0, Maven 3.10.2 |'
        import re
        with self.assertRaisesRegex(ValueError, 'README Java version'):
            verify_versions(ROOT, re.sub(r'^\| Backend \|.*$', table, text, flags=re.M))

    def test_working_paths_and_ignored_outputs(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            subprocess.run(['git', 'init', '-q'], cwd=root, check=True)
            (root / '.gitignore').write_text('*.log\n', encoding='utf-8')
            (root / 'README.md').write_text('# Title\n', encoding='utf-8')
            (root / 'test.log').write_text('ignored', encoding='utf-8')
            self.assertEqual(source_paths(root), ['.gitignore', 'README.md'])


if __name__ == '__main__':
    unittest.main()
