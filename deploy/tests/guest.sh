#!/usr/bin/env bash
# Optional, disposable Linux CI VM. Run via host-smoke.sh on a fresh GitHub-hosted runner only.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]]
[[ "$GITHUB_REF" == refs/heads/main && "$GITHUB_SHA" =~ ^[0-9a-f]{40}$ && -f "$RUNNER_TEMP/settings.env" ]]
umask 077
case "$DS_GUEST" in
  ubuntu22-server) role=server ;;
  debian13-user) role=user ;;
  rocky9-worker) role=worker ;;
  ubuntu22|debian12|debian13|rocky9|alma9) role=all ;;
  *) exit 2 ;;
esac
platform="${DS_GUEST%%-*}"
manifest=CHECKSUM
case "$platform" in
  ubuntu22)
    base=https://cloud-images.ubuntu.com/jammy/current
    manifest=SHA256SUMS
    image=jammy-server-cloudimg-amd64.img ;;
  debian12|debian13)
    if [[ "$platform" == debian12 ]]; then suite=bookworm; else suite=trixie; fi
    base="https://cloud.debian.org/images/cloud/$suite/latest"
    manifest=SHA512SUMS
    image="debian-${platform#debian}-genericcloud-amd64.qcow2" ;;
  rocky9)
    base=https://download.rockylinux.org/pub/rocky/9/images/x86_64
    image=Rocky-9-GenericCloud-Base.latest.x86_64.qcow2 ;;
  alma9)
    base=https://repo.almalinux.org/almalinux/9/cloud/x86_64/images
    image=AlmaLinux-9-GenericCloud-latest.x86_64.qcow2 ;;
  *) exit 2 ;;
esac

vm="$RUNNER_TEMP/guest"
mkdir "$vm"
fetch() {
  curl -qfsSL --retry 4 --retry-all-errors --max-time 900 --proto '=https' --proto-redir '=https' "$base/$1" -o "$vm/$1"
}
fetch "$manifest"
fetch "$image"
python3 - "$vm" "$manifest" "$image" <<'PY'
import sys,hashlib
from pathlib import Path
vm,manifest,name=sys.argv[1:]
digest=hashlib.sha512() if manifest=='SHA512SUMS' else hashlib.sha256()
with (Path(vm)/name).open('rb') as stream:
    for block in iter(lambda:stream.read(1048576),b''): digest.update(block)
d=digest.hexdigest()
assert any(row.split() in ([d,name],[d,'*'+name],['SHA256','('+name+')','=',d])
           for row in (Path(vm)/manifest).read_text().splitlines())
print("Verified official image", name, d)
PY
qemu-img resize -f qcow2 "$vm/$image" 16G
ssh-keygen -q -t ed25519 -N '' -f "$vm/key"
cat > "$vm/cloud-config" <<EOF
#cloud-config
users:
  - name: dsci
    shell: /bin/bash
    lock_passwd: true
    sudo: ALL=(ALL) NOPASSWD:ALL
    ssh_authorized_keys:
      - $(cat "$vm/key.pub")
ssh_pwauth: false
package_update: false
package_upgrade: false
EOF
cloud-localds "$vm/seed.img" "$vm/cloud-config"
if [[ ! -c /dev/kvm ]]; then echo "Hosted runner needs Linux KVM support"; exit 1; fi
sudo setfacl -m "u:$(id -un):rw" /dev/kvm
qemu-system-x86_64 -accel kvm -cpu host -smp 2 -m 4608 -display none -monitor none \
  -serial "file:$vm/boot.log" -no-reboot \
  -drive "file=$vm/$image,if=virtio,format=qcow2" -drive "file=$vm/seed.img,if=virtio,format=raw,readonly=on" \
  -netdev user,id=net0,hostfwd=tcp:127.0.0.1:2228-:22 -device virtio-net-pci,netdev=net0 &
qemu=$!
ssh_args=(-o ConnectTimeout=5 -o BatchMode=yes -o StrictHostKeyChecking=accept-new
  -o UserKnownHostsFile="$vm/known" -o ServerAliveInterval=25
  -o IdentitiesOnly=yes -o ExitOnForwardFailure=yes -i "$vm/key" -p 2228)
stop_vm() {
  if [[ -S "$vm/services" ]]; then
    ssh "${ssh_args[@]}" -S "$vm/services" -O exit dsci@127.0.0.1 || true
  fi
  kill -TERM "$qemu" 2>/dev/null || true
}
trap stop_vm EXIT
guest() {
  ssh "${ssh_args[@]}" dsci@127.0.0.1 "$@"
}
for turn in {1..75}; do
  if guest true 2>/dev/null; then break; fi
  kill -0 "$qemu" || exit 1
  sleep 3
done
if ! guest 'grep PRETTY_NAME /etc/os-release && sudo -n true'; then
  grep -Ei 'failed|error|cloud-init|kernel panic' "$vm/boot.log" | tail -20 || true
  exit 1
fi
# Keep the tunnels independent of command sessions. PostgreSQL and Redis
# connections held by systemd services outlive the installer and block ssh exit.
ssh "${ssh_args[@]}" -fNM -S "$vm/services" \
  -R 127.0.0.1:55493:127.0.0.1:55493 -R 127.0.0.1:56393:127.0.0.1:56393 \
  -R 127.0.0.1:59092:127.0.0.1:59092 dsci@127.0.0.1
guest 'cloud-init status --wait || test "$?" = 2'
entry='cd dreamSpace && sudo ./install.sh'
if [[ "$role" == all ]]; then
  # Start with just the downloaded script, including on images without Git.
  guest 'cat > install.sh' < install.sh
  entry='sudo bash install.sh'
else
  guest 'set -eu
  if command -v apt-get >/dev/null; then
    sudo apt-get update -qq
    sudo env DEBIAN_FRONTEND=noninteractive apt-get -y -qq install --no-install-recommends git ca-certificates
  else
    sudo dnf -y -q install git ca-certificates
  fi
  git clone -q https://github.com/youkinchao-arch/dreamSpace.git dreamSpace
  cd dreamSpace
  git checkout -q --detach '"$GITHUB_SHA"
fi
if [[ "$role" == all ]]; then
  guest 'sudo sh -c "umask 077 && cat > /root/test.env"' < "$RUNNER_TEMP/settings.env"
  options='--config /root/test.env'
else
  # A separate, native management machine and one real remote node share only service dependencies.
  sudo install -m 600 "$RUNNER_TEMP/settings.env" /root/dreamspace.env
  sudo ./install.sh --role admin --config /root/dreamspace.env
  sudo ./install.sh export --output /root/dreamspace.join
  sudo cat /root/dreamspace.join | guest 'sudo sh -c "umask 077 && cat > /root/test.join"'
  options="--role $role --join /root/test.join"
fi
if ! guest "($entry $options) && cd dreamSpace && test \"\$(git rev-parse HEAD)\" = '$GITHUB_SHA' &&
    sudo ./install.sh && sudo ./install.sh update --commit '$GITHUB_SHA' && sudo ./install.sh status"; then
  guest 'sudo find /var/log/dreamspace-installer -name "build-*.log" -exec tail -30 {} \; || true
    for role in admin-api user-api generation-worker gateway; do
      sudo systemctl show "dreamspace-$role" -p ActiveState -p Result -p ExecMainStatus
      sudo journalctl -u "dreamspace-$role" -n 60 --no-pager | grep -E "Caused by:|Failed at step|Error starting|APPLICATION FAILED|failed to start|Permission denied|No such file|Error:|Exception in thread" | cut -c1-320 || true
    done'
  exit 1
fi
test "$(psql -XAtc 'select count(*) from dreamspace_schema_history')" -eq "$(find database/migrations -type f -name 'V*__*.sql' | wc -l)"
test "$(psql -XAtc 'select count(*) from generation_tasks')" = 0
test "$(psql -XAtc 'select count(*) from credit_transactions')" = 0
guest 'systemctl list-units "dreamspace-*.service" --no-pager --plain'
if [[ "$role" != all ]]; then
  guest 'test ! -e /etc/systemd/system/dreamspace-admin-api.service && sudo sh -c "test ! -e /etc/dreamspace/versions/*/admin-api.env"'
  sudo ./install.sh status
fi
printf 'PASS %s role %s\n' "$platform" "$role"
