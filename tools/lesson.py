"""Создать ссылку для планшета или получить сводки занятия в этой рабочей среде."""
import argparse
import hashlib
import json
from pathlib import Path
import secrets
import urllib.request

from result import NoRedirect

host = "https://midi.xxxxxxxl.ru:8443"
parser = argparse.ArgumentParser()
parser.add_argument("action", choices=["link", "read"])
parser.add_argument("--bpm", type=int, default=75)
parser.add_argument("--task", choices=["transition", "pulse"], default="transition")
parser.add_argument("--key", type=Path, default=Path("/workspace/.miditrainer-tools/lesson.key"))
args = parser.parse_args()
if not 40 <= args.bpm <= 140:
    parser.error("Допустимый темп от 40 до 140")
if args.action == "link" and not args.key.exists():
    args.key.touch(mode=0o600, exist_ok=False)
    args.key.write_text(secrets.token_hex(32))
secret = args.key.read_text().strip()
if len(secret) != 64:
    parser.error("Проверьте файл ключа")
if args.action == "link":
    writer = hashlib.sha256(secret.encode()).hexdigest()
    print(f"{host}/lesson#send={writer}&task={args.task}&bpm={args.bpm}")
else:
    request = urllib.request.Request(host + "/api/lessons", headers={"Authorization": "Bearer " + secret})
    with urllib.request.build_opener(NoRedirect()).open(request, timeout=15) as response:
        print(json.dumps(json.load(response), indent=2))
