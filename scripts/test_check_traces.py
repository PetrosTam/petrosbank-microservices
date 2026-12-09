"""Offline structural regression tests for the Jaeger smoke verifier."""
import copy
import unittest
from unittest.mock import patch
import urllib.error
from check_traces import Trace, parse_traces, check, find_exact, APPLICATIONS, services

TRACE = "1" * 32
OTHER = "2" * 32


def fixture(*spec):
    data = {"traceID": TRACE, "processes": {}, "spans": []}
    for number, (service, kind, parent, topic) in enumerate(spec, 1):
        process = "p" + str(number)
        data["processes"][process] = {"serviceName": service}
        span = {"spanID": f"{number:016x}", "traceID": TRACE, "processID": process,
                "tags": [{"key": "span.kind", "value": kind}], "references": []}
        if parent:
            span["references"].append({"traceID": TRACE, "spanID": f"{parent:016x}", "refType": "CHILD_OF"})
        if topic:
            span["tags"] += [{"key": "messaging.system", "value": "kafka"},
                             {"key": "messaging.destination.name", "value": topic}]
        data["spans"].append(span)
    return data


HTTP = fixture(("api-gateway", "server", 0, None), ("api-gateway", "client", 1, None),
               ("transaction-service", "server", 2, None), ("transaction-service", "client", 3, None),
               ("account-service", "server", 4, None))
KAFKA = fixture(("account-service", "server", 0, None), ("account-service", "producer", 1, "account-events"),
                ("notification-service", "consumer", 2, "account-events"))


class TraceTest(unittest.TestCase):
    def test_http_chain(self):
        self.assertTrue(Trace(HTTP).http_chain())

    def test_matching_trace_id_without_parent_is_not_enough(self):
        data = copy.deepcopy(HTTP)
        data["spans"][2]["references"] = []
        self.assertFalse(Trace(data).http_chain())

    def test_wrong_service_is_rejected(self):
        data = copy.deepcopy(HTTP)
        data["processes"]["p5"]["serviceName"] = "user-service"
        self.assertFalse(Trace(data).http_chain())

    def test_kafka_http_to_consumer(self):
        self.assertTrue(Trace(KAFKA).kafka_chain("account-service", "account-events", from_http=True))

    def test_wrong_topic_is_rejected(self):
        self.assertFalse(Trace(KAFKA).kafka_chain("account-service", "transaction-events", from_http=True))

    def test_cross_trace_reference_is_rejected(self):
        data = copy.deepcopy(KAFKA)
        data["spans"][2]["references"][0]["traceID"] = OTHER
        self.assertFalse(Trace(data).kafka_chain("account-service", "account-events", from_http=True))

    def test_outbox_independent_trace(self):
        data = fixture(("transaction-service", "producer", 0, "transaction-events"),
                       ("notification-service", "consumer", 1, "transaction-events"))
        self.assertTrue(Trace(data).kafka_chain("transaction-service", "transaction-events"))
        self.assertFalse(Trace(data).kafka_chain("transaction-service", "transaction-events", from_http=True))

    def test_failed_producer_is_not_delivery(self):
        data = copy.deepcopy(KAFKA)
        data["spans"][1]["tags"].append({"key": "error", "value": True})
        self.assertFalse(Trace(data).kafka_chain("account-service", "account-events", from_http=True))

    def test_log_span_must_belong_to_expected_service(self):
        trace = Trace(HTTP)
        self.assertTrue(trace.has_span("transaction-service", "0000000000000003"))
        self.assertFalse(trace.has_span("account-service", "0000000000000003"))
        self.assertFalse(trace.has_span("transaction-service", "0000000000000099"))

    def test_duplicate_span_id_is_rejected(self):
        data = copy.deepcopy(HTTP)
        data["spans"].append(data["spans"][0])
        with self.assertRaises(ValueError):
            Trace(data)


# OTLP JSON fixtures based on Jaeger v2.23.0 HTTPGateway responses.
def otlp(*spec, trace_id=TRACE):
    resources = []
    for n, (service, kind, parent, topic) in enumerate(spec, 1):
        attrs = []
        if topic:
            attrs = [{"key": "messaging.system", "value": {"stringValue": "kafka"}},
                     {"key": "messaging.destination.name", "value": {"stringValue": topic}}]
        span = {"traceId": trace_id, "spanId": f"{n:016x}", "kind": kind, "attributes": attrs}
        if parent:
            span["parentSpanId"] = f"{parent:016x}"
        resources.append({"resource": {"attributes": [{"key": "service.name", "value": {"stringValue": service}}]},
                          "scopeSpans": [{"scope": {"name": "fixture"}, "spans": [span]}]})
    return {"result": {"resourceSpans": resources}}


V3_HTTP = otlp(("api-gateway", 2, 0, None), ("api-gateway", 3, 1, None),
               ("transaction-service", 2, 2, None), ("transaction-service", 3, 3, None),
               ("account-service", 2, 4, None))
V3_KAFKA = otlp(("account-service", "SPAN_KIND_SERVER", 0, None),
                ("account-service", "SPAN_KIND_PRODUCER", 1, "account-events"),
                ("notification-service", "SPAN_KIND_CONSUMER", 2, "account-events"))
V3_OUTBOX = otlp(("transaction-service", 4, 0, "transaction-events"),
                 ("notification-service", 5, 1, "transaction-events"))


class V3QueryTest(unittest.TestCase):
    @patch("check_traces.get", return_value={"services": []})
    def test_ready_empty_services(self, get):
        self.assertTrue(check("ready", ""))
        get.assert_called_once_with("/api/v3/services")

    @patch("check_traces.get", return_value={"data": []})
    def test_legacy_response_rejected(self, get):
        with self.assertRaises(ValueError):
            services()

    @patch("check_traces.get", return_value={"services": sorted(APPLICATIONS)})
    def test_all_services(self, get):
        self.assertTrue(check("services", ""))

    @patch("check_traces.get", return_value=V3_HTTP)
    def test_exact_v3_http(self, get):
        self.assertTrue(check("http", TRACE))
        get.assert_called_once_with("/api/v3/traces/" + TRACE, None)

    @patch("check_traces.get", return_value=V3_HTTP)
    def test_exact_wrong_trace(self, get):
        with self.assertRaises(ValueError):
            find_exact(OTHER)

    @patch("check_traces.get", return_value=V3_KAFKA)
    def test_v3_kafka(self, get):
        self.assertTrue(check("account-kafka", TRACE))

    @patch("check_traces.get", return_value=V3_OUTBOX)
    def test_search_uses_v3_parameters(self, get):
        self.assertTrue(check("outbox-kafka", ""))
        path, params = get.call_args.args
        self.assertEqual(path, "/api/v3/traces")
        self.assertEqual(params["query.serviceName"], "transaction-service")
        self.assertEqual(params["query.searchDepth"], 100)
        self.assertIn("query.startTimeMin", params)
        self.assertIn("query.startTimeMax", params)
        self.assertIn("kafka", params["query.attributes"])

    def test_v3_multi_trace_isolation(self):
        payload = copy.deepcopy(V3_OUTBOX)
        payload["result"]["resourceSpans"][1]["scopeSpans"][0]["spans"][0]["traceId"] = OTHER
        traces = parse_traces(payload)
        self.assertEqual(len(traces), 2)
        self.assertFalse(any(t.kafka_chain("transaction-service", "transaction-events") for t in traces))

    def test_v3_failed_status(self):
        payload = copy.deepcopy(V3_OUTBOX)
        span = payload["result"]["resourceSpans"][0]["scopeSpans"][0]["spans"][0]
        for status in (2, "STATUS_CODE_ERROR"):
            span["status"] = {"code": status}
            self.assertFalse(parse_traces(payload)[0].kafka_chain("transaction-service", "transaction-events"))

    def test_v3_same_trace_link_only_for_messaging(self):
        payload = copy.deepcopy(V3_OUTBOX)
        span = payload["result"]["resourceSpans"][1]["scopeSpans"][0]["spans"][0]
        span.pop("parentSpanId")
        span["links"] = [{"traceId": TRACE, "spanId": "0000000000000001"}]
        t = parse_traces(payload)[0]
        self.assertTrue(t.kafka_chain("transaction-service", "transaction-events"))
        self.assertFalse(t.descends("0000000000000002", "0000000000000001"))
        span["links"][0]["traceId"] = OTHER
        self.assertFalse(parse_traces(payload)[0].kafka_chain("transaction-service", "transaction-events"))

    def test_v3_duplicate_span_rejected(self):
        payload = copy.deepcopy(V3_HTTP)
        spans = payload["result"]["resourceSpans"][0]["scopeSpans"][0]["spans"]
        spans.append(copy.deepcopy(spans[0]))
        with self.assertRaises(ValueError):
            parse_traces(payload)

    @patch("check_traces.get", side_effect=urllib.error.HTTPError("local", 404, "not found", {}, None))
    def test_v3_no_match(self, get):
        self.assertIsNone(find_exact(TRACE))
        self.assertFalse(check("outbox-kafka", ""))
        with self.assertRaises(urllib.error.HTTPError):
            check("ready", "")

    @patch("check_traces.get", side_effect=urllib.error.HTTPError("local", 500, "failure", {}, None))
    def test_v3_server_error_not_no_match(self, get):
        with self.assertRaises(urllib.error.HTTPError):
            find_exact(TRACE)


if __name__ == "__main__":
    unittest.main()
