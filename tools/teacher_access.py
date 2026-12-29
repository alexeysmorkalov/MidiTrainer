"""Issue a short-lived pairing file for the connected tablet, or revoke its grants."""
import argparse
import json
import os
from pathlib import Path
import urllib.error
import urllib.request

from result import NoRedirect

parser = argparse.ArgumentParser()
parser.add_argument("action", choices=["pair", "status", "revoke"])
parser.add_argument("--key", type=Path, default=Path("/workspace/.miditrainer-tools/lesson.key"))
parser.add_argument("--output", type=Path)
parser.add_argument("--read-only", action="store_true")
parser.add_argument("--retry", action="store_true", help="Повторять привязку до выдачи токена в пределах 10 минут")
args = parser.parse_args()
if args.retry and args.action != "pair":
    parser.error("--retry доступен только при выдаче кода")
if args.action == "pair" and (not args.output or args.output.exists()):
    parser.error("Нужен новый файл --output за пределами репозитория")
if args.output and args.output.resolve().is_relative_to(Path(__file__).resolve().parents[1]):
    parser.error("Сохраните код за пределами репозитория")
payload = {"retry": args.retry, "action": args.action, "scope": "lesson.read" if args.read_only else "lesson.read lesson.control"}
request = urllib.request.Request(
    "https://midi.xxxxxxxl.ru:8443/api/teacher-access",
    headers={"Authorization": "Bearer " + args.key.read_text().strip(), "Content-Type": "application/json"},
    method="POST", data=json.dumps(payload).encode(),
)
try:
    with urllib.request.build_opener(NoRedirect()).open(request, timeout=12) as res:
        if args.action == "pair":
            pair = json.load(res)["pair"]
            fd = os.open(args.output, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
            with os.fdopen(fd, "w") as out:
                out.write(pair + "\n")
            print("Код сохранён. Повторный ввод до выдачи токена, максимум 10 минут." if args.retry else "Одноразовый код сохранён. Действует 10 минут.")
        elif args.action == "status":
            print(json.load(res)["stage"])
        else:
            print("Доступ MCP для канала отозван.")
except urllib.error.HTTPError as error:
    if error.code == 409:
        raise SystemExit("Откройте MidiTrainer на привязанном планшете и дождитесь связи.")
    raise SystemExit(f"Привязка не выполнена, HTTP {error.code}")
