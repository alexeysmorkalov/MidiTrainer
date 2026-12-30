"""Finite local USB diagnostic session. No commands or downloads from the queue."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import select
import subprocess
import time

REPO = 'alexeysmorkalov/MidiTrainer'
OWNER = REPO.split('/')[0]
API = 'repos/' + REPO + '/issues/39/comments'
IMAGE = Path(__file__).with_name('MidiTrainerLoop.uf2')
SHA = '655a0e8c5f3c3a4ff936f4236e912f8100a08564f098613ee1b90aae8dedfb72'
PING = bytes.fromhex('90 3c 40 80 3c 00')
USB = Path('/sys/bus/usb/devices')


def need(ok, reason):
    if not ok:
        raise ValueError(reason)


def read(path):
    try:
        return path.read_text().strip()
    except OSError:
        return ''


def devices(vid, pid):
    return [p.resolve() for p in USB.iterdir()
            if read(p/'idVendor') == vid and read(p/'idProduct') == pid]


def board():
    boot = devices('2e8a', '0003')
    midi = [p for p in devices('cafe', '4008') if read(p/'product') == 'MidiTrainer Loop']
    need(len(boot + midi) == 1, 'NO_UNIQUE_BOARD')
    return ('BOOT', boot[0]) if boot else ('MIDI', midi[0])


def validate(data):
    need(hashlib.sha256(data).hexdigest() == SHA, 'WRONG_IMAGE')


def command(*args):
    return subprocess.check_output(args, text=True, timeout=15)


def mount_for(dev):
    rows = json.loads(command('findmnt','-J','-t','vfat','-o','TARGET,MAJ:MIN'))['filesystems']
    matches = []
    for row in rows:
        path = Path(row['target'])
        if dev not in (Path('/sys/dev/block') / row['maj:min']).resolve().parents:
            continue
        if path.name == 'RPI-RP2' and 'Board-ID: RPI-RP2' in read(path/'INFO_UF2.TXT'):
            matches.append(path)
    need(len(matches) == 1, 'CHECK_MOUNT')
    return matches[0]


def flash():
    # Only a local command-line option may call this, never a queue job.
    kind, dev = board()
    if kind == 'MIDI':
        return 'ALREADY_MIDI'
    data = IMAGE.read_bytes()
    validate(data)
    target = mount_for(dev)
    need(board() == (kind, dev), 'DEVICE_CHANGED')
    # Hold the mounted directory open and verify its backing USB device again.
    directory = os.open(target, os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        disk = os.fstat(directory).st_dev
        sysdev = Path('/sys/dev/block') / f'{os.major(disk)}:{os.minor(disk)}'
        need(dev in sysdev.resolve().parents, 'DEVICE_CHANGED')
        fd = os.open('MTLOOP.UF2', os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW,
                     0o600, dir_fd=directory)
        try:
            need(os.write(fd, data) == len(data), 'SHORT_WRITE')
            os.fsync(fd)
        except OSError:
            # Boot ROM may disconnect immediately after the final block.
            print('Write interrupted, checking enumeration. No automatic retry.')
        finally:
            os.close(fd)
    finally:
        os.close(directory)
    for _ in range(40):
        time.sleep(.5)
        try:
            kind, current = board()
            if kind == 'MIDI' and current == dev:
                return 'MIDI'
        except ValueError:
            pass
    raise ValueError('CHECK_REBOOT')


def port(dev):
    ports = [p for p in Path('/sys/class/sound').glob('midiC*D*')
             if dev in p.resolve().parents]
    need(len(ports) == 1, 'CHECK_ALSA')
    return Path('/dev/snd') / ports[0].name


def exchange(fd):
    need(not select.select([fd], [], [], .12)[0], 'BUSY')
    need(os.write(fd, PING) == len(PING), 'SHORT_WRITE')
    received = b''
    end = time.monotonic() + 2
    while len(received) < len(PING):
        need(select.select([fd], [], [], max(0, end-time.monotonic()))[0], 'TIMEOUT')
        chunk = os.read(fd, 64)
        need(chunk, 'DISCONNECTED')
        received += chunk
    need(received == PING and not select.select([fd], [], [], .1)[0], 'MISMATCH')
    return 'ECHO_OK'


def check(task):
    try:
        kind, dev = board()
        if kind == 'BOOT' or task == 'probe':
            return kind
        need(task == 'echo', 'UNKNOWN')
        node = port(dev)
        fd = os.open(node, os.O_RDWR | os.O_NONBLOCK | os.O_NOFOLLOW)
        try:
            number = os.fstat(fd).st_rdev
            path = Path('/sys/dev/char') / f'{os.major(number)}:{os.minor(number)}'
            need(dev in path.resolve().parents and board() == (kind, dev), 'DEVICE_CHANGED')
            return exchange(fd)
        finally:
            os.close(fd)
    except ValueError as e:
        return str(e) if re.fullmatch('[A-Z_]+', str(e)) else 'INVALID'
    except OSError:
        return 'LOCAL_IO'


def jobs(rows):
    pending, done = {}, set()
    for c in rows:
        if c['user']['login'] != OWNER or c['updated_at'] != c['created_at']:
            continue
        job = re.fullmatch(r'MT1 (\d{6}) (probe|echo)', c['body'])
        result = re.fullmatch(r'MT1 (\d{6}) result [A-Z_]+', c['body'])
        if job:
            pending.setdefault(job[1], job[2])
        if result:
            done.add(result[1])
    return [(n, t) for n, t in pending.items() if n not in done]


def watch(minutes):
    need(command('gh','api','--hostname','github.com','user','--jq','.login').strip() == OWNER,
         'CHECK_GITHUB_ACCOUNT')
    deadline = time.monotonic() + 60 * minutes
    sent = {}
    while time.monotonic() < deadline:
        try:
            raw = command('gh','api','--hostname','github.com','--paginate',
                          API+'?per_page=100')
            rows = []
            while raw.strip():
                raw = raw.lstrip()
                page, pos = json.JSONDecoder().raw_decode(raw)
                rows.extend(page)
                raw = raw[pos:]
            for n, task in jobs(rows):
                if n not in sent:
                    sent[n] = check(task)
                line = f'MT1 {n} result {sent[n]}'
                print(line, flush=True)
                command('gh','api','--hostname','github.com',API,'-f','body='+line,'--silent')
                break
        except (subprocess.SubprocessError, json.JSONDecodeError):
            print('GitHub unavailable, retrying in 30s', flush=True)
            time.sleep(25)
        time.sleep(5)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--flash-blank-rp2040-zero', action='store_true',
                        help='One local write to the designated new board. Replaces firmware.')
    parser.add_argument('--watch', type=int, default=0, choices=range(121), metavar='MINUTES')
    args = parser.parse_args()
    if args.flash_blank_rp2040_zero:
        print(flash(), flush=True)
    if args.watch:
        watch(args.watch)
    else:
        print(check('echo'))
