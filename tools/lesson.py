"""Создать ссылку для планшета или получить сводки занятия в этой рабочей среде."""
import argparse
import hashlib
import json
from pathlib import Path
import secrets
import urllib.request
import urllib.error
import time

from result import NoRedirect

host = "https://midi.xxxxxxxl.ru:8443"
parser = argparse.ArgumentParser()
parser.add_argument("action", choices=["link", "read", "status", "assign"])
parser.add_argument("--bpm", type=int, default=None)
parser.add_argument("--task", choices=["transition", "pulse"], default=None)
parser.add_argument("--exercise",type=Path,help="JSON упражнения для assign")
parser.add_argument("--key", type=Path, default=Path("/workspace/.miditrainer-tools/lesson.key"))
args = parser.parse_args()
if args.exercise and (args.action != "assign" or args.task):
    parser.error("--exercise доступен только для assign без --task")
if args.bpm is not None and not 40 <= args.bpm <= 140:
    parser.error("Допустимый темп от 40 до 140")
if args.action == "link" and not args.key.exists():
    args.key.touch(mode=0o600, exist_ok=False)
    args.key.write_text(secrets.token_hex(32))
secret = args.key.read_text().strip()
if len(secret) != 64:
    parser.error("Проверьте файл ключа")
if args.action == "link":
    writer = hashlib.sha256(secret.encode()).hexdigest()
    print(f"{host}/lesson#send={writer}&task={args.task or 'transition'}&bpm={args.bpm or 75}")
    raise SystemExit


def call(path, command=None):
    request = urllib.request.Request(
        host + path,
        headers={"Authorization": "Bearer " + secret, "Content-Type": "application/json"},
        method="PUT" if command else "GET",
        data=json.dumps(command).encode() if command else None,
    )
    try:
        with urllib.request.build_opener(NoRedirect()).open(request, timeout=12) as response:
            return json.load(response)
    except urllib.error.HTTPError as error:
        if error.code == 400:
            raise SystemExit("Сервер отклонил формат задания. Проверьте protocol/README.md.")
        if error.code == 404:
            raise SystemExit("Нет активного планшета. Включите приём заданий по ссылке.")
        if error.code == 409:
            raise SystemExit("Вкладка сменилась, недоступна или ждёт применения предыдущей команды.")
        raise


if args.action == "read":
    print(json.dumps(call("/api/lessons"), indent=2))
else:
    path = "/api/lesson-control"
    status = call(path)
    if args.action == "assign":
        if not (args.bpm or args.task or args.exercise):
            parser.error("Укажите --bpm, --task или --exercise")
        if not status["online"]:
            raise SystemExit("Планшет не на связи.")
        device = status["device"]
        command = dict(id=secrets.token_hex(16), tab=device["tab"],
                       task=args.task or device["task"], bpm=args.bpm or device["bpm"])
        if args.exercise or command["task"] == "custom":
            if device.get("protocol") != 1:
                parser.error("Для нового упражнения нужен Android 0.2 или новее")
            command["task"] = "custom"
            command["exercise"] = (json.loads(args.exercise.read_text(encoding="utf-8"))
                                   if args.exercise else device["exercise"])
        status = call(path, command)
        for _ in range(8):
            current = status.get("command", {})
            if current.get("id") != command["id"] or current.get("state") != "pending":
                break
            time.sleep(1)
            status = call(path)
        if status.get("command", {}).get("id") != command["id"]:
            raise SystemExit("Нет подтверждения этой команды.")
    print(json.dumps(status, indent=2))
