"""Independent checks of the optional Kubernetes observability profile."""
import copy
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
BUNDLE = ROOT / 'helm/petrosbank/files/observability'
APPS = {'api-gateway', 'user-service', 'account-service', 'transaction-service',
        'notification-service', 'eureka-server'}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def read(name):
    return json.loads((BUNDLE / name).read_text(encoding='utf-8'))


def source_parity():
    files = ['prometheus/alerts.yml', 'grafana/provisioning/datasources/prometheus.yml',
             'grafana/provisioning/dashboards/petrosbank.yml',
             'grafana/dashboards/petrosbank-services.json', 'grafana/dashboards/petrosbank-delivery.json']
    for name in files:
        require((BUNDLE / name).read_text(encoding='utf-8') ==
                (ROOT / 'monitoring' / name).read_text(encoding='utf-8'), f'Monitoring source drift: {name}')
    scrape = (ROOT / 'monitoring/prometheus/prometheus.yml').read_text(encoding='utf-8')
    for app in APPS:
        scrape = scrape.replace(f'"{app}:9091"', f'"{app}-metrics:9091"')
    require(scrape == (BUNDLE / 'prometheus/prometheus.yml').read_text(encoding='utf-8'), 'Scrape configuration drift')
    # The Compose anchor uses scalar strings; parse only that explicitly bounded mapping.
    source = (ROOT / 'docker-compose.tracing.yml').read_text(encoding='utf-8')
    block = source.split('x-tracing-environment: &tracing-environment\n', 1)[1].split('\nx-tracing-mount:', 1)[0]
    env = {}
    for line in block.splitlines():
        match = re.fullmatch(r'  ([A-Z0-9_]+): (.*)', line)
        require(match is not None, 'Unexpected tracing anchor syntax')
        key, val = match.groups()
        if key != 'JAVA_TOOL_OPTIONS':
            env[key] = val.strip('"')
    require(env == read('agent-env.json'), 'Tracing exporter settings drift')


def extend(items, values, namespace):
    """Independent transformation of the default render; no Helm output as input."""
    result = copy.deepcopy(items)
    opts = values['observability']
    if not opts['enabled'] or values['phase'] != 'full':
        return result
    source_parity()
    envs = read('agent-env.json')
    for item in result:
        if item['kind'] != 'Deployment':
            continue
        name = item['metadata']['name']
        pod = item['spec']['template']['spec']
        ctr = pod['containers'][0]
        init = read('agent-init.json')
        init['image'] = opts['agentImage']
        pod['initContainers'] = [init]
        pod['securityContext']['fsGroup'] = 10001
        pod['volumes'] = [{'name':'tracing-agent','emptyDir':{'sizeLimit':'64Mi'}}]
        ctr['volumeMounts'] = [{'name':'tracing-agent','mountPath':'/opt/petrosbank','readOnly':True}]
        java = next(e for e in ctr['env'] if e['name'] == 'JAVA_TOOL_OPTIONS')
        java['value'] += ' -javaagent:/opt/petrosbank/opentelemetry-javaagent.jar'
        ctr['env'].append({'name':'OTEL_SERVICE_NAME','value':name})
        ctr['env'].extend({'name':k,'value':v} for k,v in sorted(envs.items()))
    for item in read('resources.json')['items']:
        item['metadata']['namespace'] = namespace
        if item['kind'] == 'ConfigMap':
            item['data'] = {key:(BUNDLE / value.removeprefix('__FILE__:')).read_text(encoding='utf-8')
                            for key,value in item['data'].items()}
        if item['kind'] == 'StatefulSet':
            item['spec']['volumeClaimTemplates'][0]['spec']['storageClassName'] = values['storageClass']
            for e in item['spec']['template']['spec']['containers'][0].get('env', []):
                if e['name'] == 'GF_SECURITY_ADMIN_PASSWORD':
                    e['valueFrom']['secretKeyRef']['name'] = opts['grafanaSecret']
        result.append(item)
    validate(result, namespace, opts)
    return result


def validate(items, namespace, opts):
    objects = {(x['kind'],x['metadata']['name']):x for x in items}
    require(len(items) == len(objects) == 45, 'Expected exactly 45 unique resources')
    require(all(x['metadata']['namespace'] == namespace for x in items), 'Namespace mismatch')
    require({k for k,_ in objects} == {'ConfigMap','Service','Deployment','StatefulSet'}, 'Unexpected kind')
    require(sum(k=='Service' for k,_ in objects) == 27, 'Service count mismatch')
    require(sum(k=='Deployment' for k,_ in objects) == 7, 'Deployment count mismatch')
    require(sum(k=='StatefulSet' for k,_ in objects) == 8, 'StatefulSet count mismatch')
    for (kind,name),item in objects.items():
        if kind == 'Service':
            spec = item['spec']
            require(spec.get('type') == 'ClusterIP' and not any(k in spec for k in ('externalIPs','externalName','loadBalancerIP')), 'External service exposure')
            require(not any('nodePort' in p for p in spec['ports']), 'NodePort exposure')
            if any(p['port']==9091 for p in spec['ports']):
                require(name in {a+'-metrics' for a in APPS} and spec['selector']['app.kubernetes.io/name'] == name.removesuffix('-metrics'), 'Incorrect management service')
        if kind in ('Deployment','StatefulSet'):
            pod = item['spec']['template']['spec']
            require(pod['automountServiceAccountToken'] is False and not pod.get('hostNetwork'), 'Unexpected pod access')
            require(not any('hostPath' in v for v in pod.get('volumes',[])), 'Host path forbidden')
            require(item['spec']['replicas']==1, 'Unexpected replica count')
            if name in APPS:
                c = pod['containers'][0]
                env = {e['name']:e.get('value') for e in c['env']}
                require(env['OTEL_SERVICE_NAME']==name and env['OTEL_TRACES_EXPORTER']=='otlp' and env['OTEL_METRICS_EXPORTER']==env['OTEL_LOGS_EXPORTER']=='none', 'Invalid exporter')
                require(env['JAVA_TOOL_OPTIONS'].count('-javaagent:')==1 and '-Xmx256m' in env['JAVA_TOOL_OPTIONS'], 'Agent or heap configuration invalid')
                require(c['volumeMounts']==[{'name':'tracing-agent','mountPath':'/opt/petrosbank','readOnly':True}], 'Agent mount not read-only')
                require(pod['initContainers'][0]['image']==opts['agentImage'] and pod['initContainers'][0]['imagePullPolicy']=='Never', 'Unexpected agent image')
                require(pod['initContainers'][0]['securityContext']['runAsNonRoot'] is True, 'Root init container')
    for name in ('prometheus','grafana'):
        require(objects['StatefulSet',name]['spec']['volumeClaimTemplates'][0]['metadata']['name']=='data','Missing monitoring persistence')
    require('StatefulSet' not in [kind for kind,name in objects if name=='jaeger'], 'Jaeger unexpectedly durable')
    env = objects['StatefulSet','grafana']['spec']['template']['spec']['containers'][0]['env']
    require(next(e for e in env if e['name']=='GF_SECURITY_ADMIN_PASSWORD') == {'name':'GF_SECURITY_ADMIN_PASSWORD','valueFrom':{'secretKeyRef':{'name':opts['grafanaSecret'],'key':'GRAFANA_ADMIN_PASSWORD'}}}, 'Grafana credential not external')
