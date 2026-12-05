#!/usr/bin/env bash
set -euo pipefail

: "${APPROVAL_DESK_DB_URL:?Run this demo through bash scripts/with-postgres.sh}"
jar=${1:-target/approval-desk-0.1.0.jar}
tmp=$(mktemp -d /tmp/approval-desk-demo.XXXXXXXX)
server_pid=

cleanup() {
  local status=$?
  if (( status != 0 )) && [[ -f "$tmp/server.log" ]]; then
    tail -n 40 "$tmp/server.log" >&2
  fi
  if [[ -n "$server_pid" ]]; then
    kill "$server_pid" 2>/dev/null || true
    wait "$server_pid" 2>/dev/null || true
  fi
  rm -rf -- "$tmp"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

export APPROVAL_DESK_REQUESTER_PASSWORD APPROVAL_DESK_APPROVER_PASSWORD
APPROVAL_DESK_REQUESTER_PASSWORD=$(python3 -c 'import secrets; print(secrets.token_hex(24))')
APPROVAL_DESK_APPROVER_PASSWORD=$(python3 -c 'import secrets; print(secrets.token_hex(24))')
port=$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')
url="http://127.0.0.1:$port"
requester="requester:$APPROVAL_DESK_REQUESTER_PASSWORD"
approver="approver:$APPROVAL_DESK_APPROVER_PASSWORD"

java -jar "$jar" --server.port="$port" >"$tmp/server.log" 2>&1 &
server_pid=$!
ready=false
for (( attempt=0; attempt<50; attempt++ )); do
  if curl -fsS --max-time 2 -u "$requester" "$url/api/requests?limit=1" >/dev/null 2>&1; then
    ready=true
    break
  fi
  kill -0 "$server_pid" 2>/dev/null || break
  sleep 1
done
if [[ "$ready" != true ]]; then
  echo "Approval Desk did not become ready." >&2
  exit 1
fi

creation=$(curl -fsS --max-time 10 -u "$requester" -H 'Content-Type: application/json' \
  -d '{"title":"Replace meeting room display","details":"Synthetic equipment request"}' "$url/api/requests")
id=$(python3 -c 'import json,sys,uuid; print(uuid.UUID(json.load(sys.stdin)["id"]))' <<<"$creation")
echo "Created $id as requester."

decision=$(curl -fsS --max-time 10 -u "$approver" -H 'Content-Type: application/json' \
  -d '{"outcome":"APPROVED","note":"Approved for the next office refresh"}' "$url/api/requests/$id/decision")
python3 -c 'import json,sys; d=json.load(sys.stdin); assert d["status"] == "APPROVED" and d["decidedBy"] == "approver"; print("Decision:", d["status"], "by", d["decidedBy"])' <<<"$decision"

duplicate=$(curl -sS --max-time 10 -o /dev/null -w '%{http_code}' -u "$approver" -H 'Content-Type: application/json' \
  -d '{"outcome":"REJECTED"}' "$url/api/requests/$id/decision")
[[ "$duplicate" == 409 ]]
echo "A repeat decision returned HTTP $duplicate."
