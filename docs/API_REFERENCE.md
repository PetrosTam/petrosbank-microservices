# API reference

[Documentation index](README.md)

This guide is an overview, not an exhaustive or newly verified endpoint contract. See [Authentication](AUTHENTICATION.md) for token-related endpoints.

## API Gateway Routes

Base URL:

```text
http://localhost:8080
```

| Route | Target Service |
|---|---|
| `/api/v1/users/**` | User Service |
| `/api/v1/accounts/**` | Account Service |
| `/api/v1/transactions/**` | Transaction Service |

Example currently public endpoint (authorization review is planned):

```bash
curl http://localhost:8080/api/v1/users/accessAll
```

## Example API Flow

A typical banking flow:

```text
1. Register user
2. Login and receive access token + refresh token
3. Create bank account
4. Deposit money
5. Withdraw money
6. Create second account
7. Transfer money between accounts
8. Fetch transaction history
9. Use correlation ID to trace logs across services
```

## Monetary requests: required idempotency key

`POST /api/v1/transactions/deposit`, `/withdraw` and `/transfer` (all under `/api/v1/transactions`) require exactly one `Idempotency-Key` header. Generate a new UUID for each new monetary intent and persist it client-side before sending the request. Reuse that key and the same payload for a retry of the same intent. Keys are case-sensitive, 1–128 ASCII letters, digits or `._:-`, scoped to the authenticated customer across all three operations. Keys are not credentials.

Example with a valid access token and an owned account (disposable development data only):

```bash
curl -X POST http://localhost:8080/api/v1/transactions/deposit \
  -H "Authorization: Bearer $ACCESS_TOKEN" \
  -H 'Idempotency-Key: 8eef727f-98bd-4af3-b593-bfaacac85d5d' \
  -H 'Content-Type: application/json' \
  -d '{"accountNumber":123456,"amount":25.00,"description":"Example deposit"}'
```

- First committed request and matching retry: HTTP 201 with the original transaction ID and historical response, not the current balance.
- Same key with different operation, account, amount or description: HTTP 409 with `Idempotency key conflict.`
- Missing, repeated or malformed key: HTTP 400. Authentication and initial-execution authorization remain mandatory.
- A rejected or rolled-back operation leaves no completed idempotency record. A subsequent valid retry can execute. A changed key can create another transaction.

This is a breaking requirement for existing monetary clients. Pre-V3 requests cannot be deduplicated retrospectively. See [Transaction consistency](TRANSACTION_CONSISTENCY.md) for limitations.

### Structured Error Responses

Error responses include useful debugging metadata:

```json
{
  "errorCode": "NOT_FOUND",
  "errorMessage": "Account number does not exist: 9999999999",
  "errorDetails": "Account not found. Invalid Account.",
  "timestamp": "2026-06-29T15:46:44.018Z",
  "path": "/api/v1/transactions/balance/9999999999",
  "correlationId": "petros-transaction-duration-test"
}
```
