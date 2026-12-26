"""Smoke-test the actual production WSGI runner over a local TCP socket."""
import json
import os
import socket
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from urllib.request import Request, urlopen
from uuid import uuid4

from sync_server import create_family, initialize


def main():
    here = Path(__file__).resolve().parent
    with tempfile.TemporaryDirectory() as tmp:
        db = str(Path(tmp) / "smoke.sqlite3")
        initialize(db)
        owner = create_family(db, "Synthetic fridge", "Test owner")
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        env = os.environ.copy()
        env["FOODRECORDS_DB"] = db
        proc = subprocess.Popen(
            [sys.executable, "-m", "gunicorn", "-c", "gunicorn.conf.py",
             "--bind", f"127.0.0.1:{port}", "sync_server:application"],
            cwd=here, env=env, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
        )
        base = f"http://127.0.0.1:{port}"

        def request(path, secret=None, body=None):
            headers = {}
            if secret:
                headers["Authorization"] = "Bearer " + secret
            if body is not None:
                headers["Content-Type"] = "application/json"
            req = Request(base + path, data=None if body is None else json.dumps(body).encode(), headers=headers)
            with urlopen(req, timeout=3) as response:
                return json.load(response)

        try:
            for _ in range(50):
                if proc.poll() is not None:
                    raise RuntimeError("Gunicorn exited before ready")
                try:
                    if request("/v1/health") == {"status": "ok", "version": 1}:
                        break
                except OSError:
                    time.sleep(.1)
            else:
                raise RuntimeError("Gunicorn never became healthy")
            catalog = request("/v1/catalog")
            assert catalog["schema_version"] == 1 and catalog["entries"]
            invite = request("/v1/invites", owner["token"], {})["invite"]
            member = request("/v1/join", body={"invite": invite, "name": "Test member"})
            rid = str(uuid4())
            record = {"uuid": rid, "foodName": "Synthetic milk", "foodType": "Dairy",
                      "productionDate": "1772946000000", "shelfLife": "3",
                      "expirationDate": "0", "amount": 2, "tips": ""}
            receipt = request("/v1/operations", owner["token"],
                              {"op_id": str(uuid4()), "id": rid, "base_revision": 0, "kind": "put", "food": record})
            pulled = request("/v1/changes?cursor=0", member["token"])
            assert pulled["changes"] == [receipt["change"]]
            assert pulled["cursor"] == 1 and not pulled["has_more"]
            print("Gunicorn HTTP smoke: health, public catalog, invite, join, put, pull passed.")
        finally:
            if proc.poll() is None:
                proc.terminate()
            _, stderr = proc.communicate(timeout=15)
            if proc.returncode not in (0, -15):
                print(stderr.decode(errors="replace"), file=sys.stderr)


if __name__ == "__main__":
    main()
