"""FoodRecords optional local-first family sync service (protocol v1).

No third-party runtime dependencies other than a production WSGI runner.
SQL access always scopes by authenticated family; bearer tokens are hashed.
"""
from __future__ import annotations

import argparse
import contextlib
import hashlib
import json
import os
import re
import secrets
import sqlite3
import sys
import time
from pathlib import Path
from urllib.parse import parse_qs
from uuid import UUID, uuid4

MAX_BODY = 64 * 1024
MAX_RECORDS = 5000
MAX_OPERATIONS = 50000  # includes accepted and rejected operations, never silently pruned
MAX_RECEIPT_BYTES = 128 * 1024 * 1024
MAX_MEMBERS = 100
MAX_INVITES = 50
MAX_AMOUNT = 2147483647
TOKEN_RE = re.compile(r"[A-Za-z0-9_-]{43}\Z")
TS_RE = re.compile(r"(0|[1-9][0-9]{0,12})\Z")
STATUSES = {
    200: "OK", 201: "Created", 400: "Bad Request", 401: "Unauthorized",
    403: "Forbidden", 404: "Not Found", 409: "Conflict",
    413: "Payload Too Large", 415: "Unsupported Media Type",
    429: "Too Many Requests", 500: "Internal Server Error", 503: "Service Unavailable",
}

SCHEMA = """
CREATE TABLE IF NOT EXISTS families (
    id TEXT PRIMARY KEY, name TEXT NOT NULL,
    sequence INTEGER NOT NULL DEFAULT 0,
    operation_count INTEGER NOT NULL DEFAULT 0, receipt_bytes INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS members (
    id TEXT PRIMARY KEY, family_id TEXT NOT NULL REFERENCES families(id),
    name TEXT NOT NULL, role TEXT NOT NULL CHECK(role IN ('owner','member')),
    token_hash TEXT NOT NULL UNIQUE, revoked INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS members_family ON members(family_id);
CREATE TABLE IF NOT EXISTS invites (
    token_hash TEXT PRIMARY KEY, family_id TEXT NOT NULL REFERENCES families(id),
    created_by TEXT NOT NULL REFERENCES members(id), expires_at INTEGER NOT NULL,
    used_at INTEGER
);
CREATE INDEX IF NOT EXISTS invites_family ON invites(family_id);
CREATE TABLE IF NOT EXISTS food_records (
    family_id TEXT NOT NULL REFERENCES families(id), id TEXT NOT NULL,
    revision INTEGER NOT NULL, sequence INTEGER NOT NULL, deleted INTEGER NOT NULL,
    food TEXT,
    PRIMARY KEY(family_id,id),
    UNIQUE(family_id,sequence)
);
CREATE TABLE IF NOT EXISTS operations (
    family_id TEXT NOT NULL REFERENCES families(id), member_id TEXT NOT NULL REFERENCES members(id),
    op_id TEXT NOT NULL, request_hash TEXT NOT NULL, status INTEGER NOT NULL,
    response TEXT NOT NULL,
    PRIMARY KEY(family_id,member_id,op_id)
);
CREATE INDEX IF NOT EXISTS operations_family ON operations(family_id);
"""


def dumps(value):
    return json.dumps(value, ensure_ascii=True, sort_keys=True, separators=(",", ":"), allow_nan=False)


def hash_secret(value):
    return hashlib.sha256(value.encode("ascii")).hexdigest()


def token():
    return secrets.token_urlsafe(32)


class APIError(Exception):
    def __init__(self, status, error, **details):
        self.status = status
        self.body = {"error": error, **details}


def reject(status, error, **details):
    raise APIError(status, error, **details)


def require_fields(data, required, optional=()):
    if not isinstance(data, dict) or not set(required) <= data.keys() or data.keys() - set(required) - set(optional):
        reject(400, "invalid_fields")


def clean_text(value, limit, *, nonempty=False):
    if not isinstance(value, str) or len(value) > limit or "\x00" in value:
        reject(400, "invalid_text")
    if nonempty and not value.strip():
        reject(400, "invalid_text")
    # Unpaired UTF-16 surrogates are invalid UTF-8 on Android and in SQLite.
    try:
        value.encode("utf-8")
    except UnicodeError:
        reject(400, "invalid_text")
    return value


def integer(value, low, high):
    if type(value) is not int or not low <= value <= high:
        reject(400, "invalid_integer")
    return value


def uuid_text(value):
    if not isinstance(value, str) or len(value) != 36:
        reject(400, "invalid_id")
    try:
        parsed = UUID(value)
    except (ValueError, AttributeError):
        reject(400, "invalid_id")
    if str(parsed) != value:
        reject(400, "invalid_id")
    return value


def validate_food(food, record_id):
    require_fields(food, ("uuid", "foodName", "productionDate", "foodType", "shelfLife",
                          "expirationDate", "amount", "tips"))
    if food["uuid"] != record_id:
        reject(400, "id_mismatch")
    normalized = {
        "uuid": uuid_text(food["uuid"]),
        "foodName": clean_text(food["foodName"], 200, nonempty=True),
        "productionDate": clean_text(food["productionDate"], 13),
        "foodType": clean_text(food["foodType"], 200),
        "shelfLife": clean_text(food["shelfLife"], 6),
        "expirationDate": clean_text(food["expirationDate"], 13),
        "amount": integer(food["amount"], 0, MAX_AMOUNT),
        "tips": clean_text(food["tips"], 4000),
    }
    # Dates and shelf-life are persisted as decimal strings in FoodInfo.
    for field in ("productionDate", "expirationDate"):
        if not TS_RE.fullmatch(normalized[field]):
            reject(400, "invalid_date")
    if not re.fullmatch(r"[0-9]{0,6}", normalized["shelfLife"]):
        reject(400, "invalid_shelf_life")
    if normalized["expirationDate"] == "0" and not normalized["shelfLife"]:
        reject(400, "invalid_shelf_life")
    return normalized


def change(row):
    if row is None:
        return None
    return {"id": row["id"], "revision": row["revision"], "sequence": row["sequence"],
            "deleted": bool(row["deleted"]), "food": json.loads(row["food"]) if row["food"] is not None else None}


@contextlib.contextmanager
def database(path):
    con = sqlite3.connect(path, timeout=10, isolation_level=None)
    con.row_factory = sqlite3.Row
    try:
        con.execute("PRAGMA foreign_keys = ON")
        con.execute("PRAGMA busy_timeout = 10000")
        con.execute("PRAGMA synchronous = FULL")
        yield con
    finally:
        con.close()


@contextlib.contextmanager
def transaction(con, *, write=False):
    con.execute("BEGIN IMMEDIATE" if write else "BEGIN")
    try:
        yield
    except BaseException:
        con.rollback()
        raise
    else:
        con.commit()


def initialize(path):
    target = Path(path)
    target.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    # Create with restrictive permissions before SQLite writes any data.
    fd = os.open(str(target), os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600)
    os.close(fd)
    if target.stat().st_mode & 0o077:
        raise RuntimeError("database permissions must not allow group or other users")
    with database(str(target)) as con:
        con.execute("PRAGMA journal_mode = WAL")
        con.executescript(SCHEMA)


def add_member(con, family_id, name, role):
    secret = token()
    member_id = str(uuid4())
    con.execute("INSERT INTO members(id,family_id,name,role,token_hash,created_at) VALUES(?,?,?,?,?,?)",
                (member_id, family_id, name, role, hash_secret(secret), int(time.time())))
    return {"token": secret, "member_id": member_id, "family_id": family_id}


def create_family(path, family_name, owner_name):
    family_name = clean_text(family_name, 100, nonempty=True)
    owner_name = clean_text(owner_name, 100, nonempty=True)
    with database(path) as con, transaction(con, write=True):
        family_id = str(uuid4())
        con.execute("INSERT INTO families(id,name) VALUES(?,?)", (family_id, family_name))
        return add_member(con, family_id, owner_name, "owner")


def rotate_owner(path, family_id):
    """Local administrator recovery: invalidate the old owner token and invites."""
    family_id = uuid_text(family_id)
    with database(path) as con, transaction(con, write=True):
        row = con.execute("SELECT id FROM members WHERE family_id=? AND role='owner'", (family_id,)).fetchone()
        if row is None:
            reject(404, "not_found")
        secret = token()
        member_id = row["id"]
        con.execute("UPDATE members SET token_hash=?,revoked=0 WHERE id=? AND family_id=?",
                    (hash_secret(secret), member_id, family_id))
        con.execute("DELETE FROM invites WHERE family_id=? AND created_by=?", (family_id, member_id))
        return {"token": secret, "member_id": member_id, "family_id": family_id}


def list_families(path):
    with database(path) as con:
        return [dict(row) for row in con.execute("SELECT id AS family_id,name AS family_name FROM families ORDER BY name,id")]


def authenticate(con, env):
    header = env.get("HTTP_AUTHORIZATION", "")
    if not header.startswith("Bearer "):
        reject(401, "invalid_token")
    secret = header[7:]
    if not TOKEN_RE.fullmatch(secret):
        reject(401, "invalid_token")
    member = con.execute(
        "SELECT m.id AS member_id, m.family_id, m.name AS member_name, m.role, f.name AS family_name "
        "FROM members m JOIN families f ON f.id=m.family_id WHERE m.token_hash=? AND m.revoked=0",
        (hash_secret(secret),)).fetchone()
    if member is None:
        reject(401, "invalid_token")
    return dict(member)


def owner(member):
    if member["role"] != "owner":
        reject(403, "owner_required")


def parse_body(env):
    if env.get("CONTENT_TYPE", "").partition(";")[0].strip().lower() != "application/json":
        reject(415, "json_required")
    raw_len = env.get("CONTENT_LENGTH", "")
    if not raw_len.isascii() or not raw_len.isdigit() or len(raw_len) > 8:
        reject(400, "invalid_content_length")
    length = int(raw_len)
    if not 0 < length <= MAX_BODY:
        reject(413 if length > MAX_BODY else 400, "body_too_large" if length > MAX_BODY else "empty_body")
    body = env["wsgi.input"].read(length)
    if len(body) != length:
        reject(400, "truncated_body")

    def unique_pairs(pairs):
        out = {}
        for k, v in pairs:
            if k in out:
                reject(400, "duplicate_field")
            out[k] = v
        return out

    def bad_constant(_):
        reject(400, "invalid_json")

    try:
        data = json.loads(body.decode("utf-8"), object_pairs_hook=unique_pairs, parse_constant=bad_constant)
    except (ValueError, UnicodeError, RecursionError):
        reject(400, "invalid_json")
    if not isinstance(data, dict):
        reject(400, "invalid_json")
    return data


def handle_invite(con, member, data):
    owner(member)
    require_fields(data, (), ("ttl_seconds",))
    ttl = integer(data.get("ttl_seconds", 3600), 60, 86400)
    now = int(time.time())
    family = member["family_id"]
    con.execute("DELETE FROM invites WHERE family_id=? AND (expires_at<=? OR used_at IS NOT NULL)",
                (family, now))
    count = con.execute("SELECT COUNT(*) FROM invites WHERE family_id=?", (family,)).fetchone()[0]
    if count >= MAX_INVITES:
        reject(429, "invite_limit")
    secret = token()
    con.execute("INSERT INTO invites(token_hash,family_id,created_by,expires_at) VALUES(?,?,?,?)",
                (hash_secret(secret), family, member["member_id"], now + ttl))
    return 201, {"invite": secret, "expires_at": now + ttl}


def join(con, data):
    require_fields(data, ("invite", "name"))
    name = clean_text(data["name"], 100, nonempty=True)
    invite = data["invite"]
    if not isinstance(invite, str) or not TOKEN_RE.fullmatch(invite):
        reject(401, "invalid_invite")
    digest = hash_secret(invite)
    now = int(time.time())
    record = con.execute("SELECT i.family_id FROM invites i JOIN members m ON m.id=i.created_by "
                         "WHERE i.token_hash=? AND i.used_at IS NULL AND i.expires_at>? AND m.revoked=0",
                         (digest, now)).fetchone()
    if record is None:
        reject(401, "invalid_invite")
    family = record["family_id"]
    if con.execute("SELECT COUNT(*) FROM members WHERE family_id=?", (family,)).fetchone()[0] >= MAX_MEMBERS:
        reject(429, "member_limit")
    con.execute("UPDATE invites SET used_at=? WHERE token_hash=?", (now, digest))
    return 201, add_member(con, family, name, "member")


def list_changes(con, member, query):
    try:
        params = parse_qs(query, keep_blank_values=True, max_num_fields=2)
    except ValueError:
        reject(400, "invalid_query")
    if params.keys() - {"cursor", "limit"} or any(len(v) != 1 for v in params.values()):
        reject(400, "invalid_query")
    cursor_str = params.get("cursor", ["0"])[0]
    limit_str = params.get("limit", ["100"])[0]
    if not re.fullmatch(r"[0-9]{1,19}", cursor_str) or not re.fullmatch(r"[0-9]{1,3}", limit_str):
        reject(400, "invalid_query")
    cursor = integer(int(cursor_str), 0, 2**63 - 1)
    limit = integer(int(limit_str), 1, 100)
    family = member["family_id"]
    current = con.execute("SELECT sequence FROM families WHERE id=?", (family,)).fetchone()[0]
    if cursor > current:
        reject(409, "cursor_ahead")
    # Latest state per record (including tombstones) is sufficient: every mutation
    # moves a record to a newer sequence. A later-page update cannot be skipped.
    rows = con.execute(
        "SELECT id,revision,sequence,deleted,food FROM food_records "
        "WHERE family_id=? AND sequence>? ORDER BY sequence LIMIT ?",
        (family, cursor, limit + 1)).fetchall()
    page = rows[:limit]
    more = len(rows) > limit
    next_cursor = page[-1]["sequence"] if more else current
    return 200, {"changes": [change(row) for row in page], "cursor": next_cursor, "has_more": more}


def apply_operation(con, member, data):
    require_fields(data, ("op_id", "id", "base_revision", "kind"), ("food", "delta"))
    op_id = uuid_text(data["op_id"])
    record_id = uuid_text(data["id"])
    base = integer(data["base_revision"], 0, 2**63 - 1)
    kind = data["kind"]
    if kind not in ("put", "delete", "quantity"):
        reject(400, "invalid_operation")
    normalized = {"op_id": op_id, "id": record_id, "base_revision": base, "kind": kind}
    if kind == "put":
        if "food" not in data or "delta" in data:
            reject(400, "invalid_fields")
        normalized["food"] = validate_food(data["food"], record_id)
    elif kind == "quantity":
        if "delta" not in data or "food" in data:
            reject(400, "invalid_fields")
        normalized["delta"] = integer(data["delta"], -MAX_AMOUNT, MAX_AMOUNT)
        if not normalized["delta"]:
            reject(400, "invalid_delta")
    elif "food" in data or "delta" in data:
        reject(400, "invalid_fields")

    family = member["family_id"]
    member_id = member["member_id"]
    request_hash = hashlib.sha256(dumps(normalized).encode("ascii")).hexdigest()
    earlier = con.execute("SELECT request_hash,status,response FROM operations WHERE family_id=? AND member_id=? AND op_id=?",
                          (family, member_id, op_id)).fetchone()
    if earlier is not None:
        if earlier["request_hash"] != request_hash:
            reject(409, "op_id_reused")
        return earlier["status"], json.loads(earlier["response"])
    budget = con.execute("SELECT operation_count,receipt_bytes FROM families WHERE id=?", (family,)).fetchone()
    if budget["operation_count"] >= MAX_OPERATIONS:
        reject(429, "operation_limit")

    def remember(status, response):
        encoded = dumps(response)
        size = len(encoded.encode("ascii"))
        if budget["receipt_bytes"] + size > MAX_RECEIPT_BYTES:
            # Rejection rolls back any record or sequence mutation above.
            reject(429, "receipt_limit")
        con.execute("INSERT INTO operations(family_id,member_id,op_id,request_hash,status,response) VALUES(?,?,?,?,?,?)",
                    (family, member_id, op_id, request_hash, status, encoded))
        con.execute("UPDATE families SET operation_count=operation_count+1,receipt_bytes=receipt_bytes+? WHERE id=?",
                    (size, family))
        return status, response

    old = con.execute("SELECT id,revision,sequence,deleted,food FROM food_records WHERE family_id=? AND id=?",
                      (family, record_id)).fetchone()
    current = change(old)
    rev = current["revision"] if current is not None else 0

    def conflict():
        return remember(409, {"error": "conflict", "current": current})

    if kind == "quantity":
        if current is None or current["deleted"]:
            return conflict()
        food = dict(current["food"])
        amount = food["amount"] + normalized["delta"]
        if not 0 <= amount <= MAX_AMOUNT:
            return conflict()
        food["amount"] = amount
        deleted = False
    else:
        if base != rev:
            return conflict()
        # A tombstone can never be reused; restoring an item requires a new ID.
        if current is not None and current["deleted"]:
            return conflict()
        if kind == "delete":
            if current is None:
                return conflict()
            deleted, food = True, None
        else:
            deleted, food = False, normalized["food"]
            if current is None and con.execute("SELECT COUNT(*) FROM food_records WHERE family_id=?", (family,)).fetchone()[0] >= MAX_RECORDS:
                reject(429, "record_limit")
    sequence = con.execute("SELECT sequence FROM families WHERE id=?", (family,)).fetchone()[0] + 1
    con.execute("UPDATE families SET sequence=? WHERE id=?", (sequence, family))
    con.execute(
        "INSERT INTO food_records(family_id,id,revision,sequence,deleted,food) VALUES(?,?,?,?,?,?) "
        "ON CONFLICT(family_id,id) DO UPDATE SET revision=excluded.revision,sequence=excluded.sequence,deleted=excluded.deleted,food=excluded.food",
        (family, record_id, rev + 1, sequence, int(deleted), None if food is None else dumps(food)))
    return remember(200, {"change": {"id": record_id, "revision": rev + 1, "sequence": sequence,
                                     "deleted": deleted, "food": food}})


def dispatch(con, env):
    method = env.get("REQUEST_METHOD")
    path = env.get("PATH_INFO")
    if path == "/v1/health" and method == "GET":
        con.execute("SELECT 1 FROM families LIMIT 1").fetchone()
        return 200, {"status": "ok", "version": 1}
    routes = {"/v1/me": "GET", "/v1/invites": "POST", "/v1/join": "POST",
              "/v1/members": "GET", "/v1/members/revoke": "POST",
              "/v1/changes": "GET", "/v1/operations": "POST"}
    if routes.get(path) != method:
        reject(404, "not_found")
    data = parse_body(env) if method == "POST" else None
    # Authenticate and execute within one serialized write transaction where
    # applicable, so revocation cannot race with a member's mutation.
    with transaction(con, write=method == "POST"):
        if path == "/v1/join":
            return join(con, data)
        member = authenticate(con, env)
        family = member["family_id"]
        if path == "/v1/me":
            return 200, member
        if path == "/v1/invites":
            return handle_invite(con, member, data)
        if path == "/v1/members":
            owner(member)
            rows = con.execute("SELECT id AS member_id,name AS member_name,role,revoked FROM members WHERE family_id=? ORDER BY created_at,id",
                               (family,)).fetchall()
            result = [dict(r) for r in rows]
            for r in result:
                r["revoked"] = bool(r["revoked"])
            return 200, {"members": result}
        if path == "/v1/members/revoke":
            owner(member)
            require_fields(data, ("member_id",))
            member_id = uuid_text(data["member_id"])
            row = con.execute("SELECT role FROM members WHERE id=? AND family_id=?", (member_id, family)).fetchone()
            if row is None:
                reject(404, "not_found")
            if row["role"] == "owner":
                reject(403, "cannot_revoke_owner")
            con.execute("UPDATE members SET revoked=1 WHERE id=? AND family_id=?", (member_id, family))
            return 200, {"revoked": True}
        if path == "/v1/changes":
            return list_changes(con, member, env.get("QUERY_STRING", ""))
        if path == "/v1/operations":
            return apply_operation(con, member, data)
    reject(404, "not_found")


MAX_CATALOG_BYTES = 256 * 1024


def load_catalog_payload():
    """Read the reviewed static catalog once, independently of private SQLite."""
    try:
        with Path(__file__).with_name("food_catalog_v1.json").open("rb") as source:
            payload = source.read(MAX_CATALOG_BYTES + 1)
        if not 1 <= len(payload) <= MAX_CATALOG_BYTES:
            return None
        doc = json.loads(payload.decode("utf-8"))
        if (not isinstance(doc, dict) or doc.get("schema_version") != 1
                or not isinstance(doc.get("dataset_version"), str)
                or not isinstance(doc.get("entries"), list) or not doc["entries"]):
            return None
        return payload
    except (OSError, UnicodeError, ValueError, RecursionError):
        return None


def create_app(db_path):
    catalog = load_catalog_payload()
    catalog_etag = ('"' + hashlib.sha256(catalog).hexdigest() + '"') if catalog is not None else None

    def app(env, start_response):
        # The catalog is fixed, public, read-only and ignores any bearer token.
        # It never accesses inventory, joins a family, logs inputs, or requires a
        # working private database for a valid catalog read.
        if env.get("PATH_INFO") == "/v1/catalog":
            if env.get("REQUEST_METHOD") != "GET":
                status, response = 404, {"error": "not_found"}
            elif env.get("QUERY_STRING"):
                status, response = 400, {"error": "catalog_query_not_allowed"}
            elif catalog is None:
                status, response = 503, {"error": "catalog_unavailable"}
            else:
                headers = [("Cache-Control", "public, max-age=86400"),
                           ("ETag", catalog_etag), ("X-Content-Type-Options", "nosniff")]
                conditional = env.get("HTTP_IF_NONE_MATCH", "")
                if len(conditional) <= 1024 and any(
                        x.strip() in ("*", catalog_etag, "W/" + catalog_etag)
                        for x in conditional.split(",")):
                    start_response("304 Not Modified", headers)
                    return []
                headers.extend([("Content-Type", "application/json; charset=utf-8"),
                                ("Content-Length", str(len(catalog)))])
                start_response("200 OK", headers)
                return [catalog]
            payload = dumps(response).encode("utf-8")
            start_response(f"{status} {STATUSES[status]}", [
                ("Content-Type", "application/json; charset=utf-8"),
                ("Content-Length", str(len(payload))), ("Cache-Control", "no-store"),
                ("X-Content-Type-Options", "nosniff")])
            return [payload]
        try:
            with database(db_path) as con:
                status, response = dispatch(con, env)
        except APIError as exc:
            status, response = exc.status, exc.body
        except sqlite3.OperationalError:
            # No SQL, paths, tokens or submitted food data in errors/logs.
            status, response = 503, {"error": "database_unavailable"}
        except Exception:
            status, response = 500, {"error": "internal_error"}
        payload = dumps(response).encode("utf-8")
        headers = [("Content-Type", "application/json; charset=utf-8"),
                   ("Content-Length", str(len(payload))), ("Cache-Control", "no-store"),
                   ("X-Content-Type-Options", "nosniff")]
        if status == 401:
            headers.append(("WWW-Authenticate", 'Bearer realm="FoodRecords"'))
        start_response(f"{status} {STATUSES[status]}", headers)
        return [payload]
    return app


DB_PATH = os.environ.get("FOODRECORDS_DB", "/var/lib/foodrecords-sync/foodrecords.sqlite3")
application = create_app(DB_PATH)


def backup(path, destination):
    target = Path(destination)
    target.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    fd = os.open(str(target), os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    os.close(fd)
    try:
        with database(path) as source, contextlib.closing(sqlite3.connect(str(target))) as dest:
            source.backup(dest)
            if dest.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
                raise RuntimeError("backup verification failed")
    except Exception:
        target.unlink(missing_ok=True)
        raise


def main():
    parser = argparse.ArgumentParser(description="FoodRecords sync service administration")
    parser.add_argument("--db", default=DB_PATH)
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("init")
    family = sub.add_parser("create-family")
    family.add_argument("--name", required=True)
    family.add_argument("--owner", required=True)
    recover = sub.add_parser("rotate-owner")
    recover.add_argument("--family-id", required=True)
    sub.add_parser("list-families")
    copy = sub.add_parser("backup")
    copy.add_argument("--output", required=True)
    args = parser.parse_args()
    os.umask(0o077)
    try:
        if args.command == "init":
            initialize(args.db)
            print("Initialized.")
        elif args.command == "create-family":
            initialize(args.db)
            print(dumps(create_family(args.db, args.name, args.owner)))
        else:
            if not Path(args.db).is_file():
                raise RuntimeError("database does not exist")
            if args.command == "rotate-owner":
                print(dumps(rotate_owner(args.db, args.family_id)))
            elif args.command == "list-families":
                print(dumps(list_families(args.db)))
            else:
                backup(args.db, args.output)
                print("Backup OK.")
    except APIError as exc:
        print(exc.body["error"], file=sys.stderr)
        return 1
    except (OSError, RuntimeError, sqlite3.Error):
        print("Database operation failed; check file ownership and permissions.", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
