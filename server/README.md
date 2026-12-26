# FoodRecords family sync server (v1)

This is an optional local-first, self-hosted service for the Android app.
The app must remain usable without a server. v1 synchronizes food metadata and
quantity, **not photos**. This sync server sends no account or analytics data upstream.
Only explicit owner-controlled invitations allow a device to join a family.
The optional public food reference catalog is documented in [CATALOG.md](CATALOG.md).
This branch is a review candidate; do not expose it publicly until the Android
client and the deployment configuration have both been reviewed and tested.

## HTTP contract

Base URL: a dedicated HTTPS origin (e.g. `https://fridge.example.com`).
The loopback HTTP endpoint is intended solely for the local reverse proxy
and tests. Do not send credentials over public HTTP. Every authenticated call
uses `Authorization: Bearer <token>`; never put tokens or invitations in a URL.
POST bodies are UTF-8 JSON with `Content-Type: application/json`. Response JSON
uses the following snake_case protocol fields:

| Method and path | Request | Success result |
| --- | --- | --- |
| GET /v1/health | public | 200 `{status:"ok",version:1}` |
| GET /v1/catalog | public, no query or token required | 200 fixed UTF-8 catalog snapshot; ETag/304 supported |
| GET /v1/me | token | 200 `{family_id,family_name,member_id,member_name,role}` |
| POST /v1/invites | owner, `{ttl_seconds:3600}` (optional 60–86400) | 201 `{invite,expires_at}` (Unix seconds) |
| POST /v1/join | public, `{invite,name}` | 201 `{token,member_id,family_id}` |
| GET /v1/members | owner | 200 `{members:[{member_id,member_name,role,revoked}]}` |
| POST /v1/members/revoke | owner, `{member_id}` | 200 `{revoked:true}` |
| GET /v1/changes?cursor=0&limit=100 | token, positive limit 1–100 | 200 `{changes:[change],cursor,has_more}` |
| POST /v1/operations | token, operation (below) | 200 `{change}` or 409 conflict |

A `change` object is `{id,revision,sequence,deleted,food}`; `revision` and
`sequence` are non-negative integer counters (first change starts at 1).
When `deleted=true`, `food=null`. Otherwise food matches the existing Room
entity exactly:

```json
{
  "uuid":"00000000-0000-4000-8000-000000000001",
  "foodName":"牛奶",
  "productionDate":"1772946000000",
  "foodType":"乳制品",
  "shelfLife":"7",
  "expirationDate":"0",
  "amount":2,
  "tips":""
}
```

IDs are canonical lowercase UUIDs. Production/expiration dates are non-negative
decimal timestamp strings in milliseconds; zero is the existing app sentinel.
Shelf-life is decimal days (up to six digits), or empty only if an explicit
expiration date exists. Amount is an integer from 0 through 2,147,483,647.
Name/category ≤200 characters, tips ≤4000; member/family names ≤100.

### The three operation kinds

```json
{"op_id":"a0000000-0000-4000-8000-000000000001","id":"00000000-0000-4000-8000-000000000001","base_revision":0,"kind":"put","food":{"uuid":"00000000-0000-4000-8000-000000000001","foodName":"牛奶","productionDate":"1772946000000","foodType":"乳制品","shelfLife":"7","expirationDate":"0","amount":2,"tips":""}}
```

- `put`: create when base revision is 0 and the ID is unused, or replace
  current food metadata when base revision exactly matches. A put is never
  permitted to resurrect a tombstone; re-adding food requires a fresh UUID.
- `delete`: omit food/delta and send the current revision.
- `quantity`: omit food, send a nonzero integer `delta`. This is an atomic
  adjustment on the current **live** record (a stale base revision is accepted
  for this commutative operation only). It cannot make amount negative or larger
  than the Android Int bound.
- All operations require stable UUID `op_id`. Store in a local durable journal
  **before** sending. A replay of the exact canonical operation by the same
  authenticated member returns its original accepted change or conflict, never
  repeats the mutation. Reusing an operation ID with a different request returns
  `409 {error:"op_id_reused"}`.
- A stale put/delete or invalid quantity adjustment returns
  `409 {error:"conflict",current:change|null}`. Resolve conflicts explicitly and
  send a *new* operation ID; never automatically overwrite remote data.
- The per-family sequence is monotonic. Pull latest records ordered by sequence;
  store the returned cursor only after applying the entire page in a local
  transaction. Continue while `has_more=true`. Since a changed record moves to a
  newer sequence, a record updated during pagination will be returned again as
  needed. Applying its newer revision supersedes prior changes. The server
  retains tombstones. Cursor 0 replays the full current snapshot.
- Invitations are single-use and expire. If a successful join response is lost,
  a second join with the same invitation is rejected; the owner must issue a
  fresh invitation. Do not silently generate new credentials or reuse the invite.
- Revocation takes effect on the next request. Owner cannot revoke themselves
  remotely; a local server administrator can rotate their owner token.

Errors: `401 invalid_token/invalid_invite`, `403 owner_required/cannot_revoke_owner`,
`404 not_found`, `400` malformed fields, `413` oversized body, `415` wrong
content-type, `409 cursor_ahead` (do not blindly reset cursor without checking
local unsynced operations), `429` quota reached, and `503` transient database
unavailability. Network/transient errors retry with the same operation ID.
Responses are never cached.

## Resource/safety model

One SQLite database, WAL + FULL synchronous commits, one low-memory WSGI worker
with four threads. All authorization and mutation are in the same DB transaction;
per-family isolation is enforced in SQL. Tokens and invitations contain 256 bits
of randomness and only SHA-256 digests are persisted. There is no anonymous family
creation, arbitrary file upload, remote shell, public account lookup or analytics
endpoint. Token possession is authority; protect the phone's credential storage
and keep HTTPS valid. Auth headers and request bodies must never be logged.
No plaintext secrets in source or service config.

Limits per family: 5,000 record IDs including permanent tombstones; 50,000
operation receipts, capped further at 128 MiB of response bytes; 100 total member
IDs including revoked members (bounded historical state), 50 outstanding invites.
At limit, the app must surface the error. No automatic deletion of receipts or
tombstones, since that would make offline replay unsafe. For heavily used servers,
plan a protocol-compatible compaction/epoch migration before raising these limits.
The server administrator controls the number of families. Review disk usage
and backups; SQLite WAL may grow during a long reader. Bound request size
to 64 KiB at both proxy and application, and limit unauthenticated requests at
the proxy when available. A dedicated origin receives only this service's traffic.

## Local verification

```bash
cd server
python3 catalog_source.py --check
python3 -m unittest -v test_sync_server test_catalog
# With Python 3.10+:
python3 -m venv .venv
.venv/bin/python -m pip install --require-hashes --only-binary=:all: -r requirements.txt
.venv/bin/python test_gunicorn.py
```

Protocol tests use independent HTTP clients over loopback, including concurrent
quantity edits and invite races, exact replay, conflict handling, tombstone
non-resurrection, family isolation, revoked/expired credentials, owner rotation,
pagination, quota rollback and a verified SQLite backup. The smoke test exercises
the production Gunicorn runner, not the development HTTP server.
None of these commands deploys to an external machine.

## Deployment preparation (manual, separate service)

Confirm free RAM, disk, port 18765, OS support, DNS and certificate first. Do not
reuse or modify another application's database/containers/site. A valid, distinct
HTTPS hostname is a prerequisite for production. Debian 11 usually supplies Python
3.9; the pinned runner requires Python 3.10+ (prefer 3.12). **Do not replace the
system Python**; use a supported isolated runtime or the Docker alternative.
Only use the files from a verified commit after reviewing dependencies.

### Option A: systemd and isolated Python 3.12+ installed separately

If `/opt/foodrecords-sync`, `/var/lib/foodrecords-sync`, the service name,
or the unprivileged user is already in use, stop and inspect before proceeding.
Create an unprivileged system user/group named `foodrecords-sync` and dedicated
directories, then copy this server's source, `food_catalog_v1.json` and config into the new code directory
owned by root (not writable by the service user). Create the venv in that directory
using the supported interpreter, installing only the verified wheel from
`requirements.txt`.

Install `foodrecords-sync.service` at
`/etc/systemd/system/foodrecords-sync.service`, reload systemd, start and check
the **new** service. It creates a private state directory with mode 0700, DB
mode 0600, and uses explicit loopback port 18765. RAM budget 128 MiB, one worker,
32-task limit. Before exposing it, check:
`curl --fail http://127.0.0.1:18765/v1/health`.
Verify `ss -lnt` shows **127.0.0.1:18765**, not 0.0.0.0.

### Option B: existing Docker with a dedicated image/container

If the host only has Python 3.9 and Docker is available, build the included
Dockerfile from the reviewed source directory (the base image is Python 3.12
on Debian bookworm; for production record its resolved immutable digest).
Use a new dedicated bind mount owned by container uid/gid 18765 with mode 0700.
After confirming the directory and names are unused, example:

```bash
docker build -t foodrecords-sync:review .
# NEW directory only; never chmod/chown an existing service's data
install -d -m 0700 -o 18765 -g 18765 /var/lib/foodrecords-sync
docker run -d --name foodrecords-sync --restart unless-stopped \
  --memory=128m --cpus=.5 --pids-limit=32 --read-only \
  --tmpfs /tmp:rw,noexec,nosuid,size=16m --cap-drop ALL \
  --security-opt no-new-privileges \
  -v /var/lib/foodrecords-sync:/var/lib/foodrecords-sync \
  -p 127.0.0.1:18765:18765 foodrecords-sync:review
curl --fail http://127.0.0.1:18765/v1/health
```

Do not publish the internal port on all interfaces or open firewall access.
Configure a **new** site in the existing reverse proxy with valid TLS, and
use `nginx-location.conf.example` as a starting point. Review the generated
config and run `nginx -t` before reloading. Public HTTP should redirect to HTTPS;
test the real TLS endpoint and two synthetic clients before enabling family sync.
Do not claim physical-device testing based on server tests.

### Family owner credentials

No automatic credentials are printed when the service starts. Locally create the
first family (run as service user, after startup, not root) using the installed
Python interpreter. Its JSON output includes a private owner token; pass it only
to the owner via a secure input, **not** GitHub, public logs, or shared chat,
and do not paste the credential into shell command history.

```bash
# systemd installation
sudo -u foodrecords-sync /opt/foodrecords-sync/.venv/bin/python \
  /opt/foodrecords-sync/sync_server.py create-family --name "家庭冰箱" --owner "主人"
# Docker installation:
docker exec foodrecords-sync python sync_server.py create-family --name "家庭冰箱" --owner "主人"
```

For owner recovery, run `list-families`, then `rotate-owner --family-id <id>`
as the service user locally. Only the old owner token and their invitations are
invalidated; other members and all food data remain. If an old owner token may
have been stolen, inspect members and revoke unfamiliar ones after rotation.

## Backups and rollback

Use the online SQLite backup API, never copy only the main DB while WAL writes are
active. As the service user create a timestamped backup in a private directory
and verify the backup command says `Backup OK.` (the command runs an integrity
check). Use protected, encrypted off-host retention periodically. Backup DBs
contain family metadata and token hashes; treat them as sensitive.

```bash
# Example for systemd, choose a fresh path beneath the private state directory.
sudo -u foodrecords-sync /opt/foodrecords-sync/.venv/bin/python \
  /opt/foodrecords-sync/sync_server.py backup --output /var/lib/foodrecords-sync/backup-YYYYMMDD.sqlite3
# Docker:
docker exec foodrecords-sync python sync_server.py backup --output /var/lib/foodrecords-sync/backup-YYYYMMDD.sqlite3
```

To restore, stop only FoodRecords sync, make a separate verified backup of the
current state first, preserve original DB/WAL/SHM together in a timestamped private
directory, install the verified backup as a fresh DB with correct owner and
permissions (no stale journal sidecars), then restart. Restoring an older
database can make client cursors ahead of the server; do not silently reset clients
or overwrite their pending local edits. Require supervised reconciliation and
if needed a new family from a verified local export. For rollback, stop/disable
only this new service and remove its dedicated reverse-proxy site configuration
after verifying the intended deletion. Never delete user inventory or unrelated
services; retain state and backups.
