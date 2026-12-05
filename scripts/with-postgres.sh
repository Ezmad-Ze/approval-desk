#!/usr/bin/env bash
set -euo pipefail

if (( $# == 0 )); then
  echo "Usage: bash scripts/with-postgres.sh command [args...]" >&2
  exit 2
fi

pg_bin=${PG_BINDIR:-$(pg_config --bindir)}
cluster=$(mktemp -d /tmp/adpg.XXXXXXXX)

cleanup() {
  local status=$?
  if (( status != 0 )) && [[ -f "$cluster/server.log" ]]; then
    tail -n 30 "$cluster/server.log" >&2
  fi
  "$pg_bin/pg_ctl" -D "$cluster/data" -m immediate -w stop >/dev/null 2>&1 || true
  rm -rf -- "$cluster"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

port=$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')
export APPROVAL_DESK_DB_USER=approval_desk
export APPROVAL_DESK_DB_PASSWORD
APPROVAL_DESK_DB_PASSWORD=$(python3 -c 'import secrets; print(secrets.token_hex(24))')
export APPROVAL_DESK_DB_URL="jdbc:postgresql://127.0.0.1:$port/approval_desk"
printf '%s\n' "$APPROVAL_DESK_DB_PASSWORD" > "$cluster/password"

"$pg_bin/initdb" -D "$cluster/data" -U "$APPROVAL_DESK_DB_USER" --no-locale --encoding=UTF8 \
  --auth-local=trust --auth-host=scram-sha-256 --pwfile="$cluster/password" >/dev/null
rm -- "$cluster/password"
"$pg_bin/pg_ctl" -D "$cluster/data" -l "$cluster/server.log" \
  -o "-h 127.0.0.1 -p $port -k $cluster" -w start >/dev/null
"$pg_bin/createdb" -h "$cluster" -p "$port" -U "$APPROVAL_DESK_DB_USER" approval_desk
"$@"
