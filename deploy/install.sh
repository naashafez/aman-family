#!/usr/bin/env bash
# One-command install of the AMAN FAMILY server on a fresh Ubuntu/Debian VPS (run as root):
#
#   curl -fsSL https://raw.githubusercontent.com/naashafez/aman-family/rebuild/v2/deploy/install.sh | bash
#
# Optional: pass your own domain (its DNS A record must point to this VPS):
#   curl -fsSL .../install.sh | bash -s -- api.example.com
#
# Without a domain it uses <your-ip>.sslip.io, a free name that points to your IP, so HTTPS works
# immediately. Running it again updates the server to the latest version and keeps all data.
# It also installs a systemd timer that applies new versions of the branch every 15 minutes.
set -euo pipefail

REPO=https://github.com/naashafez/aman-family.git
BRANCH=${AMAN_BRANCH:-rebuild/v2}
DIR=/opt/aman-family
DOMAIN=${1:-}

say() { printf '\n\033[1;32m==> %s\033[0m\n' "$*"; }
die() { printf '\n\033[1;31mERROR: %s\033[0m\n' "$*" >&2; exit 1; }

[ "$(id -u)" = 0 ] || die "run as root (or: sudo bash install.sh)"
command -v apt-get >/dev/null || die "this script supports Ubuntu/Debian"

say "Installing Docker and git (if missing)"
if ! command -v git >/dev/null || ! command -v curl >/dev/null || ! command -v openssl >/dev/null; then
  apt-get update -qq && apt-get install -y -qq git curl openssl ca-certificates >/dev/null
fi
if ! command -v docker >/dev/null; then
  curl -fsSL https://get.docker.com | sh >/dev/null
fi
docker compose version >/dev/null 2>&1 || die "docker compose plugin is missing"
systemctl enable --now docker >/dev/null 2>&1 || true

say "Getting the code ($BRANCH)"
if [ -d "$DIR/.git" ]; then
  git -C "$DIR" fetch -q origin "$BRANCH"
  git -C "$DIR" checkout -q -B "$BRANCH" "origin/$BRANCH"
else
  git clone -q --branch "$BRANCH" "$REPO" "$DIR"
fi
cd "$DIR/deploy"

if [ ! -f .env ]; then
  say "Creating settings with random passwords"
  if [ -z "$DOMAIN" ]; then
    IP=$(curl -4 -fsS https://api.ipify.org || curl -4 -fsS https://ifconfig.me || true)
    [ -n "$IP" ] || die "could not detect the public IP; run again with your domain as argument"
    DOMAIN="${IP//./-}.sslip.io"
  fi
  umask 077
  cat > .env <<EOF
AMAN_DOMAIN=$DOMAIN
POSTGRES_PASSWORD=$(openssl rand -hex 24)
BACKUP_PASSPHRASE=$(openssl rand -hex 24)
AMAN_ADMIN_TOKEN=$(openssl rand -hex 24)
AMAN_BILLING_PROVIDER=test
AMAN_FREE_CHILD_LIMIT=
AMAN_FCM_SERVICE_ACCOUNT=
AMAN_TURN_SECRET=$(openssl rand -hex 24)
EOF
  mkdir -p secrets
else
  say "Keeping existing settings (.env)"
  [ -z "$DOMAIN" ] || sed -i "s/^AMAN_DOMAIN=.*/AMAN_DOMAIN=$DOMAIN/" .env
fi
DOMAIN=$(grep '^AMAN_DOMAIN=' .env | cut -d= -f2)
grep -q '^AMAN_TURN_SECRET=.' .env || { sed -i '/^AMAN_TURN_SECRET=/d' .env; echo "AMAN_TURN_SECRET=$(openssl rand -hex 24)" >> .env; }

if command -v ufw >/dev/null && ufw status | grep -q "Status: active"; then
  say "Opening ports 80 and 443 in the firewall"
  ufw allow 80/tcp >/dev/null; ufw allow 443/tcp >/dev/null
  ufw allow 3478 >/dev/null; ufw allow 49160:49200/udp >/dev/null
fi

# Ports 80/443 must be free for Caddy. A fresh VPS image often ships Apache or Nginx with only the
# default page; stop and disable those. Anything else is reported instead of being touched.
port_users() { ss -ltnpH "( sport = :80 or sport = :443 )" 2>/dev/null || true; }
docker compose stop caddy >/dev/null 2>&1 || true  # on a re-run our own Caddy must not count
if [ -n "$(port_users)" ]; then
  for svc in apache2 nginx lighttpd httpd caddy; do
    if systemctl is-active --quiet "$svc" 2>/dev/null; then
      say "Stopping $svc (it was holding port 80/443; Caddy will serve all websites from now on)"
      systemctl disable --now "$svc" >/dev/null 2>&1 || true
    fi
  done
  sleep 2
  if [ -n "$(port_users)" ]; then
    echo; echo "Ports 80/443 are still used by:"; port_users
    docker ps --format '{{.Names}}  {{.Ports}}' | grep -E ':(80|443)->' || true
    die "free ports 80 and 443 (or tell the developer what is listed above), then run this again"
  fi
fi

say "Building and starting (first time takes a few minutes)"
docker compose up -d --build

say "Turning on automatic updates (checks for a new version every 15 minutes)"
cat > /usr/local/bin/aman-update <<'EOF'
#!/usr/bin/env bash
# Installed by deploy/install.sh: rebuilds the server when the branch has a new version. Data is kept.
set -euo pipefail
exec 9>/run/aman-update.lock
flock -n 9 || exit 0
DIR=/opt/aman-family
BRANCH=$(git -C "$DIR" rev-parse --abbrev-ref HEAD)
git -C "$DIR" fetch -q origin "$BRANCH"
[ "$(git -C "$DIR" rev-parse HEAD)" = "$(git -C "$DIR" rev-parse "origin/$BRANCH")" ] && exit 0
echo "updating to $(git -C "$DIR" rev-parse --short "origin/$BRANCH")"
git -C "$DIR" checkout -q -B "$BRANCH" "origin/$BRANCH"
cd "$DIR/deploy" && docker compose up -d --build
docker image prune -f >/dev/null 2>&1 || true
EOF
chmod 755 /usr/local/bin/aman-update
cat > /etc/systemd/system/aman-update.service <<'EOF'
[Unit]
Description=Update the AMAN FAMILY server to the latest version
After=docker.service network-online.target
Wants=network-online.target

[Service]
Type=oneshot
ExecStart=/usr/local/bin/aman-update
EOF
cat > /etc/systemd/system/aman-update.timer <<'EOF'
[Unit]
Description=Check for AMAN FAMILY server updates every 15 minutes

[Timer]
OnBootSec=5min
OnUnitActiveSec=15min
RandomizedDelaySec=60

[Install]
WantedBy=timers.target
EOF
systemctl daemon-reload
systemctl enable --now aman-update.timer >/dev/null 2>&1 || true

say "Waiting for https://$DOMAIN (certificate is issued automatically)"
ok=no
for _ in $(seq 1 60); do
  if curl -fsS "https://$DOMAIN/v1/health" >/dev/null 2>&1; then ok=yes; break; fi
  sleep 5
done

ADMIN=$(grep '^AMAN_ADMIN_TOKEN=' .env | cut -d= -f2)
if [ "$ok" = yes ]; then
  cat <<EOF

========================================================
 AMAN FAMILY server is running.

 Server address (for the app):  https://$DOMAIN/
 Parent web dashboard:          https://$DOMAIN/app/
 Admin panel:                   https://$DOMAIN/app/#/admin
 Admin token (keep it secret):  $ADMIN

 Settings and passwords are in $DIR/deploy/.env
 Updates install automatically (checked every 15 minutes).
 Turn that off:  systemctl disable --now aman-update.timer
========================================================
EOF
else
  echo
  echo "The server started but https://$DOMAIN is not answering yet."
  echo "Check that ports 80 and 443 are open in the Hostinger firewall (hPanel > VPS > Firewall),"
  echo "then look at:  cd $DIR/deploy && docker compose logs --tail 50 caddy api"
  exit 1
fi
