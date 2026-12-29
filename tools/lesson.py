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
parser.add_argument("action", choices=["link", "read", "status", "assign", "start", "demo", "stop"])
parser.add_argument("--bpm", type=int, default=None)
parser.add_argument("--task", choices=["transition", "pulse"], default=None)
parser.add_argument("--exercise",type=Path,help="JSON упражнения для assign")
parser.add_argument("--key", type=Path, default=Path("/workspace/.miditrainer-tools/lesson.key"))
parser.add_argument("--wait",action="store_true",help="Дождаться сводки этой попытки")
args = parser.parse_args()
if args.wait and args.action != "start":
    parser.error("--wait доступен для start")
if args.action == "stop" and (args.bpm or args.task):
    parser.error("stop не меняет параметры")
if args.exercise and (args.action not in ("assign","start","demo") or args.task):
    parser.error("--exercise доступен для assign, start или demo без --task")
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
    if args.action in ("assign","start","demo","stop"):
        if args.action == "assign" and not (args.bpm or args.task or args.exercise):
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
        if args.action != "assign":
            if not device.get("window"):
                parser.error("Нужен Android 0.5 с включённым управлением, вне разбора такта")
            if device["running"] != (args.action == "stop"):
                parser.error("Сначала остановите занятие" if device["running"] else "Занятие уже остановлено")
            if args.wait and not device.get("sharing"):
                parser.error("На планшете отключена отправка сводок")
            command.update(action=args.action, window=device["window"])
        status = call(path, command)
        for _ in range(8):
            current = status.get("command", {})
            if current.get("id") != command["id"] or current.get("state") != "pending":
                break
            time.sleep(1)
            status = call(path)
        if status.get("command", {}).get("id") != command["id"]:
            raise SystemExit("Нет подтверждения этой команды.")
        if args.wait:
            if status["command"]["state"] != "applied":
                raise SystemExit("Нет подтверждения старта. Проверьте status до повтора.")
            for _ in range(45):
                found = next((r for r in call("/api/lessons") if r["id"] == command["id"]), None)
                if found is not None:
                    print(json.dumps(found, indent=2))
                    raise SystemExit
                time.sleep(1)
            raise SystemExit("Старт подтверждён, сводка ещё не получена. Проверьте read.")
    print(json.dumps(status, indent=2, ensure_ascii=False))
