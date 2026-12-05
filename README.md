# Approval Desk

Approval Desk is a Spring Boot and PostgreSQL API for a single team's internal requests. A requester can submit and track a request. An approver can approve or reject it once. The API records both actors and timestamps so the team can see what was decided.

## Run locally

Install Java 21, Maven 3.6.3+, PostgreSQL 16 server tools, Python 3 and curl. PostgreSQL needs to be available locally. The bundled scripts create disposable clusters without using any existing database.

```sh
bash scripts/with-postgres.sh mvn -B clean verify
bash scripts/with-postgres.sh bash scripts/demo.sh
```

The first command starts a temporary PostgreSQL cluster, applies the real Flyway migration and runs the HTTP integration tests. The second starts a fresh cluster and the built JAR, submits an equipment request, approves it and checks that a repeat decision returns HTTP 409. Each command cleans up its cluster. Set `PG_BINDIR` to the directory containing `initdb` if your `pg_config` points to a different version. On Homebrew use `export PG_BINDIR="$(brew --prefix postgresql@16)/bin"`.

For a persistent local instance, provision a dedicated PostgreSQL database and account with rights to migrate that database. Supply the JDBC URL and credentials through your shell or local secret manager.

| Environment variable | Value |
|---|---|
| `APPROVAL_DESK_DB_URL` | Such as `jdbc:postgresql://127.0.0.1:5432/approval_desk` |
| `APPROVAL_DESK_DB_USER` | Your dedicated database username |
| `APPROVAL_DESK_DB_PASSWORD` | Your database password |
| `APPROVAL_DESK_REQUESTER_PASSWORD` | Password for `requester` |
| `APPROVAL_DESK_APPROVER_PASSWORD` | Different password for `approver` |

Both role passwords are required, must be at least 12 characters and must fit within 72 UTF-8 bytes. Run `java -jar target/approval-desk-0.1.0.jar`. The server listens on `127.0.0.1:8080` by default. HTTP Basic credentials travel with each request. Keep the default loopback binding for plain HTTP and use this version with synthetic data while evaluating it.

## Use the API

The examples assume the persistent local instance is running. When curl prompts, use the password for the indicated account.

```sh
curl --fail-with-body -u requester \
  -H 'Content-Type: application/json' \
  -d '{"title":"Replace meeting room display","details":"The equipment refresh is scheduled for next month."}' \
  http://127.0.0.1:8080/api/requests

curl --fail-with-body -u approver 'http://127.0.0.1:8080/api/requests?limit=10'
```

Set `request_id` to the `id` in the create response, then record a decision.

```sh
request_id='<id from create response>'
curl --fail-with-body -u approver \
  -H 'Content-Type: application/json' \
  -d '{"outcome":"APPROVED","note":"Approved for next month."}' \
  "http://127.0.0.1:8080/api/requests/$request_id/decision"

curl --fail-with-body -u requester "http://127.0.0.1:8080/api/requests/$request_id"
```

| Method and path | Role | Result |
|---|---|---|
| `POST /api/requests` | Requester | `201`, pending request and a `Location` header |
| `GET /api/requests` | Requester / approver | `200`, own requests or all team requests, respectively, newest first |
| `GET /api/requests/{id}` | Requester / approver | `200` if visible, otherwise `404` |
| `POST /api/requests/{id}/decision` | Approver | `200`, final decision; `409` if already decided |

Title and details are required and limited to 120 and 2,000 characters. Outcome is `APPROVED` or `REJECTED`; the optional note is limited to 500 characters. Unknown JSON fields are rejected. List parameters default to `offset=0` and `limit=25`, with a maximum limit of 50. Invalid input returns `400`, missing or invalid credentials return `401`, requests made with the wrong role return `403`, and writes with unsupported media types return `415`.

See [architecture](docs/architecture.md), [scope](docs/roadmap.md), and the [changelog](CHANGELOG.md).
