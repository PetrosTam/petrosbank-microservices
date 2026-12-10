"""Verify exact ordered runtime assertion labels, and fingerprint the source tree."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import sys

from check_documentation import ROOT, source_paths, require

MANIFEST = ROOT / 'scripts/runtime-assertions.json'
COUNTS = {'compose': 170, 'K8S': 51, 'HELM': 70, 'RESILIENCE': 90}


def labels(path):
    text = Path(path).read_text(encoding='utf-8-sig')
    return re.findall(r'^\s*\[PASS\] (.+)$', text, re.M)


def verify(expected, compose, kubernetes=None):
    require(set(expected) == {'compose', 'kubernetes'}, 'Invalid assertion manifest sections')
    require(len(expected['compose']) == COUNTS['compose'], 'Invalid Compose manifest count')
    kube = expected['kubernetes']
    require([sum(x.startswith(k + ': ') for x in kube) for k in ('K8S','HELM','RESILIENCE')] == [51,70,90],
            'Invalid Kubernetes manifest counts')
    all_expected = expected['compose'] + kube
    require(len(all_expected) == 381 and len(set(all_expected)) == 381, 'Invalid manifest uniqueness/count')
    require(compose == expected['compose'], 'Compose assertion labels/order differ from reference')
    if kubernetes is not None:
        require(kubernetes == kube, 'Kubernetes assertion labels/order differ from reference')
    return len(compose) + (len(kubernetes) if kubernetes is not None else 0)


def fingerprint(root=ROOT):
    digest = hashlib.sha256()
    for p in source_paths(root):
        # Hash exact working-tree bytes, including new non-ignored files; exclude build outputs.
        digest.update(p.encode('utf-8') + b'\0')
        digest.update(hashlib.sha256((root / p).read_bytes()).digest())
    return digest.hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--fingerprint', action='store_true')
    parser.add_argument('--compose', type=Path)
    parser.add_argument('--kubernetes', type=Path)
    args = parser.parse_args()
    if args.fingerprint:
        require(not args.compose and not args.kubernetes, 'Select one operation')
        print(fingerprint())
    else:
        require(args.compose is not None, 'Compose transcript required')
        expected = json.loads(MANIFEST.read_text(encoding='utf-8'))
        count = verify(expected, labels(args.compose), labels(args.kubernetes) if args.kubernetes else None)
        print(f'Runtime assertion inventory: {count}/{381 if args.kubernetes else 170} exact ordered labels')


if __name__ == '__main__':
    try:
        main()
    except (ValueError, OSError) as exc:
        print(f'RUNTIME VERIFICATION FAILED: {exc}', file=sys.stderr)
        sys.exit(1)
