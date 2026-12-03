"""Run against the reviewed MeshDeck source on PYTHONPATH. No radio, service or station DB."""
import json
import sqlite3
import threading
from pathlib import Path
from meshdeck import observations
from meshdeck.diagnostics import classify_rf_evidence

fixture=(Path(__file__).parent/"fixtures/rc3/station.jsonl").read_text()
store=observations.ObservationStore()
store.lock=threading.RLock()
store.db=sqlite3.connect(":memory:")
store.db.executescript(observations.SCHEMA)
store.db.executescript("""CREATE TABLE mesh_links(scope,event_id,kind,src,dst,t,snr,rssi);
CREATE TABLE station_receipts(scope,ident,source,previous,at,PRIMARY KEY(scope,ident));""")
first=store.import_observations_jsonl(fixture,station_label="fixture-mobile")
again=store.import_observations_jsonl(fixture,station_label="fixture-mobile")
assert first["imported_observations"]==again["total_observations"]==1 and again["imported_observations"]==0
kind,meas,ev=store.db.execute("SELECT kind,measurements,evidence FROM network_observations").fetchone()
assert kind=="packet" and json.loads(meas)["antenna_label"]=="Fixture-whip" and "position" not in json.loads(meas)
proof=classify_rf_evidence(json.loads(ev))
assert proof["relayed_rf"] and not proof["direct_rf"] and first["imported_links"]==0
geo=(Path(__file__).parent/"fixtures/rc3/receiver.jsonl").read_text()
assert store.import_observations_jsonl(geo,station_label="fixture-mobile")["total_observations"]==2
assert store.import_observations_jsonl(geo,station_label="fixture-mobile")["imported_observations"]==0
node,ev=store.db.execute("SELECT node,evidence FROM network_observations WHERE kind='position'").fetchone()
assert node=="!f0000001" and not classify_rf_evidence(json.loads(ev))["rf_reception"]
print("PASS opt-in receiver GPS is scoped to the receiving node without claiming a transmission")
print("PASS reviewed MeshDeck importer, stable station identity, RF hop evidence and GPS exclusion")
