#!/bin/bash
# First installation only. Run as root inside a private staging directory.
set -euo pipefail
umask 022
test "$(id -u)" -eq 0
for path in /opt/midi-trainer /etc/midi-trainer /etc/sudoers.d/midi-deploy \
            /var/lib/midi-{trainer,web,deploy} /etc/systemd/system/midi-{trainer,web}.service; do
    if [[ -e "$path" || -L "$path" ]]; then echo "Already exists: $path"; exit 1; fi
done
for name in midi-trainer midi-web midi-deploy; do
    if getent passwd "$name" || getent group "$name"; then exit 1; fi
done
if [[ -n "$(ss -H -ltn 'sport = :80 or sport = :8443 or sport = :18080')" ]]; then
    echo "TCP port busy"; exit 1
fi
ssh-keygen -lf key.pub >/dev/null
test "$(wc -l < key.pub)" -eq 1
grep -qE '^ssh-ed25519 [0-9A-Za-z+/=]+ ' key.pub
printf '%s\n' 'midi-deploy ALL=(root) NOPASSWD: /usr/bin/systemctl restart midi-trainer.service' > sudo-rule
visudo -cf sudo-rule
./caddy validate --config Caddyfile --adapter caddyfile
for name in midi-trainer midi-web; do
    useradd --system --user-group --no-create-home --home-dir "/var/lib/$name" --shell /usr/sbin/nologin "$name"
done
useradd --system --user-group --no-create-home --home-dir /var/lib/midi-deploy --shell /bin/sh midi-deploy
install -d -m 755 /opt/midi-trainer /etc/midi-trainer /var/lib/midi-deploy
install -d -m 755 -o midi-deploy -g midi-deploy /opt/midi-trainer/releases
install -d -m 755 /var/lib/midi-deploy/.ssh
printf 'restrict,command="/opt/midi-trainer/receive.py" %s\n' "$(cat key.pub)" > authorized_keys
install -m 644 authorized_keys /var/lib/midi-deploy/.ssh/authorized_keys
install -m 440 sudo-rule /etc/sudoers.d/midi-deploy
install -m 755 receive.py caddy /opt/midi-trainer/
# The receiver hard-links the old version before switching binaries.
install -o midi-deploy -g midi-deploy -m 755 midi /opt/midi-trainer/releases/current
install -m 644 Caddyfile /etc/midi-trainer/
install -m 644 midi-trainer.service midi-web.service /etc/systemd/system/
systemd-analyze verify /etc/systemd/system/midi-{trainer,web}.service
systemctl daemon-reload
systemctl enable --now midi-trainer.service
curl -fsS --retry 5 --retry-connrefused --retry-delay 1 http://127.0.0.1:18080/healthz
echo
systemctl enable --now midi-web.service
