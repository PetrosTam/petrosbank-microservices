import copy
import unittest
from check_kubernetes import load, validate, unique_object


class FoundationTests(unittest.TestCase):
    def setUp(self):
        self.items = load()

    def obj(self, kind, name):
        return next(x for x in self.items if x['kind'] == kind and x['metadata']['name'] == name)

    def container(self, kind, name):
        return self.obj(kind, name)['spec']['template']['spec']['containers'][0]

    def test_valid(self):
        self.assertEqual(validate(self.items), {'Namespace':1,'ConfigMap':1,'Deployment':6,'StatefulSet':6,'Service':18})

    def test_duplicate_identity(self):
        self.items.append(copy.deepcopy(self.items[0]))
        with self.assertRaises(ValueError): validate(self.items)

    def test_duplicate_key(self):
        with self.assertRaises(ValueError): unique_object([('name','one'),('name','two')])

    def test_wrong_namespace(self):
        self.obj('Service','redis')['metadata']['namespace'] = 'default'
        with self.assertRaises(ValueError): validate(self.items)

    def test_external_service(self):
        self.obj('Service','redis')['spec']['type'] = 'NodePort'
        with self.assertRaises(ValueError): validate(self.items)

    def test_management_exposure(self):
        self.obj('Service','user-service')['spec']['ports'].append({'port':9091,'targetPort':'management'})
        with self.assertRaises(ValueError): validate(self.items)

    def test_literal_secret(self):
        c = self.container('Deployment','user-service')
        c['env'] = [v for v in c['env'] if v['name'] != 'JWT_SECRET'] + [{'name':'JWT_SECRET','value':'unsafe'}]
        with self.assertRaises(ValueError): validate(self.items)

    def test_excessive_secret_scope(self):
        self.container('Deployment','api-gateway')['env'].append({'name':'JWT_SECRET','valueFrom':{'secretKeyRef':{'name':'petrosbank-runtime','key':'JWT_SECRET'}}})
        with self.assertRaises(ValueError): validate(self.items)

    def test_postgres_mount(self):
        self.container('StatefulSet','account-db')['volumeMounts'][0]['mountPath'] = '/var/lib/postgresql/data'
        with self.assertRaises(ValueError): validate(self.items)

    def test_liveness_dependency(self):
        self.container('Deployment','transaction-service')['livenessProbe']['tcpSocket']['port'] = 'management'
        with self.assertRaises(ValueError): validate(self.items)

    def test_jwt_maximum(self):
        self.obj('ConfigMap','petrosbank-config')['data']['JWT_ACCESS_TOKEN_EXPIRATION_MS'] = '1800000'
        with self.assertRaises(ValueError): validate(self.items)

    def test_kafka_advertised_listener(self):
        c = self.container('StatefulSet','kafka')
        next(v for v in c['env'] if v['name'] == 'KAFKA_ADVERTISED_LISTENERS')['value'] = 'INTERNAL://localhost:29092'
        with self.assertRaises(ValueError): validate(self.items)


if __name__ == '__main__':
    unittest.main()
