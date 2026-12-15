#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
umask 077

# Reuse the gateway's pinned ws dependency. Never source a deployment .env.
server=../../firmware/mods/my_companion/server
if [[ ! -f "$server/node_modules/ws/package.json" ]]; then
  (cd "$server" && npm ci --no-audit --no-fund)
fi
while IFS='=' read -r key _; do
  if [[ "$key" =~ ^[A-Z][A-Z0-9_]+$ ]]; then unset "$key"; fi
done < ../deploy/.env.example
unset COMPOSE_PROFILES COMPOSE_ENV_FILES
export MYSQL_USER=e2e ADMIN_BOOTSTRAP_USERNAME=operator
for key in MYSQL_ROOT_PASSWORD MYSQL_PASSWORD REDIS_PASSWORD JWT_SECRET PAIRING_SECRET PLATFORM_INTERNAL_TOKEN ADMIN_BOOTSTRAP_PASSWORD; do
  value=$(openssl rand -hex 32)
  export "$key=$value"
done
export SPRING_PROFILES_ACTIVE=dev MAIL_MODE=log APP_DOMAIN=app.example.org
export CORS_ORIGINS=https://app.example.org,https://admin.example.org
export ADMIN_API_PORT=0 ADMIN_WEB_PORT=0 USER_APP_PORT=0

# The local override publishes all three loopback ports on the MySQL network namespace.
suffix=$(openssl rand -hex 8)
project="xiaozhi-e2e-$suffix"
compose=(docker compose --env-file /dev/null -p "$project" -f ../deploy/docker-compose.yml
         -f ../deploy/compose.local.yml --profile web)
work=$(mktemp -d)
cleanup() {
  rm -rf -- "$work"
  "${compose[@]}" down --volumes --rmi local --timeout 5
}
trap cleanup EXIT
trap 'exit 130' INT TERM
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=localhost -addext subjectAltName=IP:127.0.0.1 \
  -keyout "$work/key.pem" -out "$work/cert.pem" 2>/dev/null
"${compose[@]}" up --build -d --wait --wait-timeout 180
api=$("${compose[@]}" ps -q admin-api)
node flow.mjs "$work" "$api" "$("${compose[@]}" port mysql 8080)" \
  "$("${compose[@]}" port mysql 8081)" "$("${compose[@]}" port mysql 8082)"
