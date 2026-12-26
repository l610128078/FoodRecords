"""Catalog data integrity, provenance guard rails and real public HTTP tests."""
import hashlib
import json
import re
import tempfile
import threading
import unittest
from datetime import date
from pathlib import Path
from socketserver import ThreadingMixIn
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen
from unittest.mock import patch
from wsgiref.simple_server import WSGIRequestHandler, WSGIServer, make_server

import catalog_source
from sync_server import create_app, MAX_CATALOG_BYTES

HERE = Path(__file__).resolve().parent
CATALOG = HERE / "food_catalog_v1.json"
ASSET = HERE.parent / "app/src/main/assets/food_catalog_v1.json"


class Silent(WSGIRequestHandler):
    def log_message(self, *args):
        pass


class Threaded(ThreadingMixIn, WSGIServer):
    daemon_threads = True


class CatalogDataTest(unittest.TestCase):
    def test_source_and_snapshots_identical(self):
        generated = catalog_source.encoded_snapshot()
        self.assertEqual(CATALOG.read_bytes(), generated)
        self.assertEqual(ASSET.read_bytes(), generated)
        self.assertLessEqual(len(generated), MAX_CATALOG_BYTES)

    def test_every_entry_has_distinct_variant_and_citable_conditions(self):
        data = json.loads(CATALOG.read_text(encoding="utf-8"))
        self.assertEqual(data["schema_version"], 1)
        self.assertEqual(date.fromisoformat(data["updated_date"]).isoformat(), data["updated_date"])
        self.assertRegex(data["dataset_version"], r"^\d{4}-\d{2}-\d{2}\.[1-9]\d*$")
        self.assertEqual(data["dataset_version"].split(".")[0], data["updated_date"])
        for word in ("不是", "包装", "冷冻时间只表示品质", "实际购买", "0表示当日"):
            self.assertIn(word, data["disclaimer"])
        entries = data["entries"]
        self.assertGreaterEqual(len(entries), 80)
        self.assertLessEqual(len(entries), 400)
        self.assertEqual(len(entries), len({e["id"] for e in entries}))
        self.assertEqual([e["id"] for e in entries], sorted(e["id"] for e in entries))
        for e in entries:
            self.assertEqual(set(e), {"id","name","aliases","category","storage_method","temperature",
                                     "conditions","min_days","max_days","suggested_days","evidence_url","notes"})
            self.assertRegex(e["id"], r"^[a-z0-9]+(?:-[a-z0-9]+)+$")
            for field in ("name","category","temperature","conditions","notes"):
                self.assertIsInstance(e[field], str)
                self.assertTrue(e[field].strip(), (e["id"], field))
            self.assertIsInstance(e["aliases"], list)
            self.assertTrue(all(isinstance(a,str) and a.strip() for a in e["aliases"]))
            self.assertGreater(len(e["aliases"]),0)
            self.assertEqual(len(set(e["aliases"])),len(e["aliases"]))
            self.assertIn(e["storage_method"], ("refrigerated","frozen","room_temperature"))
            for field in ("min_days","max_days","suggested_days"):
                self.assertIs(type(e[field]),int)
                self.assertTrue(0<=e[field]<=3650,(e["id"],field))
            self.assertLessEqual(e["min_days"],e["max_days"])
            self.assertEqual(e["suggested_days"],e["min_days"])
            url=urlsplit(e["evidence_url"])
            self.assertEqual(url.scheme,"https")
            self.assertFalse(url.username or url.password or url.port)
            self.assertTrue(any(url.hostname==host or url.hostname.endswith("."+host)
                                for host in ("foodsafety.gov","fda.gov","usda.gov","gov.cn")),e["evidence_url"])
            if e["storage_method"]=="frozen":
                self.assertIn("≤-18℃",e["temperature"])
                self.assertIn("仅品质",e["notes"])
                self.assertIn("冷冻开始",e["notes"])
            if e["storage_method"]=="refrigerated":
                self.assertIn("≤4℃",e["temperature"])
            if e["suggested_days"]==0:
                self.assertRegex(e["notes"],"当[日餐天]|当天")

    def test_conservative_high_risk_cases(self):
        by_id={e["id"]:e for e in catalog_source.ENTRIES}
        # Exact source-backed conditions rather than broad category guesses.
        self.assertEqual(by_id["chicken-piece-refrigerated"]["suggested_days"],1)
        self.assertEqual(by_id["ground-pork-refrigerated"]["suggested_days"],1)
        self.assertEqual(by_id["shrimp-refrigerated"]["max_days"],2)
        self.assertEqual(by_id["milk-open-refrigerated"]["suggested_days"],1)
        self.assertEqual(by_id["yogurt-open-refrigerated"]["suggested_days"],1)
        self.assertEqual(by_id["cooked-rice-refrigerated"]["suggested_days"],1)
        self.assertEqual(by_id["egg-cooked-refrigerated"]["suggested_days"],3)
        self.assertEqual(by_id["tofu-fresh-refrigerated"]["suggested_days"],0)
        self.assertEqual(by_id["strawberry-refrigerated"]["suggested_days"],1)
        self.assertEqual(by_id["watermelon-cut-refrigerated"]["suggested_days"],1)
        self.assertIn("已开封",by_id["milk-open-refrigerated"]["name"])
        self.assertIn("从开封",by_id["milk-open-refrigerated"]["notes"])
        self.assertIn("不是干粮保质期",by_id["rice-dry-room"]["notes"])
        self.assertIn("仅品质",by_id["shrimp-frozen"]["notes"])


class CatalogHTTPTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        # Intentionally no private database or directory; public catalog must
        # not create/read it and is independent of family authorization.
        self.db=Path(self.tmp.name)/"nonexistent"/"private.sqlite3"
        self.server=make_server("127.0.0.1",0,create_app(str(self.db)),server_class=Threaded,handler_class=Silent)
        self.thread=threading.Thread(target=self.server.serve_forever,daemon=True)
        self.thread.start()
        self.url="http://127.0.0.1:"+str(self.server.server_port)

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=3)
        self.tmp.cleanup()

    def req(self,path,headers=None,data=None):
        req=Request(self.url+path,headers=headers or {},data=data)
        try: response=urlopen(req,timeout=5)
        except HTTPError as e: response=e
        with response:
            return response.status,response.headers,response.read()

    def test_public_snapshot_exact_bytes_and_etag(self):
        code,headers,body=self.req("/v1/catalog")
        self.assertEqual(code,200)
        self.assertEqual(body,CATALOG.read_bytes())
        self.assertEqual(body,ASSET.read_bytes())
        etag='"'+hashlib.sha256(body).hexdigest()+'"'
        self.assertEqual(headers["ETag"],etag)
        self.assertIn("public",headers["Cache-Control"])
        self.assertEqual(headers["Content-Type"],"application/json; charset=utf-8")
        self.assertEqual(headers["X-Content-Type-Options"],"nosniff")
        # Bearer header does not change the public representation.
        self.assertEqual(self.req("/v1/catalog",{"Authorization":"Bearer invalid"})[2],body)
        for match in (etag,"W/"+etag,"*",'"different", '+etag):
            code,h,data=self.req("/v1/catalog",{"If-None-Match":match})
            self.assertEqual((code,data),(304,b""))
            self.assertEqual(h["ETag"],etag)
        self.assertEqual(self.req("/v1/catalog",{"If-None-Match":'"different"'})[0],200)
        self.assertFalse(self.db.exists())
        self.assertFalse(self.db.parent.exists())

    def test_no_query_or_write(self):
        code,h,data=self.req("/v1/catalog?name=milk")
        self.assertEqual(code,400)
        self.assertEqual(json.loads(data),{"error":"catalog_query_not_allowed"})
        self.assertEqual(h["Cache-Control"],"no-store")
        self.assertNotIn(b"milk",data)
        code,h,data=self.req("/v1/catalog",{"Content-Type":"application/json"},b'{"name":"milk"}')
        self.assertEqual(code,404)
        self.assertEqual(json.loads(data),{"error":"not_found"})
        self.assertFalse(self.db.parent.exists())

    def test_missing_catalog_fails_closed(self):
        with patch("sync_server.load_catalog_payload",return_value=None):
            app=create_app(str(self.db))
        headers=[]
        data=b"".join(app({"PATH_INFO":"/v1/catalog","REQUEST_METHOD":"GET","QUERY_STRING":""},
                          lambda status,h:headers.append((status,h))))
        self.assertEqual(headers[0][0],"503 Service Unavailable")
        self.assertEqual(json.loads(data),{"error":"catalog_unavailable"})
        self.assertFalse(self.db.parent.exists())


if __name__=="__main__":
    unittest.main()
