"""Fail CI when standard or integration reports disappear, shrink, or contain failures/skips.
Run only after a fresh Maven clean verify. No arbitrary coverage percentage is assumed.
"""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
STANDARD = {"user-service": 74, "account-service": 107, "transaction-service": 137,
            "notification-service": 27, "eureka-server": 1, "api-gateway": 0}
INTEGRATION = {"user-service": 49, "account-service": 71, "transaction-service": 149, "notification-service": 12}


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def check_reports(module, directory, minimum):
    reports = sorted((ROOT / module / "target" / directory).glob("TEST-*.xml"))
    total = 0
    for report in reports:
        suite = ET.parse(report).getroot()
        require(suite.tag == "testsuite", f"Unexpected XML root: {report}")
        for field in ("failures", "errors", "skipped"):
            require(int(suite.get(field, "0")) == 0, f"{module}: {field} in {report.name}")
        total += int(suite.attrib["tests"])
    require(total >= minimum, f"{module}/{directory}: {total} tests, expected at least {minimum}")
    print(f"{module}/{directory}: {total} passed (minimum {minimum})")
    return total


def check_coverage(module, directory):
    report = ROOT / module / "target/site" / directory / "jacoco.xml"
    require(report.is_file(), f"Missing coverage report: {report}")
    root = ET.parse(report).getroot()
    line = next((c for c in root.findall("counter") if c.get("type") == "LINE"), None)
    require(line is not None, f"Missing line counter: {report}")
    covered, missed = int(line.attrib["covered"]), int(line.attrib["missed"])
    require(covered + missed > 0, f"Empty coverage: {report}")
    print(f"{module}/{directory}: line coverage {covered}/{covered+missed} ({100*covered/(covered+missed):.1f}%)")


def main():
    standard = integration = 0
    for module, minimum in STANDARD.items():
        count = check_reports(module, "surefire-reports", minimum)
        standard += count
        if count:
            check_coverage(module, "jacoco")
    for module, minimum in INTEGRATION.items():
        integration += check_reports(module, "failsafe-reports", minimum)
        check_coverage(module, "jacoco-it")
    print(f"TEST REPORT GATE PASSED: {standard} standard + {integration} integration = {standard+integration} tests")


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, OSError, ValueError, KeyError, ET.ParseError) as exc:
        print(f"TEST REPORT GATE FAILED: {exc}", file=sys.stderr)
        sys.exit(1)
