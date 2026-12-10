"""Deterministic checks for PetrosBank's documented Markdown subset.

Checks inline links/images and ATX headings, not a general CommonMark parser.
External URL reachability and semantic accuracy require separate review.
"""
import argparse
from collections import Counter
from pathlib import Path
import posixpath
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from urllib.parse import unquote, urlsplit

ROOT = Path(__file__).resolve().parents[1]
SERVICES = ('user-service', 'account-service', 'transaction-service',
            'notification-service', 'api-gateway', 'eureka-server')
MERMAID_IMAGE = ('ghcr.io/mermaid-js/mermaid-cli/mermaid-cli:11.17.0'
                 '@sha256:a6fb0574dded4086888b5e38476899c9aff8963196f689f11a0f8fceee588ce1')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def source_paths(root):
    """Include tracked and non-ignored new paths; no writes to the Git index."""
    result = subprocess.check_output(['git', 'ls-files', '-z', '--cached', '--others',
                                      '--exclude-standard'], cwd=root)
    paths = sorted(set(p.decode('utf-8') for p in result.split(b'\0') if p))
    require(all((root / p).is_file() and not (root / p).is_symlink() for p in paths),
            'Missing or symlinked source path; inspect the working tree')
    return paths


def parse_markdown(name, text):
    headings, prose, diagrams = set(), [], []
    marker, language, code, previous, fences = None, '', [], 0, 0
    for number, line in enumerate(text.splitlines(), 1):
        fence = re.match(r'^\s*(`{3,}|~{3,})(.*)$', line)
        if marker:
            if fence and fence[1][0] == marker[0] and len(fence[1]) >= len(marker) and not fence[2].strip():
                if language == 'mermaid':
                    require(bool('\n'.join(code).strip()), f'Empty Mermaid block: {name}:{number}')
                    diagrams.append('\n'.join(code) + '\n')
                marker = None
            else:
                code.append(line)
            continue
        if fence:
            marker, language, code = fence[1], fence[2].strip(), []
            fences += 1
            continue
        prose.append(line)
        heading = re.match(r'^(#{1,6})\s+(.+?)\s*$', line)
        if heading:
            level = len(heading[1]); title = heading[2].casefold()
            anchor = re.sub(r'[^\w\- ]', '', title).replace(' ', '-')
            require(level <= previous + 1, f'Skipped heading level: {name}:{number}')
            require(anchor and anchor not in headings, f'Duplicate/empty heading anchor: {name}:{number}')
            headings.add(anchor)
            previous = level
    require(marker is None, f'Unclosed fenced code block: {name}')
    return headings, '\n'.join(prose), diagrams, fences


def check_links(prose, headings, paths):
    count = 0
    for name, doc in prose.items():
        # Inline destinations only; examples inside fenced blocks are excluded.
        for uri in re.findall(r'\]\(([^\s()]+)\)', doc):
            parsed = urlsplit(uri)
            if parsed.scheme or parsed.netloc:
                continue
            target = unquote(parsed.path)
            require(not target.startswith('/') and '\\' not in target,
                    f'Nonportable relative path: {name}: {uri}')
            path = posixpath.normpath(posixpath.join(posixpath.dirname(name), target)) if target else name
            require(path in paths, f'Missing relative target: {name}: {uri}')
            if parsed.fragment and path in headings:
                require(unquote(parsed.fragment) in headings[path], f'Missing Markdown anchor: {name}: {uri}')
            count += 1
    return count


def controller_routes(sources):
    routes = []
    for path, source in sources.items():
        if not re.search(r'-service/src/main/java/.+/controller/[^/]+Controller\.java$', path):
            continue
        # Supported convention: literal @RequestMapping prefix and literal or empty method mapping.
        # Fail closed on a new mapping syntax rather than silently dropping an endpoint.
        source = re.sub(r'/\*.*?\*/|(?m://[^\n]*)', '', source, flags=re.S)
        prefix = re.search(r'@RequestMapping\("([^"]+)"\)', source)
        require(len(re.findall(r'@RequestMapping\b', source)) == int(prefix is not None),
                f'Unsupported RequestMapping declaration: {path}')
        # Match exact forms separately; inspect any following parenthesis.
        for match in re.finditer(r'@(Get|Post|Put|Delete|Patch)Mapping\b', source):
            tail = source[match.end():].lstrip()
            suffix = ''
            if tail.startswith('('):
                literal = re.match(r'\(\s*(?:"([^"]+)")?\s*\)', tail)
                require(literal is not None, f'Unsupported method mapping: {path}')
                suffix = literal[1] or ''
            routes.append((match[1].upper(), (prefix[1] if prefix else '') + suffix))
    require(bool(routes), 'No controller routes found')
    require(len(routes) == len(set(routes)), 'Duplicate controller method/path')
    return routes


def verify_routes(sources, api):
    routes = controller_routes(sources)
    documented = re.findall(r'^\| (GET|POST|PUT|DELETE|PATCH) \| `([^`]+)` \|', api, re.M)
    require(Counter(routes) == Counter(documented), 'API route table differs from controllers')
    return len(routes)


def verify_licenses(docs, license_text):
    require('PROPRIETARY SOFTWARE' in license_text, 'Review changed canonical license policy')
    for service in SERVICES:
        name = f'{service}/README.md'
        require(name in docs and '[LICENSE](../LICENSE)' in docs[name], f'Missing canonical license: {name}')
        require(not re.search(r'licensed under the MIT license|your-username', docs[name], re.I),
                f'Stale license/placeholder: {name}')


def verify_versions(root, readme):
    """Check selected current-stack claims, not historical version references."""
    pom = ET.parse(root / 'pom.xml').getroot()
    ns = {'m': 'http://maven.apache.org/POM/4.0.0'}
    table = re.search(r'^\| Backend \| (.+) \|$', readme, re.M)
    require(table is not None, 'Missing README Backend technology row')
    for label, path in [('Java', 'm:properties/m:java.version'),
                        ('Spring Boot', 'm:parent/m:version'),
                        ('Spring Cloud', 'm:properties/m:spring-cloud.version')]:
        value = pom.findtext(path, namespaces=ns)
        require(value and re.search(r'(?<![\w.])' + re.escape(label + ' ' + value) + r'(?![\w.])', table[1]),
                f'README {label} version differs from root POM')
    wrapper = (root / 'user-service/.mvn/wrapper/maven-wrapper.properties').read_text(encoding='utf-8')
    maven = re.search(r'/apache-maven-([0-9.]+)-bin\.zip', wrapper)
    require(maven and f'Maven {maven[1]}' in table[1], 'README Maven version differs from wrapper')
    chart = (root / 'helm/petrosbank/Chart.yaml').read_text(encoding='utf-8')
    version = re.search(r'^version:\s*([0-9.]+)\s*$', chart, re.M)
    deployment = re.search(r'^\| Deployment \| (.+) \|$', readme, re.M)
    require(version and deployment and f'chart {version[1]})' in deployment[1],
            'README chart version differs from Chart.yaml')


def render_diagrams(diagrams):
    # No repository mount, credentials, or network in the renderer; only diagram source on stdin.
    for name, index, source in diagrams:
        subprocess.run(['docker', 'run', '--rm', '-i', '--network', 'none',
                        MERMAID_IMAGE, '--input', '-', '--output', '/tmp/diagram.svg'],
                       input=source.encode('utf-8'), check=True, timeout=180)
        print(f'Mermaid render passed: {name} #{index}')


def check(root=ROOT, render=False):
    paths = set(source_paths(root))
    docs = {p: (root / p).read_text(encoding='utf-8') for p in sorted(paths) if p.endswith('.md')}
    required = {'README.md', 'docs/README.md', 'docs/API_REFERENCE.md', 'docs/ARCHITECTURE.md',
                'docs/TESTING.md', 'SECURITY.md', 'CHANGELOG.md', 'helm/petrosbank/README.md',
                'docs/RESILIENCE.md', 'docs/LOCAL_KUBERNETES_TUTORIAL.md', 'docs/adr/README.md'}
    require(required <= docs.keys(), 'Required documentation missing')
    verify_licenses(docs, (root / 'LICENSE').read_text(encoding='utf-8'))
    verify_versions(root, docs['README.md'])
    headings, prose, diagrams, fences = {}, {}, [], 0
    for name, doc in docs.items():
        headings[name], prose[name], blocks, n = parse_markdown(name, doc)
        diagrams.extend((name, i, source) for i, source in enumerate(blocks, 1))
        fences += n
    links = check_links(prose, headings, paths)
    sources = {p: (root / p).read_text(encoding='utf-8') for p in paths
               if re.search(r'-service/src/main/java/.+/controller/[^/]+Controller\.java$', p)}
    routes = verify_routes(sources, prose['docs/API_REFERENCE.md'])
    require(sum(name == 'README.md' for name, _, _ in diagrams) >= 1 and
            sum(name == 'docs/ARCHITECTURE.md' for name, _, _ in diagrams) >= 3,
            'Expected the system diagram and three architecture lifecycle diagrams')
    if render:
        render_diagrams(diagrams)
    print(f'Documentation: {len(docs)} Markdown files; {fences} closed fences; {links} local links/images; '
          f'{routes} controller mappings; {len(SERVICES)} service licenses; 5 version claims; {len(diagrams)} Mermaid blocks')
    print('DOCUMENTATION GATE PASSED (' + ('actual Mermaid rendering' if render else 'offline structure only') + ')')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--render-mermaid', action='store_true', help='Render each diagram with the pinned Docker image')
    args = parser.parse_args()
    try:
        check(render=args.render_mermaid)
    except (ValueError, OSError, subprocess.SubprocessError) as exc:
        print(f'DOCUMENTATION GATE FAILED: {exc}', file=sys.stderr)
        sys.exit(1)
