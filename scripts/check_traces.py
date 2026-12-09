"""Read-only smoke verifier for the stable Jaeger v3 HTTP query API.

No trace payloads, URL values or customer data are printed. Checks require actual
span ancestry, not merely matching service names or a shared trace identifier.
"""
import argparse
from datetime import datetime, timedelta, timezone
import json
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

HEX_TRACE = re.compile(r"[0-9a-f]{32}")
HEX_SPAN = re.compile(r"[0-9a-f]{16}")
BASE_URL = "http://127.0.0.1:16686"
APPLICATIONS = frozenset({"api-gateway", "user-service", "account-service",
                          "transaction-service", "notification-service", "eureka-server"})


def tag(span, key):
    return next((t.get("value") for t in span.get("tags", []) if t.get("key") == key), None)


class Trace:
    def __init__(self, data):
        self.id = data["traceID"].lower()
        if not HEX_TRACE.fullmatch(self.id) or int(self.id, 16) == 0:
            raise ValueError("Invalid trace identity")
        self.processes = data["processes"]
        self.spans = {}
        for span in data["spans"]:
            identity = span["spanID"].lower()
            if (not HEX_SPAN.fullmatch(identity) or int(identity, 16) == 0
                    or span["traceID"].lower() != self.id or identity in self.spans
                    or span["processID"] not in self.processes):
                raise ValueError("Invalid or ambiguous span identity")
            self.spans[identity] = span

    def select(self, service, kind, topic=None):
        result = []
        for identity, span in self.spans.items():
            if (self.processes[span["processID"]]["serviceName"] != service
                    or tag(span, "span.kind") != kind):
                continue
            if topic is not None and (tag(span, "messaging.system") != "kafka"
                    or topic not in (tag(span, "messaging.destination.name"),
                                     tag(span, "messaging.destination"))):
                continue
            result.append(identity)
        return result

    def descends(self, child, ancestor, *, messaging=False):
        """Follow only same-trace parent references (or Kafka same-trace links)."""
        allowed = {"CHILD_OF", "FOLLOWS_FROM"} if messaging else {"CHILD_OF"}
        seen = {child}
        pending = [child]
        while pending:
            current = pending.pop()
            for ref in self.spans[current].get("references", []):
                parent = str(ref.get("spanID", "")).lower()
                if (ref.get("refType") not in allowed
                        or str(ref.get("traceID", "")).lower() != self.id
                        or parent not in self.spans or parent in seen):
                    continue
                if parent == ancestor:
                    return True
                seen.add(parent)
                pending.append(parent)
        return False

    def chain(self, nodes, *, messaging=False):
        if not nodes or not nodes[0]:
            return False
        reachable = nodes[0]
        for step in nodes[1:]:
            reachable = [child for child in step if any(
                self.descends(child, parent, messaging=messaging) for parent in reachable)]
            if not reachable:
                return False
        return True

    def has_span(self, service, identity):
        span = self.spans.get(identity.lower())
        return span is not None and self.processes[span["processID"]]["serviceName"] == service

    def http_chain(self):
        return self.chain([self.select("api-gateway", "server"),
                           self.select("api-gateway", "client"),
                           self.select("transaction-service", "server"),
                           self.select("transaction-service", "client"),
                           self.select("account-service", "server")])

    def kafka_chain(self, producer, topic, *, from_http=False):
        nodes = [self.select(producer, "producer", topic),
                 self.select("notification-service", "consumer", topic)]
        # A failed send is not proof of a delivered message.
        nodes[0] = [sid for sid in nodes[0] if tag(self.spans[sid], "error") is not True]
        if from_http:
            nodes.insert(0, self.select(producer, "server"))
        return self.chain(nodes, messaging=True)


def get(path, params=None):
    url = BASE_URL + path
    if params:
        url += "?" + urllib.parse.urlencode(params)
    # The backend is explicitly local; do not send trace queries through a proxy.
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    with opener.open(url, timeout=10) as response:
        result = json.load(response)
    if not isinstance(result, dict) or result.get("error") or result.get("errors"):
        raise ValueError("Jaeger query reported errors or invalid response")
    return result


def services():
    names = get("/api/v3/services").get("services")
    if not isinstance(names, list) or not all(isinstance(n, str) for n in names):
        raise ValueError("Unexpected Jaeger v3 services response")
    return names


def otlp_id(value, pattern):
    # Jaeger v3 uses the OTLP JSON encoding (hex IDs, not protobuf base64).
    if not isinstance(value, str) or not pattern.fullmatch(value.lower()) or int(value, 16) == 0:
        raise ValueError("Invalid OTLP identifier")
    return value.lower()


def attributes(items):
    values = {}
    for item in items:
        key = item["key"]
        if key in values:
            raise ValueError("Duplicate OTLP attribute")
        value = item["value"]
        if not isinstance(value, dict) or len(value) != 1:
            raise ValueError("Invalid OTLP attribute value")
        # Only scalar attributes used by the verifier are material.
        values[key] = next(iter(value.values()))
    return values


KINDS = {1: "internal", 2: "server", 3: "client", 4: "producer", 5: "consumer"}
KINDS.update({"SPAN_KIND_" + name.upper(): name for name in tuple(KINDS.values())})


def parse_traces(payload):
    """Normalize v3 OTLP resource/scope spans into the existing strict graph model.

    Search responses combine multiple traces; group by their actual trace ID,
    never by resource or scope. Preserve same-trace links for Kafka only.
    """
    resources = payload["result"]["resourceSpans"]
    if not isinstance(resources, list):
        raise ValueError("Invalid OTLP resourceSpans")
    grouped = {}
    for index, resource in enumerate(resources):
        service = attributes(resource.get("resource", {}).get("attributes", [])).get("service.name")
        if not isinstance(service, str) or not service:
            raise ValueError("Missing OTLP service.name")
        process = str(index)
        for scope in resource.get("scopeSpans", []):
            for span in scope.get("spans", []):
                identity = otlp_id(span["traceId"], HEX_TRACE)
                sid = otlp_id(span["spanId"], HEX_SPAN)
                data = grouped.setdefault(identity, {"traceID": identity, "processes": {}, "spans": []})
                data["processes"][process] = {"serviceName": service}
                tags = attributes(span.get("attributes", []))
                # Span kind and status are authoritative OTLP fields, not tags.
                tags["span.kind"] = KINDS.get(span.get("kind"))
                if span.get("status", {}).get("code") in (2, "STATUS_CODE_ERROR"):
                    tags["error"] = True
                refs = []
                parent = span.get("parentSpanId", "")
                if parent and parent != "0" * 16:
                    refs.append({"traceID": identity, "spanID": otlp_id(parent, HEX_SPAN), "refType": "CHILD_OF"})
                for link in span.get("links", []):
                    refs.append({"traceID": otlp_id(link["traceId"], HEX_TRACE),
                                 "spanID": otlp_id(link["spanId"], HEX_SPAN), "refType": "FOLLOWS_FROM"})
                data["spans"].append({"traceID": identity, "spanID": sid, "processID": process,
                                      "tags": [{"key": k, "value": v} for k, v in tags.items()],
                                      "references": refs})
    return [Trace(data) for data in grouped.values()]


def trace_query(path, params=None):
    try:
        return parse_traces(get(path, params))
    except urllib.error.HTTPError as error:
        if error.code == 404:
            return []  # v3 explicitly returns 404 for no trace matches.
        raise


def find_exact(identity):
    otlp_id(identity, HEX_TRACE)
    traces = trace_query("/api/v3/traces/" + identity)
    if any(trace.id != identity for trace in traces):
        raise ValueError("Unexpected trace in exact lookup")
    return traces[0] if traces else None


def check(mode, identity, span_id=""):
    if mode == "ready":
        services()
        return True
    if mode == "services":
        return APPLICATIONS <= set(services())
    if mode in ("http", "account-kafka", "transaction-log"):
        trace = find_exact(identity)
        if trace is None:
            return False
        if mode == "transaction-log":
            return bool(HEX_SPAN.fullmatch(span_id) and trace.has_span("transaction-service", span_id))
        return (trace.http_chain() if mode == "http" else
                trace.kafka_chain("account-service", "account-events", from_http=True))
    if mode == "outbox-kafka":
        # Run immediately after the first real outbox event is delivered, before
        # synthetic replay messages or subsequent monetary operations.
        end = datetime.now(timezone.utc)
        start = end - timedelta(hours=1)
        traces = trace_query("/api/v3/traces", {
            "query.serviceName": "transaction-service",
            "query.startTimeMin": start.isoformat(), "query.startTimeMax": end.isoformat(),
            "query.searchDepth": 100, "query.attributes": json.dumps({"messaging.system": "kafka"}),
        })
        return any(trace.kafka_chain("transaction-service", "transaction-events") for trace in traces)
    raise ValueError("Unknown trace check mode")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("ready", "services", "http", "account-kafka", "outbox-kafka", "transaction-log"))
    parser.add_argument("--trace-id", default="")
    parser.add_argument("--span-id", default="")
    args = parser.parse_args()
    try:
        ok = check(args.mode, args.trace_id, args.span_id)
    except urllib.error.HTTPError as error:
        # Report status but never response content or trace payloads.
        print(f"Trace check unavailable: {args.mode} (HTTP {error.code})", file=sys.stderr)
        return 2
    except (OSError, ValueError, KeyError, TypeError, AttributeError) as error:
        # Avoid exception messages because a backend response could contain trace data.
        print(f"Trace check unavailable: {args.mode} ({type(error).__name__})", file=sys.stderr)
        return 2
    if not ok:
        return 1
    print(f"Trace check passed: {args.mode}" + (f" trace={args.trace_id}" if args.trace_id else ""))
    return 0


if __name__ == "__main__":
    sys.exit(main())
