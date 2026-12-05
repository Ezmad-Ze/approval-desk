# Architecture

1. Spring Security authenticates the HTTP Basic caller using one of two locally configured accounts. It blocks writes from the wrong role before the controller runs.
2. The controller validates the JSON or paging parameters. It gets the actor from the authenticated principal and restricts requester reads to rows they own.
3. The JDBC store binds parameters and reads or updates PostgreSQL. Flyway creates the request table and indexes on first startup.

A request row carries the actor and time for its creation and any final decision. The decision write updates the row only while it is pending, using a single `UPDATE ... WHERE status = 'PENDING' RETURNING ...`. PostgreSQL serializes competing updates to that row and rechecks the condition after the first transaction commits. The losing request returns HTTP 409 and the recorded actor, time and note remain those of the first successful request. A constraint also rejects inconsistent decision fields at the database boundary.

The local API uses two separate BCrypt-hashed credentials at runtime and creates no login session. It accepts JSON only for writes and provides no browser CORS access. HTTP Basic is appropriate for this loopback demo. External use would need transport security and a separate deployment and identity design. The two fixed accounts are role identities, so their audit fields cannot distinguish people who share one account. Request text is stored in PostgreSQL and visible to the approver; use synthetic examples during evaluation.

The test harness uses a disposable PostgreSQL 16 cluster and requests sent to a real embedded HTTP server. The demo starts a separately isolated database and runs against the packaged JAR. CI runs both on Ubuntu and macOS.
