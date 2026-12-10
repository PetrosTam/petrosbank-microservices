"""Offline structural checks for the local Kubernetes foundation (not API schema validation)."""
import json
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / 'k8s' / 'foundation'
NAMESPACE = 'petrosbank'
APPS = {'api-gateway': 8080, 'user-service': 8081, 'account-service': 8082,
        'transaction-service': 8083, 'notification-service': 8084, 'eureka-server': 8761}
DATABASES = {'user-db': 'usersdb', 'account-db': 'accountdb',
             'transaction-db': 'transactiondb', 'notification-db': 'notificationdb'}
INFRA = dict.fromkeys(DATABASES, 5432) | {'kafka': 29092, 'redis': 6379}
SECRET_KEYS = {'DB_USER', 'DB_PASS', 'JWT_SECRET', 'REDIS_PASSWORD',
               'PETROSBANK_INTERNAL_SECRET', 'MAIL_USERNAME', 'MAIL_PASSWORD'}
FILES = ('namespace.json', 'config.json', 'infrastructure.json', 'applications.json')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, f'Duplicate JSON key: {key}')
        result[key] = value
    return result


def load(root=ROOT):
    require({p.name for p in root.glob('*.json')} == set(FILES), 'Unexpected manifest file set')
    result = []
    for filename in FILES:
        doc = json.loads((root / filename).read_text(encoding='utf-8'), object_pairs_hook=unique_object)
        require(doc['apiVersion'] == 'v1' and doc['kind'] == 'List', 'Expected Kubernetes List')
        result.extend(doc['items'])
    return result


def validate(items):
    objects = {(x['kind'], x['metadata']['name']): x for x in items}
    require(len(objects) == len(items), 'Duplicate resource identity')
    expected = ({('Namespace', NAMESPACE), ('ConfigMap', 'petrosbank-config')}
                | {('Deployment', n) for n in APPS} | {('StatefulSet', n) for n in INFRA}
                | {('Service', n) for n in APPS | INFRA}
                | {('Service', n + '-headless') for n in INFRA})
    require(set(objects) == expected, 'Unexpected resource identities (including any committed Secret)')
    for (kind, name), obj in objects.items():
        require(obj['apiVersion'] == ('apps/v1' if kind in ('Deployment', 'StatefulSet') else 'v1'),
                f'Unexpected API version: {name}')
        if kind != 'Namespace':
            require(obj['metadata']['namespace'] == NAMESPACE, f'Wrong namespace: {name}')
    config = objects['ConfigMap', 'petrosbank-config']['data']
    require(all(isinstance(v, str) for v in config.values()), 'ConfigMap values must be strings')
    require(not SECRET_KEYS.intersection(config), 'Credential in ConfigMap')
    require(config['JWT_ACCESS_TOKEN_EXPIRATION_MS'] == '900000', 'JWT policy changed')
    require(config['MANAGEMENT_SERVER_PORT'] == '9091'
            and config['MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE'] == 'health,prometheus', 'Management policy changed')
    require(config['SPRING_MAIL_HOST'] == '127.0.0.1' and config['SPRING_MAIL_PORT'] == '1', 'SMTP must be disabled locally')
    require(config['EUREKA_CLIENT_SERVICE_URL_DEFAULTZONE'] == 'http://eureka-server:8761/eureka/'
            and config['SPRING_KAFKA_BOOTSTRAP_SERVERS'] == 'kafka:29092'
            and config['SPRING_DATA_REDIS_HOST'] == 'redis' and config['TRANSACTION_PROJECTION_ENABLED'] == 'true',
            'Wrong application dependency or projection configuration')
    for name, port in (APPS | INFRA).items():
        is_app = name in APPS
        kind = 'Deployment' if is_app else 'StatefulSet'
        spec = objects[kind, name]['spec']
        template = spec['template']
        pod = template['spec']
        labels = template['metadata']['labels']
        require(spec['replicas'] == 1 and spec['selector']['matchLabels'] == labels, f'Wrong replica/selector: {name}')
        require(pod['automountServiceAccountToken'] is False and pod['enableServiceLinks'] is False,
                f'Unnecessary API token or service environment injection: {name}')
        require(not any(pod.get(k) for k in ('hostNetwork', 'hostPID', 'hostIPC', 'volumes', 'initContainers')),
                f'Unexpected host/volume/init configuration: {name}')
        require(pod['securityContext']['seccompProfile']['type'] == 'RuntimeDefault', f'Seccomp missing: {name}')
        require(len(pod['containers']) == 1, f'Unexpected containers: {name}')
        c = pod['containers'][0]
        require(c['name'] == name and not any('hostPort' in p for p in c['ports']), f'Wrong name or host port: {name}')
        ports = {p['name']: p['containerPort'] for p in c['ports']}
        require(ports['service'] == port, f'Wrong application port: {name}')
        for service_name in [name] + ([] if is_app else [name + '-headless']):
            svc = objects['Service', service_name]['spec']
            require(svc['type'] == 'ClusterIP' and not svc.get('externalIPs') and not svc.get('externalName'),
                    f'External service exposure: {service_name}')
            require(svc['selector'] == labels and svc['ports'] == [{'name':'service','port':port,'targetPort':'service'}],
                    f'Wrong service selector or port: {service_name}')
            headless = service_name.endswith('-headless')
            require((svc.get('clusterIP') == 'None') == headless, f'Wrong headless service: {service_name}')
            require(bool(svc.get('publishNotReadyAddresses')) == headless, f'Wrong endpoint readiness policy: {service_name}')
        require(set(c['resources']) == {'requests', 'limits'} and all(set(v) == {'cpu', 'memory'} for v in c['resources'].values()),
                f'Incomplete resource budget: {name}')
        require(c['securityContext']['allowPrivilegeEscalation'] is False and not c['securityContext'].get('privileged'),
                f'Privileged container: {name}')
        require(all(p in c for p in ('startupProbe', 'readinessProbe', 'livenessProbe')), f'Missing probes: {name}')
        require(c['livenessProbe']['tcpSocket']['port'] == 'service', f'Liveness must not depend on downstream systems: {name}')
        variables = {v['name']: v for v in c['env']}
        require(len(variables) == len(c['env']), f'Duplicate environment variable: {name}')
        require('envFrom' not in c, f'Overbroad secret/config import: {name}')
        secret_refs = {}
        for var, v in variables.items():
            if 'value' in v:
                require(isinstance(v['value'], str), f'Non-string env value: {name}/{var}')
                require(not any(t in var for t in ('PASSWORD', 'SECRET')) and var not in ('DB_PASS','REDISCLI_AUTH','MAIL_USERNAME'),
                        f'Literal credential: {name}/{var}')
            else:
                ref = v['valueFrom']
                if 'secretKeyRef' in ref:
                    secret = ref['secretKeyRef']
                    require(secret['name'] == 'petrosbank-runtime' and secret['key'] in SECRET_KEYS and not secret.get('optional'),
                            f'Wrong secret reference: {name}/{var}')
                    secret_refs[var] = secret['key']
                elif 'configMapKeyRef' in ref:
                    cfg = ref['configMapKeyRef']
                    require(cfg['name'] == 'petrosbank-config' and cfg['key'] in config and not cfg.get('optional'),
                            f'Wrong ConfigMap reference: {name}/{var}')
                else:
                    require((var, ref) in [('EUREKA_INSTANCE_INSTANCEID', {'fieldRef':{'fieldPath':'metadata.name'}}),
                                           ('EUREKA_INSTANCE_IPADDRESS', {'fieldRef':{'fieldPath':'status.podIP'}})],
                            f'Unexpected field reference: {name}/{var}')
        if is_app:
            require(c['image'] == f'petrosbank-local/{name}:74a' and c['imagePullPolicy'] == 'Never', f'Wrong local image: {name}')
            require(spec['strategy'] == {'type':'Recreate'}, f'Expected single-instance recreate: {name}')
            require(c['securityContext']['runAsNonRoot'] is True and c['securityContext']['runAsUser'] == 10001
                    and c['securityContext']['capabilities']['drop'] == ['ALL'], f'Java container security: {name}')
            require(ports == {'service':port,'management':9091}, f'Wrong management listener: {name}')
            for p in ('startupProbe','readinessProbe'):
                require(c[p]['httpGet'] == {'path':'/actuator/health','port':'management'}, f'Wrong health path: {name}')
            if name != 'eureka-server':
                require(config['EUREKA_INSTANCE_PREFERIPADDRESS'] == 'true'
                        and variables['EUREKA_INSTANCE_INSTANCEID']['valueFrom']['fieldRef']['fieldPath'] == 'metadata.name'
                        and variables['EUREKA_INSTANCE_IPADDRESS']['valueFrom']['fieldRef']['fieldPath'] == 'status.podIP',
                        f'Wrong Eureka pod identity: {name}')
            expected_secrets = {}
            if name in ('user-service','account-service','transaction-service','notification-service'):
                db = name.replace('-service','-db')
                require(variables['SPRING_DATASOURCE_URL']['value'] == f'jdbc:postgresql://{db}:5432/{DATABASES[db]}',
                        f'Wrong database ownership: {name}')
                expected_secrets.update(SPRING_DATASOURCE_USERNAME='DB_USER', SPRING_DATASOURCE_PASSWORD='DB_PASS')
            if name in ('user-service','account-service','transaction-service'):
                expected_secrets.update(JWT_SECRET='JWT_SECRET', SPRING_DATA_REDIS_PASSWORD='REDIS_PASSWORD')
            if name in ('account-service','transaction-service'):
                expected_secrets['PETROSBANK_INTERNAL_SECRET'] = 'PETROSBANK_INTERNAL_SECRET'
            if name == 'notification-service':
                expected_secrets.update(MAIL_USERNAME='MAIL_USERNAME', MAIL_PASSWORD='MAIL_PASSWORD')
            require(secret_refs == expected_secrets, f'Unexpected secret scope: {name}')
        else:
            require(spec['serviceName'] == name + '-headless', f'Wrong StatefulSet service: {name}')
            expected_image = 'postgres:18.7' if name in DATABASES else ('apache/kafka:4.4.0' if name == 'kafka' else 'redis:8.12.2-alpine')
            require(c['image'] == expected_image and c['imagePullPolicy'] == 'IfNotPresent', f'Wrong infrastructure image: {name}')
            claims = spec['volumeClaimTemplates']
            require(len(claims) == 1 and claims[0]['metadata']['name'] == 'data', f'Missing storage claim: {name}')
            claim = claims[0]['spec']
            require(claim['storageClassName'] == 'standard' and claim['accessModes'] == ['ReadWriteOnce']
                    and claim['resources']['requests']['storage'] == ('2Gi' if name == 'kafka' else '1Gi'), f'Wrong storage: {name}')
            path = '/var/lib/postgresql' if name in DATABASES else ('/var/lib/kafka/data' if name == 'kafka' else '/data')
            require(c['volumeMounts'] == [{'name':'data','mountPath':path}], f'Wrong volume mount: {name}')
            if name in DATABASES:
                require(secret_refs == {'POSTGRES_USER':'DB_USER','POSTGRES_PASSWORD':'DB_PASS'}
                        and variables['POSTGRES_DB']['value'] == DATABASES[name], f'Wrong database credentials/name: {name}')
            elif name == 'redis':
                require(secret_refs == {'REDIS_PASSWORD':'REDIS_PASSWORD','REDISCLI_AUTH':'REDIS_PASSWORD'}
                        and '--appendonly yes' in c['command'][-1] and '--requirepass "$REDIS_PASSWORD"' in c['command'][-1], 'Wrong Redis policy')
            else:
                require(not secret_refs and variables['KAFKA_ADVERTISED_LISTENERS']['value'] == 'INTERNAL://kafka-0.kafka-headless:29092'
                        and variables['KAFKA_CONTROLLER_QUORUM_VOTERS']['value'] == '1@kafka-0.kafka-headless:29093'
                        and variables['KAFKA_LOG_DIRS']['value'] == path, 'Wrong Kafka listener/storage configuration')
    return Counter(x['kind'] for x in items)


if __name__ == '__main__':
    try:
        counts = validate(load())
        print('Kubernetes foundation:', ', '.join(f'{v} {k}' for k, v in sorted(counts.items())))
        print('KUBERNETES STRUCTURAL GATE PASSED (API server validation is separate)')
    except (ValueError, KeyError, TypeError, OSError) as exc:
        raise SystemExit(f'Kubernetes structural gate failed: {exc}') from exc
