"""Through-HTTP protocol verification for two or more independent clients."""
import concurrent.futures
import json
import os
import sqlite3
import tempfile
import threading
import unittest
from unittest.mock import patch
from pathlib import Path
from socketserver import ThreadingMixIn
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import uuid4
from wsgiref.simple_server import WSGIRequestHandler, WSGIServer, make_server

from sync_server import (MAX_BODY, backup, create_app, create_family,
                         database, hash_secret, initialize, rotate_owner, list_families)


class Silent(WSGIRequestHandler):
    def log_message(self, *args):
        pass


class Threaded(ThreadingMixIn, WSGIServer):
    daemon_threads = True


def new_id():
    return str(uuid4())


def food(record_id, amount=5, name="牛奶"):
    return dict(uuid=record_id, foodName=name, productionDate="1772946000000",
                foodType="乳制品", shelfLife="30", expirationDate="0",
                amount=amount, tips="保存在冰箱")


class SyncTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.db = str(Path(self.tmp.name) / "db.sqlite3")
        initialize(self.db)
        self.owner = create_family(self.db, "家庭A", "主人A")
        self.other = create_family(self.db, "家庭B", "主人B")
        self.server = make_server("127.0.0.1", 0, create_app(self.db),
                                  server_class=Threaded, handler_class=Silent)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.url = "http://127.0.0.1:" + str(self.server.server_port)

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=3)
        self.tmp.cleanup()

    def req(self, path, token=None, body=None, raw=None, ctype="application/json"):
        payload = raw if raw is not None else (None if body is None else json.dumps(body).encode())
        headers = {}
        if token:
            headers["Authorization"] = "Bearer " + token
        if payload is not None:
            headers["Content-Type"] = ctype
        req = Request(self.url + path, data=payload, headers=headers)
        try:
            response = urlopen(req, timeout=10)
        except HTTPError as e:
            response = e
        with response:
            data = json.load(response)
            self.assertEqual(response.headers.get("Cache-Control"), "no-store")
            return response.status, data

    def join_member(self):
        code, data = self.req("/v1/invites", self.owner["token"], {"ttl_seconds": 600})
        self.assertEqual(code, 201)
        invite = data["invite"]
        code, member = self.req("/v1/join", body={"invite": invite, "name": "成员一"})
        self.assertEqual(code, 201)
        self.assertEqual(self.req("/v1/join", body={"invite": invite, "name": "重复"})[0], 401)
        return member

    def op(self, token, record_id, base, kind="put", record=None, delta=None, op_id=None):
        body = dict(op_id=op_id or new_id(), id=record_id, base_revision=base, kind=kind)
        if record is not None:
            body["food"] = record
        if delta is not None:
            body["delta"] = delta
        return self.req("/v1/operations", token, body)

    def test_two_clients_create_update_pull_and_tombstone(self):
        member = self.join_member()
        owner = self.owner["token"]
        follower = member["token"]
        me = self.req("/v1/me", follower)
        self.assertEqual(me, (200, dict(family_id=self.owner["family_id"], family_name="家庭A",
                                       member_id=member["member_id"], member_name="成员一", role="member")))
        rid = new_id()
        rec = food(rid)
        status, result = self.op(owner, rid, 0, record=rec)
        self.assertEqual(status, 200)
        first = result["change"]
        self.assertEqual(first["revision"], 1)
        self.assertEqual(first["sequence"], 1)
        status, pulled = self.req("/v1/changes?cursor=0&limit=100", follower)
        self.assertEqual(pulled, dict(changes=[first], cursor=1, has_more=False))
        rec["foodName"] = "豆浆"
        status, updated = self.op(follower, rid, 1, record=rec)
        self.assertEqual(status, 200)
        self.assertEqual(updated["change"]["revision"], 2)
        self.assertEqual(self.req("/v1/changes?cursor=1", owner)[1]["changes"], [updated["change"]])
        status, deleted = self.op(owner, rid, 2, kind="delete")
        self.assertEqual(status, 200)
        self.assertTrue(deleted["change"]["deleted"])
        self.assertIsNone(deleted["change"]["food"])
        self.assertEqual(self.req("/v1/changes?cursor=2", follower)[1]["changes"], [deleted["change"]])
        self.assertEqual(self.op(follower, rid, 3, record=rec)[0], 409)
        self.assertEqual(self.op(follower, rid, 0, record=rec)[0], 409)

    def test_family_isolation_and_role_access(self):
        member = self.join_member()
        owner = self.owner["token"]
        follower = member["token"]
        outsider = self.other["token"]
        rid = new_id()
        self.assertEqual(self.op(owner, rid, 0, record=food(rid))[0], 200)
        self.assertEqual(self.req("/v1/changes", outsider)[1]["changes"], [])
        self.assertEqual(self.op(outsider, rid, 1, record=food(rid)), (409, {"error": "conflict", "current": None}))
        self.assertEqual(self.op(outsider, rid, 0, record=food(rid, 2))[0], 200)
        self.assertEqual(self.req("/v1/changes", owner)[1]["changes"][0]["food"]["amount"], 5)
        self.assertEqual(self.req("/v1/changes", outsider)[1]["changes"][0]["food"]["amount"], 2)
        self.assertEqual(self.req("/v1/members", follower)[0], 403)
        self.assertEqual(self.req("/v1/invites", follower, {})[0], 403)
        self.assertEqual(self.req("/v1/members/revoke", outsider, {"member_id": member["member_id"]})[0], 404)
        self.assertEqual(self.req("/v1/members/revoke", owner, {"member_id": self.owner["member_id"]})[0], 403)
        status, listing = self.req("/v1/members", owner)
        self.assertEqual(status, 200)
        self.assertEqual(len(listing["members"]), 2)
        self.assertTrue(all("token" not in r for r in listing["members"]))
        self.assertEqual(self.req("/v1/members/revoke", owner, {"member_id": member["member_id"]}), (200, {"revoked": True}))
        self.assertEqual(self.req("/v1/me", follower)[0], 401)
        self.assertEqual(self.op(follower, rid, 1, record=food(rid))[0], 401)

    def test_idempotency_conflicts_and_atomic_quantity(self):
        member = self.join_member()
        owner = self.owner["token"]
        follower = member["token"]
        rid = new_id()
        oid = new_id()
        put = self.op(owner, rid, 0, record=food(rid, 20), op_id=oid)
        self.assertEqual(put[0], 200)
        self.assertEqual(self.op(owner, rid, 0, record=food(rid, 20), op_id=oid), put)
        self.assertEqual(self.op(owner, rid, 0, record=food(rid, 21), op_id=oid),
                         (409, {"error": "op_id_reused"}))
        self.assertEqual(self.op(follower, rid, 0, record=food(rid, 5))[1]["current"], put[1]["change"])
        # Deliberately submit duplicates and simultaneous consumptions from
        # separate members with stale base revisions.
        ids = [new_id() for _ in range(10)]
        requests = [(owner if i % 2 else follower, o) for i, o in enumerate(ids)] * 2
        with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
            results = list(pool.map(lambda r: self.op(r[0], rid, 1, kind="quantity", delta=-1, op_id=r[1]), requests))
        self.assertTrue(all(status == 200 for status, _ in results))
        self.assertEqual(len({r["change"]["sequence"] for _, r in results}), 10)
        final = self.req("/v1/changes", owner)[1]["changes"][0]
        self.assertEqual(final["food"]["amount"], 10)
        self.assertEqual(final["revision"], 11)
        self.assertEqual(self.op(follower, rid, 1, kind="quantity", delta=-11)[0], 409)
        self.assertEqual(self.req("/v1/changes", owner)[1]["changes"][0], final)
        # Replay returns the original result, not newer state.
        self.assertEqual(self.op(owner, rid, 0, record=food(rid, 20), op_id=oid), put)

    def test_pagination_with_update_during_pull(self):
        owner = self.owner["token"]
        ids = [new_id() for _ in range(4)]
        for rid in ids:
            self.assertEqual(self.op(owner, rid, 0, record=food(rid))[0], 200)
        first = self.req("/v1/changes?cursor=0&limit=2", owner)[1]
        self.assertTrue(first["has_more"])
        self.assertEqual(first["cursor"], 2)
        self.assertEqual(self.op(owner, ids[0], 1, record=food(ids[0], 8))[0], 200)
        second = self.req("/v1/changes?cursor=2&limit=2", owner)[1]
        self.assertTrue(second["has_more"])
        third = self.req("/v1/changes?cursor=" + str(second["cursor"]) + "&limit=2", owner)[1]
        self.assertFalse(third["has_more"])
        self.assertEqual(third["cursor"], 5)
        self.assertEqual(third["changes"][0]["id"], ids[0])
        self.assertEqual(third["changes"][0]["food"]["amount"], 8)
        self.assertEqual(self.req("/v1/changes?cursor=6", owner), (409, {"error": "cursor_ahead"}))

    def test_invite_expiry_and_token_storage(self):
        code, invited = self.req("/v1/invites", self.owner["token"], {})
        self.assertEqual(code, 201)
        with database(self.db) as con:
            digest = con.execute("SELECT token_hash FROM members WHERE id=?", (self.owner["member_id"],)).fetchone()[0]
            self.assertEqual(digest, hash_secret(self.owner["token"]))
            self.assertNotEqual(digest, self.owner["token"])
            con.execute("UPDATE invites SET expires_at=0")
        self.assertEqual(self.req("/v1/join", body={"invite": invited["invite"], "name": "expired"})[0], 401)
        self.assertEqual(self.req("/v1/me", "A" * 43)[0], 401)
        self.assertEqual(self.req("/v1/changes")[0], 401)
        self.assertEqual(self.req("/v1/health"), (200, {"status": "ok", "version": 1}))
        # No token is present in the DB or WAL bytes.
        for p in Path(self.tmp.name).glob("db.sqlite3*"):
            self.assertNotIn(self.owner["token"].encode(), p.read_bytes())

    def test_concurrent_single_use_invite(self):
        owner = self.owner["token"]
        invite = self.req("/v1/invites", owner, {"ttl_seconds": 60})[1]["invite"]
        attempts = [{"invite": invite, "name": f"member {i}"} for i in range(8)]
        with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
            results = list(pool.map(lambda body: self.req("/v1/join", body=body), attempts))
        self.assertEqual([code for code, _ in results].count(201), 1)
        self.assertEqual([code for code, _ in results].count(401), 7)
        self.assertEqual(len(self.req("/v1/members", owner)[1]["members"]), 2)

    def test_admin_owner_rotation(self):
        owner = self.owner["token"]
        member = self.join_member()
        invite = self.req("/v1/invites", owner, {})[1]["invite"]
        rid = new_id()
        accepted = self.op(owner, rid, 0, record=food(rid))[1]["change"]
        families = list_families(self.db)
        self.assertEqual(len(families), 2)
        new = rotate_owner(self.db, self.owner["family_id"])
        self.assertNotEqual(new["token"], owner)
        self.assertEqual(new["member_id"], self.owner["member_id"])
        self.assertEqual(self.req("/v1/me", owner)[0], 401)
        self.assertEqual(self.req("/v1/join", body={"invite": invite, "name": "old"})[0], 401)
        self.assertEqual(self.req("/v1/changes", new["token"])[1]["changes"], [accepted])
        self.assertEqual(self.req("/v1/changes", member["token"])[1]["changes"], [accepted])

    def test_receipt_limit_rolls_back_mutation(self):
        owner = self.owner["token"]
        rid = new_id()
        with patch("sync_server.MAX_RECEIPT_BYTES", 20):
            self.assertEqual(self.op(owner, rid, 0, record=food(rid)), (429, {"error": "receipt_limit"}))
        self.assertEqual(self.req("/v1/changes", owner)[1], dict(changes=[], cursor=0, has_more=False))
        self.assertEqual(self.op(owner, rid, 0, record=food(rid))[0], 200)
        with database(self.db) as con:
            row = con.execute("SELECT sequence,operation_count,receipt_bytes FROM families WHERE id=?",
                              (self.owner["family_id"],)).fetchone()
            self.assertEqual((row["sequence"], row["operation_count"]), (1, 1))
            self.assertGreater(row["receipt_bytes"], 0)

    def test_bad_payload_and_backup(self):
        owner = self.owner["token"]
        rid = new_id()
        self.assertEqual(self.req("/v1/operations", owner, raw=b"{" + b"x" * MAX_BODY)[0], 413)
        self.assertEqual(self.req("/v1/invites", owner, raw=b'{"ttl_seconds":3600,"ttl_seconds":400}')[0], 400)
        self.assertEqual(self.req("/v1/invites", owner, body={}, ctype="text/plain")[0], 415)
        self.assertEqual(self.req("/v1/changes?cursor=-1", owner)[0], 400)
        self.assertEqual(self.req("/v1/changes?limit=101", owner)[0], 400)
        bad = food(rid)
        bad["amount"] = True
        self.assertEqual(self.op(owner, rid, 0, record=bad)[0], 400)
        bad = food(rid)
        bad["uuid"] = new_id()
        self.assertEqual(self.op(owner, rid, 0, record=bad)[0], 400)
        self.assertEqual(self.op(owner, rid, 0, record=food(rid))[0], 200)
        output = str(Path(self.tmp.name) / "backup.sqlite3")
        backup(self.db, output)
        with sqlite3.connect(output) as db:
            self.assertEqual(db.execute("PRAGMA integrity_check").fetchone()[0], "ok")
            self.assertEqual(db.execute("SELECT COUNT(*) FROM food_records").fetchone()[0], 1)
        self.assertEqual(os.stat(output).st_mode & 0o777, 0o600)
        with self.assertRaises(FileExistsError):
            backup(self.db, output)


if __name__ == "__main__":
    unittest.main()
