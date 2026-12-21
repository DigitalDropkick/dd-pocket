"""Private owner-review projection, in the two existing import paths."""
import contextlib
import json
import sys
import tempfile
import unittest
import uuid
import zipfile
from pathlib import Path

sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'tools/pocket_sync'))
from history_pull import TABLES, context_index, context_snapshot
from history_store import connect, backfill_analysis, merge_review, packed, sha
from review_projection import PREFIX, validate


def receipt(x):
    return dict(name=PREFIX+x["id"],row=packed(x))


def register():
    profile=str(uuid.uuid4())
    return dict(topic="camera",event="register",model="Fixture",source="Equipment label",
                started=100,ended=100,sequence=1,id=profile,profile=profile,
                asset_id="fixture",share=True)


def event(p, name, seq, **values):
    return {**{k:p[k] for k in ("profile","topic","share","asset_id")},
            "event":name,"sequence":seq,"id":str(uuid.uuid4()),"started":seq*100,
            "ended":seq*100,**values}


class Projection(unittest.TestCase):
    def test_private_selection_and_partial_history(self):
        profile=register()
        mark=event(profile,"setup_start",2)
        class Phone:
            def command(this,cmd,**kw):
                self.assertIn(PREFIX,cmd)
                self.assertNotIn("inventory-review/",cmd)
                self.assertNotIn("inventory-local-review/",cmd)
                x=receipt(mark)
                raw=("receipt|"+x["name"].encode().hex()+"|"+x["row"].encode().hex()+"\n").encode()
                return (sha(raw)+"  -\n").encode() if cmd.endswith("| sha256sum") else raw
        with tempfile.TemporaryDirectory() as name, contextlib.closing(connect(name)) as db:
            _, data=context_snapshot(Phone())
            context_index(db,"i",data)
            context_index(db,"i",data)
            data["receipt"]=[receipt(profile)]
            context_index(db,"i",data)
            data["receipt"]=[]
            context_index(db,"i",data)
            with self.assertRaises(ValueError):
                merge_review(db,"i",receipt(dict(profile,model="Changed")))
            self.assertEqual(db.execute("SELECT count(*) FROM context").fetchone()[0],2)
            self.assertEqual(db.execute("SELECT count(*) FROM reading").fetchone()[0],0)

    def test_checked_export_second_import_and_foreign_receipts(self):
        p=register()
        data=[receipt(p),dict(name="inventory-review/v1/ignored",row="not sent"),
              dict(name="inventory-local-review/v1/ignored",row="local")]
        original=dict(record_id="fixture/1",cursor=1,source="Bluetooth LE",kind="observation",
                      journal_time_ms=100,original_session_id="s",measurement={"retained_original":
                      {"at":100,"addr":"02:00:5E:00:53:01","class":"advertisement","rssi":-62}})
        with tempfile.TemporaryDirectory() as name, contextlib.closing(connect(name)) as db:
            path=Path(name)/"test.zip"
            files={"records.jsonl":(packed(original)+"\n").encode(),
                   "context/receipt.jsonl":"".join(packed(x)+"\n" for x in data).encode()}
            with zipfile.ZipFile(path,"w") as z:
                for k,v in files.items():z.writestr(k,v)
                z.writestr("SHA256SUMS","".join(sha(v)+"  "+k+"\n" for k,v in files.items()))
            digest=sha(path.read_bytes())
            self.assertEqual(backfill_analysis(db,path,digest),1)
            self.assertEqual(backfill_analysis(db,path,digest),0)
            self.assertEqual(db.execute("SELECT count(*) FROM context").fetchone()[0],1)
            self.assertEqual(db.execute("SELECT count(*) FROM reading").fetchone()[0],1)

    def test_reject_unapproved_or_unscoped_fields(self):
        p=register()
        for delta in (dict(share=False),dict(site="private"),dict(key="private"),dict(event="alien"),
                      dict(measured=80),dict(ap="private"),dict(reference="private")):
            with self.assertRaises(ValueError):
                validate("i",receipt(dict(p,**delta)))
        link=event(p,"link",2,address="02:00:5E:00:53:01",role="wifi",protocol="network_client",source=p["source"])
        validate("i",receipt(link))
        x=event(p,"snapshot",3,address=link["address"],link=link["id"],digest="a"*64,
                measured=200,band="5 GHz",state="associated",rssi_dbm=-43)
        validate("i",receipt(x))
        with self.assertRaises(ValueError):
            validate("i",receipt(dict(x,state="dhcp")))
        p.pop("model")
        p.update(topic="range",receiver="i",revision="range/1",address=link["address"],source="Bluetooth LE",
                 mode="balanced",band="2.4 GHz",path="Line of sight")
        validate("i",receipt(p))
        with self.assertRaises(ValueError):
            validate("other",receipt(p))
        b=event(p,"begin",2,index=0,metres=1)
        x=event(p,"stop",3,index=0,metres=1,begin=b["id"],started=200,ended=60200,
                duration_s=60,n=60,occupied=60,gap_ms=1100,q1=-65,q3=-60,median=-63,clean=True)
        validate("i",receipt(x))
        for delta in (dict(gap_ms=22000),dict(clean=False),dict(q1=-59),dict(index=-1)):
            with self.assertRaises(ValueError):
                validate("i",receipt(dict(x,**delta)))
