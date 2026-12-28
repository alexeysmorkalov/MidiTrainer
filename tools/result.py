"""Получить тест из MidiTrainer по коду из чата. Код читается из stdin."""
import getpass
import json
import re
import statistics
import sys
import urllib.error
import urllib.request


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def analyze(data):
    notes = data["notes"]
    starts = sorted({n["startMs"] for n in notes})
    gaps = [b - a for a, b in zip(starts, starts[1:])]
    return {
        "нажатий": len(notes),
        "одновременных групп": sum(
            sum(n["startMs"] == start for n in notes) > 1 for start in starts
        ),
        "интервалы, мс": gaps,
        "медианный интервал, мс": statistics.median(gaps) if gaps else None,
        "медиана удержания, мс": statistics.median(n["durationMs"] for n in notes),
        "результат": data,
    }


if __name__ == "__main__":
    raw = getpass.getpass("Код: ") if sys.stdin.isatty() else sys.stdin.readline()
    code = re.sub(r"[-\s]", "", raw.upper())
    if not re.fullmatch("[A-HJ-NP-Z2-9]{16}", code):
        sys.exit("Проверьте код из 16 символов.")
    request = urllib.request.Request(
        "https://midi.xxxxxxxl.ru:8443/api/virtual-results",
        headers={"Authorization": "Bearer " + code},
    )
    try:
        with urllib.request.build_opener(NoRedirect()).open(request, timeout=12) as response:
            print(json.dumps(analyze(json.load(response)), ensure_ascii=False))
    except urllib.error.HTTPError as error:
        sys.exit("Код неверен или результат удалён." if error.code == 404 else f"HTTP {error.code}")
