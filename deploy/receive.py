#!/usr/bin/python3 -I
"""Restricted SSH command. Never run this receiver as root."""
import fcntl
import hashlib
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
import time
from urllib.request import ProxyHandler, build_opener

RELEASES = Path("/opt/midi-trainer/releases")
LIMIT = 32 * 1024 * 1024


def restart(expected):
    subprocess.run(["/usr/bin/sudo", "-n", "/usr/bin/systemctl",
                    "restart", "midi-trainer.service"], check=True, timeout=15)
    client = build_opener(ProxyHandler({}))
    for _ in range(20):
        try:
            with client.open("http://127.0.0.1:18080/healthz", timeout=1) as resp:
                if resp.status == 200 and resp.read(128) == expected.encode():
                    return
        except OSError:
            pass
        time.sleep(0.5)
    raise RuntimeError("health check failed")


def activate(candidate, revision):
    current = RELEASES / "current"
    backup = RELEASES / "previous"
    staging = RELEASES / ".backup"
    if current.exists():
        staging.unlink(missing_ok=True)
        os.link(current, staging)
        staging.replace(backup)
    candidate.replace(current)
    try:
        restart(revision)
    except Exception:
        if backup.exists():
            backup.replace(current)
            subprocess.run(["/usr/bin/sudo", "-n", "/usr/bin/systemctl",
                            "restart", "midi-trainer.service"], check=True, timeout=15)
            print("Previous binary restored", file=sys.stderr)
        else:
            current.unlink(missing_ok=True)
        raise


def receive(command, source):
    match = re.fullmatch(r"deploy ([0-9a-f]{40}) ([0-9a-f]{64})", command)
    if not match:
        raise ValueError("only a versioned deployment is allowed")
    revision, checksum = match.groups()
    temp = RELEASES / ".incoming"
    temp.unlink(missing_ok=True)
    try:
        with temp.open("xb") as out:
            digest = hashlib.sha256()
            while chunk := source.read(65536):
                if out.tell() + len(chunk) > LIMIT:
                    raise ValueError("binary too large")
                out.write(chunk)
                digest.update(chunk)
            out.flush()
            os.fsync(out.fileno())
        with temp.open("rb") as binary:
            if digest.hexdigest() != checksum or binary.read(4) != b"\x7fELF":
                raise ValueError("invalid binary")
        temp.chmod(0o755)
        signal.alarm(0)
        # A dropped SSH connection must not interrupt rollback.
        signal.signal(signal.SIGHUP, signal.SIG_IGN)
        activate(temp, revision)
    finally:
        temp.unlink(missing_ok=True)


if __name__ == "__main__":
    if os.getuid() == 0:
        sys.exit("Run as midi-deploy")
    with (RELEASES / ".lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        signal.alarm(150)
        receive(os.environ.get("SSH_ORIGINAL_COMMAND", ""), sys.stdin.buffer)
        print("MidiTrainer healthy")
