# API reference

[Documentation index](README.md)

This is a source-derived reference for all 23 controller method mappings at Commit 74 (22 under customer API namespaces and one service-only route). Examples are synthetic. It is not a generated OpenAPI contract or a new live HTTP test. Base Gateway URL: `http://localhost:8080`. The three public route prefixes are `/api/v1/users/**`, `/api/v1/accounts/**` and `/api/v1/transactions/**`. The Gateway does not route `/internal/**` and strips inbound `X-PetrosBank-Internal-Token` headers. The owning service enforces authorization.

## Authentication conventions

Public routes do not need an access JWT; refresh/logout require the refresh credential in the body. Protected customer operations require `Authorization: Bearer <access-token>` with a matching Redis active session. Ownership and role checks still apply. The service-only credential is separate from the JWT signing key. See [Authentication](AUTHENTICATION.md) and [Authorization](AUTHORIZATION.md).

## User routes

| Method | Path | Access | Request | Success |
|---|---|---|---|---|
| POST | `/api/v1/users/register` | Public | Registration body | 201 UserRegistrationResponse |
| POST | `/api/v1/users/login` | Public | email, password | 200 AuthResponse |
| POST | `/api/v1/users/refresh-token` | Refresh credential | refreshToken | 200 AuthResponse |
| POST | `/api/v1/users/logout` | Refresh credential | refreshToken | 204 |
| GET | `/api/v1/users/{id}` | Owner, USER or ADMIN role | User ID | 200 UserDTO |
| PUT | `/api/v1/users/{id}` | Owner, USER or ADMIN role | firstName, lastName, phone | 200 UserDTO |
| GET | `/api/v1/users/accessAll` | Public demonstration | None | 200 text |
| GET | `/api/v1/users/adminAccess` | ADMIN | None | 200 text |

Registration requires nonblank firstName, lastName, email, password and phone, with email validation. Roles may be omitted/empty or contain only `ROLE_USER`; privileged role requests are rejected (403). Profile updates do not accept role changes. The refresh credential is nonblank, at most 512 characters. AuthResponse contains accessToken, refreshToken, email, roles and expiration; login/refresh set `Cache-Control: no-store`. Replace both tokens after refresh. See the [complete token lifecycle](AUTHENTICATION.md).

## Account routes

| Method | Path | Access | Request | Success |
|---|---|---|---|---|
| POST | `/api/v1/accounts` | Authenticated | accountType, accountName | 201 AccountDto |
| GET | `/api/v1/accounts/me/{accountNumber}` | Owner | Account number | 200 AccountDetailsDto |
| GET | `/api/v1/accounts/{accountNumber}` | Owner | Account number | 200 AccountDetailsDto |
| GET | `/api/v1/accounts/validate-transfer` | Direct service call: JWT + internal credential | fromAccountNumber, toAccountNumber, userId query parameters | 200 TransferValidationResponse |
| PUT | `/api/v1/accounts/{accountNumber}` | Direct legacy service call: JWT + internal credential | Projection body | 200 AccountDto |
| GET | `/api/v1/accounts/me` | Authenticated owner | None | 200 AccountDetailsDto array |
| GET | `/api/v1/accounts/{accountNumber}/status` | Owner | Account number | 200 AccountDetailsDto |
| DELETE | `/api/v1/accounts/{accountNumber}` | ADMIN | Account number | 200 AccountResponse |
| PUT | `/api/v1/accounts/{accountNumber}/status` | ADMIN | Account number (freezes account) | 200 AccountDto |

`accountType` is required: `SAVINGS`, `CHECKING` or `BUSINESS`. `accountName` is optional at DTO level, maximum 100 characters. AccountDto contains accountNumber, userId, email, type, status and accountName. AccountDetailsDto contains accountNumber, userId, type, status, accountName, projected balance and createdAt. Account balances are mirrors, not the monetary source of truth. Administrative deletion is not a coordinated cross-service account lifecycle or ledger reconciliation operation. Use only disposable data.

## Transaction routes

| Method | Path | Access | Request | Success |
|---|---|---|---|---|
| POST | `/api/v1/transactions/deposit` | Authenticated, owned active account on initial execution | TransactionRequest + idempotency key | 201 TransactionResponse |
| POST | `/api/v1/transactions/withdraw` | Authenticated, owned active account on initial execution | TransactionRequest + idempotency key | 201 TransactionResponse |
| POST | `/api/v1/transactions/transfer` | Authenticated, owned active source and valid destination on initial execution | TransferRequest + idempotency key | 201 TransactionResponse |
| GET | `/api/v1/transactions/account/{accountNumber}` | Owned active account | Account number | 200 TransactionInfo array |
| GET | `/api/v1/transactions/balance/{accountNumber}` | Owned active account | Account number | 200 AccountBalanceInfo |

TransactionRequest requires positive accountNumber, amount of at least 0.01 with at most 36 integer and two fractional digits, and non-null description (maximum 255 characters). TransferRequest uses positive, distinct fromAccountNumber and toAccountNumber with the same amount/description constraints. Business limits, funds and authorization can reject otherwise valid DTOs. TransactionResponse includes transactionId, fromAccountNumber, toAccountNumber, amount, type, status, description, timestamp and historical accountBalance. TransactionInfo includes createdAt and updatedAt; AccountBalanceInfo contains accountNumber, balance and lastUpdated. A valid account with no authoritative balance row yet can return 404 on transaction history/balance reads; creating an account does not itself create that row.

## Internal projection route

| Method | Path | Access | Request | Success |
|---|---|---|---|---|
| PUT | `/internal/v1/balance-projections/{accountNumber}` | Direct Account Service, internal credential only | Projection body | 200 AccountDto |

The projection body has accountNumber matching the URL, balance at least 0.00 (maximum 36 integer and two fractional digits), and positive projectionVersion. The credential header is `X-PetrosBank-Internal-Token`. Missing/invalid credential is denied; conflicting equal versions return 409. This is a relay contract, not a client API. Do not manually inject credentials or arbitrary projections into retained data. See [Balance projection](BALANCE_PROJECTION.md).

## Example API flow (PowerShell 7)

Run against a fresh base Compose development stack or the loopback Gateway port-forward in the [local Kubernetes tutorial](LOCAL_KUBERNETES_TUTORIAL.md), with SMTP disabled. The following example creates synthetic data and one real local deposit; do not run against retained customer data. It does not automatically retry an ambiguous monetary request. Keep the generated key and exact request body for a deliberate retry.

```powershell
$base = 'http://localhost:8080/api/v1'
$email = "demo-$([guid]::NewGuid().ToString('N'))@example.invalid"
$password = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
$registration = @{firstName='Demo'; lastName='Customer'; email=$email; password=$password; phone='99999999'}
$user = Invoke-RestMethod -Method Post -Uri "$base/users/register" -ContentType 'application/json' -Body ($registration | ConvertTo-Json -Compress)
$auth = Invoke-RestMethod -Method Post -Uri "$base/users/login" -ContentType 'application/json' -Body (@{email=$email; password=$password} | ConvertTo-Json -Compress)
$headers = @{Authorization="Bearer $($auth.accessToken)"}
$account = Invoke-RestMethod -Method Post -Uri "$base/accounts" -Headers $headers -ContentType 'application/json' -Body '{"accountType":"SAVINGS","accountName":"Demo"}'
$key = [guid]::NewGuid().ToString()
$moneyHeaders = $headers.Clone()
$moneyHeaders['Idempotency-Key'] = $key
$body = @{accountNumber=$account.accountNumber; amount=25.50; description='Synthetic deposit'} | ConvertTo-Json -Compress
$deposit = Invoke-RestMethod -Method Post -Uri "$base/transactions/deposit" -Headers $moneyHeaders -ContentType 'application/json' -Body $body
Invoke-RestMethod -Uri "$base/transactions/balance/$($account.accountNumber)" -Headers $headers
```

Expected first successful deposit: 201 and authoritative balance 25.50 on the new account. If routing is not ready, wait and check Eureka/health before submitting mutations; do not repeatedly create accounts. Do not print tokens or credentials. Refresh or log out using the documented flow. For withdrawal use the same body shape and a new intent key; for transfer use a second valid account and the TransferRequest shape.

## Interactive API documentation

The User, Account and Transaction services provide Springdoc endpoints on their direct development ports (8081, 8082 and 8083): `/swagger-ui/index.html` and `/v3/api-docs`. These are not Gateway routes. The generated specification does not replace the ownership, internal credential and idempotency semantics in this guide. Do not expose Swagger or direct service ports publicly.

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

## Error status reference

These are documented controller/exception-handler outcomes, not an exhaustive contract for every possible HTTP failure. Inspect the error body as well as status; for example, 409 does not always mean an idempotency conflict.

| Status | Examples |
|---|---|
| 400 | DTO validation failure; invalid monetary request or missing/malformed idempotency key; projection account mismatch |
| 401 | Invalid/expired access JWT or session, invalid login/refresh credential |
| 403 | Privileged registration role, ownership or role denial, missing/invalid internal credential |
| 404 | Unknown user/account or missing authoritative balance row |
| 409 | Duplicate registration, account limit, insufficient funds, idempotency conflict or conflicting projection version |
| 422 | Inactive account reported by the Account Service transfer validation path |
| 503 | Authentication-service or downstream-service unavailability; Gateway may also report unavailable discovery routes |
| 500 | Unexpected exception |

## Structured error responses

Illustrative controller error response (authentication filters may return a different, smaller error body):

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
