"""Create deterministic demonstration inputs in an explicit output directory for the Android emulator."""
import json
import sys
from pathlib import Path

out = Path(sys.argv[1])
out.mkdir(exist_ok=True, parents=True)
start = "2026-01-03T09:00:00Z"
end = "2026-01-03T09:02:00Z"
names = {1: "Bench sensor", 2: "Battery fixture", 75: "Last fixture"}
rows = []
for i in range(1, 76):
    row = dict(address=f"02:00:00:00:01:{i:02X}", name=names.get(i, ""),
               samples=80-i, rssi_min=-72, rssi_max=-48, rssi_avg=-60,
               first_seen_utc=start, last_seen_utc=end, incomplete_data_samples=0,
               local_bond_state=12 if i == 1 else 10, manufacturer_ids=[89] if i in names else [],
               service_uuids=["0000180f-0000-1000-8000-00805f9b34fb"] if i == 2 else [])
    rows.append(row)
report = dict(schema="dd-pocket-ble-v2", started_utc=start, ended_utc=end, outcome="completed",
              observations=rows, truncated=False, requested_seconds=120, elapsed_ms=120000)
(out/"bench-ble.json").write_text(json.dumps(report))
collection = dict(schema="dd-pocket-collection-v1", site="fixture", session_id="session-fixture1",
                  status="recovery_unverified", started_utc=start, updated_utc=end, rounds=4, interval_min=3,
                  window_min=12, passes=[dict(pass_number=i, role="training", started_utc=start, ended_utc=end,
                  recovery_verified=i == 1) for i in (1,2)])
for row in collection["passes"]:
    row["pass"] = row.pop("pass_number")
collection["passes"][0]["survey_id"] = 1
(out/"collection.json").write_text(json.dumps(collection))
