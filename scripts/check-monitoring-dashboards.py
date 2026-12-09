"""Validate the version-controlled classic Grafana dashboards without a running server."""
import json
from pathlib import Path

root = Path(__file__).resolve().parents[1] / "monitoring/grafana/dashboards"
expected = {"petrosbank-services": 6, "petrosbank-delivery": 4}
files = sorted(root.glob("*.json"))
assert {p.stem for p in files} == set(expected), "Unexpected dashboard manifest"
for path in files:
    dashboard = json.loads(path.read_text(encoding="utf-8"))
    assert dashboard["uid"] == path.stem and dashboard["editable"] is False
    panels = dashboard["panels"]
    assert len(panels) == expected[path.stem]
    assert len({p["id"] for p in panels}) == len(panels)
    cells = set()
    for panel in panels:
        assert panel["type"] == "timeseries"
        assert panel["datasource"]["uid"] == "petrosbank-prometheus"
        assert panel["targets"] and all(t["expr"].strip() and t["datasource"]["uid"] == "petrosbank-prometheus" for t in panel["targets"])
        pos = panel["gridPos"]
        assert 0 <= pos["x"] < pos["x"] + pos["w"] <= 24 and pos["y"] >= 0 and pos["h"] > 0
        area = {(x, y) for x in range(pos["x"], pos["x"] + pos["w"]) for y in range(pos["y"], pos["y"] + pos["h"])}
        assert not cells.intersection(area), "Overlapping panels"
        cells.update(area)
    print(f"Dashboard verified: {path.stem} ({len(panels)} panels)")
print("MONITORING DASHBOARD GATE PASSED")
