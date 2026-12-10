# Transaction consistency

[Documentation index](README.md)

## Monetary atomicity

The Transaction Service database is authoritative for money mutations. A deposit, withdrawal or transfer commits the balance changes and its transaction record in one database transaction. Invalid/insufficient operations roll back rather than leaving a pending row. PostgreSQL `INSERT ... ON CONFLICT DO NOTHING` initializes missing balance rows safely, then pessimistic write locks serialize mutations; transfers acquire distinct account rows in ascending account-number order before checking funds. The update path also checks the resulting balance under lock. Request amounts must fit NUMERIC(38,2) without rounding, and Flyway V2 prevents negative/null balances and nonpositive/null transaction amounts.

## Asynchronous delivery and projection

Transaction notification intents are persisted in the same PostgreSQL transaction as money and idempotency records, then delivered by the asynchronous outbox relay. See [Transactional outbox](TRANSACTIONAL_OUTBOX.md). Account Service remains an eventually consistent mirror. The current balance and a monotonically increasing projection version are persisted atomically with the monetary transaction in `balance_projection`. An independent relay uses versioned, idempotent internal HTTP updates and retries failures without holding monetary row locks during network I/O. See [Durable balance projection](BALANCE_PROJECTION.md). Zero balances are valid.

## HTTP idempotency

All public monetary POSTs require one `Idempotency-Key` header. The authenticated user ID and key form the PostgreSQL primary key. A versioned SHA-256 fingerprint binds operation, account numbers, exact cent amount and description. The reservation, balance changes, transaction record and serialized completed response commit in the same READ COMMITTED database transaction. Concurrent requests with the same key wait on the unique index; a matching retry returns HTTP 201 and the original response snapshot (including the historical balance), while a changed request returns 409. Replay is scoped to the original authenticated user, does not revalidate the historical account status, and never re-executes monetary operations, outbox insertion or projection-version advancement. Initial execution still runs all ownership checks. Failed or rolled-back operations do not consume the key. Keys are retained indefinitely in this implementation; retention, capacity management, response schema evolution and rate limiting require a separate policy. Use the same key and payload when a committed result is uncertain; a different key is a new intent. Requests executed before V3 have no idempotency record and must not be blindly retried. See [API reference](API_REFERENCE.md).

## Verification and limitations

Concurrency tests use independently committed PostgreSQL transactions in a disposable Testcontainers database, with account authorization and mirror transport mocked. The Docker smoke test exercises the real services. These tests are not a production load or distributed-failure certification.
