#!/usr/bin/env python3
"""Seed isolated local S3 fixtures with explicitly synthetic access history. Never deletes objects."""
import datetime as dt
import hashlib
import hmac
import json
import os
from pathlib import Path
import urllib.parse
import urllib.request
import urllib.error
import uuid

def main():
    endpoint = os.environ.get("DEMO_S3_ENDPOINT", "http://localhost:9100")
    access = os.environ.get("DEMO_S3_ACCESS_KEY", "minioadmin")
    secret = os.environ.get("DEMO_S3_SECRET_KEY", "minioadmin")
    host = urllib.parse.urlsplit(endpoint).netloc
    now = dt.datetime.now(dt.timezone.utc).replace(microsecond=0)
    iso = lambda value: value.isoformat().replace("+00:00", "Z")
    suffix = uuid.uuid4().hex[:12]
    buckets = {name: f"dacs-deletion-{name}-{suffix}" for name in ("data", "audit", "archive")}

    def request(method, path, payload=b"", extra=None):
        stamp = dt.datetime.now(dt.timezone.utc)
        date = stamp.strftime("%Y%m%d")
        timestamp = stamp.strftime("%Y%m%dT%H%M%SZ")
        digest = hashlib.sha256(payload).hexdigest()
        headers = {"host": host, "x-amz-date": timestamp, "x-amz-content-sha256": digest, **(extra or {})}
        names = ";".join(sorted(headers))
        canonical = "".join(f"{key}:{headers[key].strip()}\n" for key in sorted(headers))
        uri = urllib.parse.quote(path, safe="/-_.~")
        canonical_request = "\n".join((method, uri, "", canonical, names, digest))
        scope = date + "/us-east-1/s3/aws4_request"
        to_sign = "AWS4-HMAC-SHA256\n" + timestamp + "\n" + scope + "\n" + hashlib.sha256(canonical_request.encode()).hexdigest()
        sign = lambda key, value: hmac.new(key, value.encode(), hashlib.sha256).digest()
        key = sign(sign(sign(sign(("AWS4"+secret).encode(), date), "us-east-1"), "s3"), "aws4_request")
        signature = hmac.new(key, to_sign.encode(), hashlib.sha256).hexdigest()
        headers["authorization"] = f"AWS4-HMAC-SHA256 Credential={access}/{scope}, SignedHeaders={names}, Signature={signature}"
        req = urllib.request.Request(endpoint + uri, data=payload if method == "PUT" else None, headers=headers, method=method)
        with urllib.request.urlopen(req, timeout=20) as response:
            return response.read()

    for bucket in buckets.values():
        try:
            request("HEAD", "/" + bucket)
        except urllib.error.HTTPError as error:
            if error.code != 404:
                raise
        else:
            raise RuntimeError("Refusing to reuse an existing bucket")
        request("PUT", "/" + bucket)

    fixtures = {
        "demo/old/temp/expired-session.tmp": b"",
        "demo/current/recent-report.txt": b"SYNTHETIC recently read control document.",
        "demo/old/reports/unused-report.txt": b"SYNTHETIC long unused report for archive demonstration.",
    }
    events = [{
        "time": iso(now-dt.timedelta(days=2)), "accessKey": "synthetic-demo-reader",
        "api": {"name": "GetObject", "bucket": buckets["data"],
                "object": "demo/current/recent-report.txt", "statusCode": 200},
    }]
    folder = Path("testdata/DACS_Demo_10000/s3-deletion-demo") / suffix
    folder.mkdir(parents=True)
    for key, payload in fixtures.items():
        request("PUT", "/" + buckets["data"] + "/" + key, payload,
                {"content-type": "text/plain", "x-amz-meta-creation-time": iso(now-dt.timedelta(days=730))})
        target = folder / key
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(payload)
    audit = ("\n".join(json.dumps(row) for row in events) + "\n").encode()
    request("PUT", "/" + buckets["audit"] + "/audit.jsonl", audit, {"content-type": "application/x-ndjson"})
    config = dict(endpoint="http://minio:9000", region="us-east-1", bucket=buckets["data"],
                  prefix="demo/", accessKey=access, secretKey=secret, archiveBucket=buckets["archive"],
                  auditLog=dict(bucket=buckets["audit"], key="audit.jsonl",
                                coverageStart=iso(now-dt.timedelta(days=400)), coverageEnd=iso(now-dt.timedelta(hours=1))))
    (folder / "connection.json").write_text(json.dumps(config, indent=2))
    (folder / "audit.jsonl").write_bytes(audit)
    (folder / "README.txt").write_text(
        "SYNTHETIC S3 DELETION DEMONSTRATION\n"
        "The audit and creation timestamps are synthetic fixture data, not measured user activity.\n"
        "Expected DELETE: demo/old/temp/expired-session.tmp (empty, unique SHA-256, 400 days without reads).\n"
        "Control: recent-report.txt has a successful user read two days before seeding.\n"
        "unused-report.txt should be considered for archiving. No deletion is performed by this script.\n"
        "connection.json contains local credentials and is excluded from Git with testdata/.\n")
    print(json.dumps({"directory": str(folder), "dataBucket": buckets["data"], "files": len(fixtures)}))

if __name__ == "__main__":
    main()
