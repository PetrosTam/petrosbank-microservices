"""Offline reference and comparison tests; actual Helm rendering is a separate gate."""
import copy
import json
import unittest
from check_helm import CHART, base_items, check_bundle, compare, expected, indexed, merge, parse_render, read_json


class HelmReferenceTests(unittest.TestCase):
    def setUp(self):
        self.native = base_items()
        self.values = read_json(CHART / 'values.yaml')
        self.default = expected(self.native, self.values, 'petrosbank')

    def test_bundle(self):
        self.assertEqual(indexed(check_bundle()), indexed(self.native))

    def test_default_native_parity(self):
        self.assertEqual(len(self.default), 31)
        for item in self.default:
            if item['kind'] == 'Deployment':
                del item['spec']['template']['metadata']['annotations']
        compare(self.default, self.native)

    def test_bootstrap(self):
        result = expected(self.native, merge(self.values, {'phase':'infrastructure'}), 'petrosbank')
        self.assertEqual(len(result), 19)
        self.assertFalse(any(x['kind'] == 'Deployment' for x in result))

    def test_eureka_phase(self):
        result = expected(self.native, merge(self.values, {'phase':'eureka'}), 'petrosbank')
        self.assertEqual(len(result), 21)
        self.assertEqual([x['metadata']['name'] for x in result if x['kind'] == 'Deployment'], ['eureka-server'])

    def test_parse_json_documents(self):
        text = '\n'.join('---\n# Source: petrosbank/templates/resources.yaml\n' + json.dumps(x) for x in self.default)
        compare(parse_render(text), self.default)

    def test_duplicate_identity_rejected(self):
        with self.assertRaises(ValueError):
            parse_render('\n---\n'.join(json.dumps(self.default[0]) for _ in range(2)))

    def test_duplicate_json_key_rejected(self):
        with self.assertRaises(ValueError):
            parse_render('{"kind":"Service","kind":"Secret","metadata":{"name":"x"}}')

    def test_missing_object_rejected(self):
        with self.assertRaises(ValueError):
            compare(self.default[:-1], self.default)

    def test_tampered_secret_ref_rejected(self):
        actual = copy.deepcopy(self.default)
        app = indexed(actual)['Deployment','user-service']
        env = next(x for x in app['spec']['template']['spec']['containers'][0]['env'] if x['name'] == 'JWT_SECRET')
        env['valueFrom']['secretKeyRef']['name'] = 'wrong'
        with self.assertRaises(ValueError):
            compare(actual, self.default)

    def test_overrides_and_namespace(self):
        values = merge(self.values, {'existingSecret':'other','applicationImages':{'tag':'ci'}, 'storageClass':'other','infrastructure':{'redis':{'storage':'3Gi'}}})
        objects = indexed(expected(self.native, values, 'test-ns'))
        self.assertTrue(all(x['metadata']['namespace'] == 'test-ns' for x in objects.values()))
        self.assertFalse(any(kind in ('Namespace','Secret') for kind,_ in objects))
        c = objects['Deployment','user-service']['spec']['template']['spec']['containers'][0]
        self.assertTrue(c['image'].endswith(':ci'))
        self.assertTrue(all(x['valueFrom']['secretKeyRef']['name'] == 'other' for x in c['env'] if 'secretKeyRef' in x.get('valueFrom',{})))
        claim = objects['StatefulSet','redis']['spec']['volumeClaimTemplates'][0]['spec']
        self.assertEqual((claim['storageClassName'],claim['resources']['requests']['storage']), ('other','3Gi'))

    def test_config_checksum_changes(self):
        changed = expected(self.native, merge(self.values, {'config':{'redisTimeout':'3s'}}), 'petrosbank')
        a, b = indexed(self.default), indexed(changed)
        for key in a:
            if key[0] == 'Deployment':
                self.assertNotEqual(a[key]['spec']['template']['metadata']['annotations'], b[key]['spec']['template']['metadata']['annotations'])

    def test_upgrade_scope(self):
        changed = expected(self.native, merge(self.values, read_json(CHART/'values-upgrade-smoke.yaml')), 'petrosbank')
        a,b = indexed(self.default),indexed(changed)
        self.assertEqual([key for key in a if a[key] != b[key]], [('Deployment','api-gateway')])
        self.assertEqual(b['Deployment','api-gateway']['spec']['template']['spec']['containers'][0]['resources']['requests']['cpu'], '150m')


if __name__ == '__main__':
    unittest.main()
