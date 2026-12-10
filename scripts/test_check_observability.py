import copy
import unittest
from check_helm import CHART, base_items, expected, indexed, merge, read_json
from check_observability import APPS, source_parity, validate


class ObservabilityProfileTests(unittest.TestCase):
    def setUp(self):
        self.native = base_items()
        self.defaults = read_json(CHART/'values.yaml')
        self.values = merge(self.defaults, read_json(CHART/'values-observability.yaml'))
        self.items = expected(self.native, self.values, 'observe')

    def test_source_parity(self):
        source_parity()

    def test_default_unchanged(self):
        self.assertEqual(len(expected(self.native,self.defaults,'observe')),31)

    def test_enabled(self):
        self.assertEqual(len(self.items),45)
        validate(self.items,'observe',self.values['observability'])

    def test_infrastructure_phase(self):
        self.assertEqual(len(expected(self.native,merge(self.values,{'phase':'infrastructure'}),'observe')),19)

    def test_eureka_phase(self):
        self.assertEqual(len(expected(self.native,merge(self.values,{'phase':'eureka'}),'observe')),21)

    def test_secret_override(self):
        values=merge(self.values,{'observability':{'grafanaSecret':'other-monitor'}})
        validate(expected(self.native,values,'observe'),'observe',values['observability'])

    def test_agent_override(self):
        values=merge(self.values,{'observability':{'agentImage':'registry.example/team/agent:2.33.1'}})
        validate(expected(self.native,values,'observe'),'observe',values['observability'])

    def reject(self, change):
        items=copy.deepcopy(self.items)
        change(indexed(items))
        with self.assertRaises(ValueError):
            validate(items,'observe',self.values['observability'])

    def test_public_service_rejected(self):
        self.reject(lambda x:x['Service','jaeger']['spec'].update(type='NodePort'))

    def test_writable_agent_rejected(self):
        self.reject(lambda x:x['Deployment','user-service']['spec']['template']['spec']['containers'][0]['volumeMounts'][0].update(readOnly=False))

    def test_hostpath_rejected(self):
        self.reject(lambda x:x['Deployment','jaeger']['spec']['template']['spec'].update(volumes=[{'name':'bad','hostPath':{'path':'/'}}]))

    def test_wrong_namespace_rejected(self):
        self.reject(lambda x:x['Service','grafana']['metadata'].update(namespace='wrong'))

    def test_wrong_metrics_selector_rejected(self):
        self.reject(lambda x:x['Service','api-gateway-metrics']['spec']['selector'].update({'app.kubernetes.io/name':'user-service'}))

    def test_secret_value_rejected(self):
        def change(x):
            env=x['StatefulSet','grafana']['spec']['template']['spec']['containers'][0]['env']
            e=next(e for e in env if e['name']=='GF_SECURITY_ADMIN_PASSWORD')
            e.clear();e.update(name='GF_SECURITY_ADMIN_PASSWORD',value='bad')
        self.reject(change)

if __name__ == '__main__':
    unittest.main()
