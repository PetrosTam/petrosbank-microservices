"""Check a standalone Helm package against the independently maintained native foundation."""
import argparse
import copy
import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile

from check_kubernetes import ROOT, load, unique_object, validate
from check_observability import extend, source_parity

CHART = ROOT.parents[1] / 'helm' / 'petrosbank'
APP_NAMES = {'api-gateway', 'user-service', 'account-service', 'transaction-service',
             'notification-service', 'eureka-server'}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read_json(path):
    return json.loads(path.read_text(encoding='utf-8'), object_pairs_hook=unique_object)


def indexed(items):
    result = {(x['kind'], x['metadata']['name']): x for x in items}
    require(len(items) == len(result), 'Duplicate resource identity')
    return result


def base_items():
    items = load()
    validate(items)
    return [x for x in items if x['kind'] != 'Namespace']


def check_bundle():
    native = base_items()
    require(indexed(read_json(CHART / 'files/foundation.json')['items']) == indexed(native),
            'Packaged foundation differs from native resources')
    return native


def merge(base, override):
    result = copy.deepcopy(base)
    for key, value in override.items():
        if isinstance(value, dict) and isinstance(result.get(key), dict):
            result[key] = merge(result[key], value)
        else:
            result[key] = copy.deepcopy(value)
    return result


def expected(items, values, namespace):
    """Independent reference transform of the native resources, not the Helm output."""
    items = copy.deepcopy(items)
    config = next(x['data'] for x in items if x['kind'] == 'ConfigMap')
    config['SPRING_DATA_REDIS_CONNECT_TIMEOUT'] = values['config']['redisConnectTimeout']
    config['SPRING_DATA_REDIS_TIMEOUT'] = values['config']['redisTimeout']
    for key in ('CONNECTIONTIMEOUT', 'TIMEOUT', 'WRITETIMEOUT'):
        config['SPRING_MAIL_PROPERTIES_MAIL_SMTP_' + key] = str(values['config']['smtpTimeoutMs'])
    digest = hashlib.sha256(json.dumps(config, sort_keys=True, separators=(',', ':')).encode()).hexdigest()
    result = []
    for item in items:
        name, kind = item['metadata']['name'], item['kind']
        if name in APP_NAMES and values['phase'] != 'full':
            if values['phase'] != 'eureka' or name != 'eureka-server':
                continue
        item['metadata']['namespace'] = namespace
        if kind in ('Deployment', 'StatefulSet'):
            pod = item['spec']['template']
            c = pod['spec']['containers'][0]
            if kind == 'Deployment':
                image = values['applicationImages']
                c['image'] = f"{image['repositoryPrefix']}/{name}:{image['tag']}"
                c['imagePullPolicy'] = image['pullPolicy']
                c['resources'] = values['applications'][name]['resources']
                pod['metadata']['annotations'] = {'checksum/config': digest}
            else:
                infra = values['infrastructure'][name]
                c['image'] = infra['image']
                c['imagePullPolicy'] = infra['pullPolicy']
                c['resources'] = infra['resources']
                claim = item['spec']['volumeClaimTemplates'][0]['spec']
                claim['storageClassName'] = values['storageClass']
                claim['resources']['requests']['storage'] = infra['storage']
            for env in c['env']:
                ref = env.get('valueFrom', {}).get('secretKeyRef')
                if ref is not None:
                    ref['name'] = values['existingSecret']
        result.append(item)
    return extend(result, values, namespace)


def parse_render(text):
    """Templates emit JSON documents; tolerate Helm's document and source comments."""
    docs = []
    for chunk in re.split(r'^---\s*$', text, flags=re.MULTILINE):
        body = '\n'.join(line for line in chunk.splitlines() if not line.lstrip().startswith('#')).strip()
        if body:
            obj = json.loads(body, object_pairs_hook=unique_object)
            require(isinstance(obj, dict) and 'kind' in obj and 'metadata' in obj, 'Invalid rendered resource')
            docs.append(obj)
    require(docs, 'Empty rendered chart')
    indexed(docs)
    return docs


def compare(actual, target):
    a, b = indexed(actual), indexed(target)
    require(a.keys() == b.keys(), 'Rendered resource identity mismatch')
    for key in sorted(b):
        require(a[key] == b[key], f'Rendered object differs from native-derived expectation: {key}')


def run(helm, *args, reject=False):
    p = subprocess.run([helm, *map(str, args)], capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=120)
    if reject:
        require(p.returncode != 0 and 'schema' in (p.stderr + p.stdout).lower(), 'Invalid values not rejected by schema')
    elif p.returncode:
        raise ValueError(f'Helm {args[0]} failed: {p.stderr.strip()}')
    return p.stdout


def check(helm):
    native = check_bundle()
    source_parity()
    defaults = read_json(CHART / 'values.yaml')
    target = expected(native, defaults, 'petrosbank')
    # Defaults must be equivalent to native 74A apart from config rollout checksums.
    normalized = copy.deepcopy(target)
    for item in normalized:
        if item['kind'] == 'Deployment':
            del item['spec']['template']['metadata']['annotations']
    compare(normalized, native)
    print('HELM NATIVE DEFAULT PARITY PASSED: 31 namespaced resources')
    run(helm, 'lint', CHART, '--strict', '--kube-version', '1.37.0')
    cases = [('', 'petrosbank'), ('values-local.yaml', 'petrosbank'), ('values-ci.yaml', 'petrosbank-ci'),
             ('values-bootstrap.yaml', 'petrosbank'), ('values-eureka.yaml', 'petrosbank'),
             ('values-upgrade-smoke.yaml', 'petrosbank'), ('values-observability.yaml', 'petrosbank-observe')]
    for file, ns in cases:
        override = read_json(CHART / file) if file else {}
        args = ['-f', CHART / file] if file else []
        actual = parse_render(run(helm, 'template', 'petrosbank', CHART, '--namespace', ns, '--kube-version', '1.37.0', *args))
        compare(actual, expected(native, merge(defaults, override), ns))
        print(f'HELM RENDER PASSED: {file or "defaults"} ({len(actual)} objects)')
    # Exercise multiple independent override mechanisms in one render.
    overrides = {'existingSecret':'alternate-runtime','storageClass':'alternate-storage',
                 'applicationImages':{'repositoryPrefix':'registry.example.invalid/team','tag':'candidate','pullPolicy':'IfNotPresent'},
                 'config':{'redisTimeout':'3s','smtpTimeoutMs':3000},
                 'infrastructure':{'redis':{'storage':'2Gi','image':'redis:8.12.2-alpine'}}}
    with tempfile.TemporaryDirectory(prefix='pb-helm-check-') as tmp:
        tmp = Path(tmp)
        path = tmp / 'override.json'
        path.write_text(json.dumps(overrides), encoding='utf-8')
        actual = parse_render(run(helm, 'template', 'petrosbank', CHART, '--namespace', 'petrosbank-other', '--kube-version', '1.37.0', '-f', path))
        compare(actual, expected(native, merge(defaults, overrides), 'petrosbank-other'))
        print('HELM PARAMETER OVERRIDES PASSED')
        for value in ('phase=invalid','applicationImages.tag=latest','config.smtpTimeoutMs=0','unknownSecret=bad','applications.api-gateway.resources.requests.memory=bad','observability.enabled=bad','observability.agentImage=bad:latest'):
            run(helm, 'template', 'petrosbank', CHART, '--kube-version', '1.37.0', '--set', value, reject=True)
            print('HELM SCHEMA REJECTION PASSED:', value)
        run(helm, 'package', CHART, '--destination', tmp)
        archive = tmp / 'petrosbank-0.2.0.tgz'
        require(archive.is_file(), 'Packaged chart missing')
        compare(parse_render(run(helm, 'template', 'petrosbank', archive, '--namespace', 'petrosbank', '--kube-version', '1.37.0')), target)
        print('HELM PACKAGED CHART PARITY PASSED')
        profile = CHART / 'values-observability.yaml'
        compare(parse_render(run(helm, 'template', 'petrosbank', archive, '--namespace', 'petrosbank-observe', '--kube-version', '1.37.0', '-f', profile)), expected(native, merge(defaults, read_json(profile)), 'petrosbank-observe'))
        print('HELM PACKAGED OBSERVABILITY PARITY PASSED')
    print('HELM CHART GATE PASSED')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--helm', default='helm')
    parser.add_argument('--structural-only', action='store_true')
    args = parser.parse_args()
    try:
        if args.structural_only:
            check_bundle()
            source_parity()
            print('HELM BUNDLE STRUCTURAL GATE PASSED (actual rendering not run)')
        else:
            check(args.helm)
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError) as exc:
        raise SystemExit(f'Helm gate failed: {exc}') from exc
