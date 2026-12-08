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
