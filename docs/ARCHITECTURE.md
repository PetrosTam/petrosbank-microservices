# Architecture

[Documentation index](README.md)

## System boundaries

PetrosBank is a local banking backend with six Java applications. Four business services own separate PostgreSQL databases; no cross-database atomic transaction is claimed. The Gateway routes only the three customer API namespaces. Eureka supplies service discovery for Gateway and Feign in both Compose and Kubernetes.

| Component | Port | Data ownership and responsibility |
|---|---:|---|
| API Gateway | 8080 | Routes User, Account and Transaction API requests; strips the internal credential header |
| User Service | 8081 | User DB: users, roles and refresh token families; Redis active sessions |
| Account Service | 8082 | Account DB: account metadata, ownership, status and versioned balance mirror |
| Transaction Service | 8083 | Transaction DB: authoritative balances, transaction records, idempotency, outbox and projection intent |
| Notification Service | 8084 | Notification DB: Kafka event receipts and durable email intents |
| Eureka Server | 8761 | Service registration/discovery; no business database |
| Kafka (KRaft) | 9092 host / 29092 internal | Application event transport, single broker/controller |
| PostgreSQL | 5433–5436 host / 5432 internal | Four independent service databases |
| Redis | 6379 host/internal | Password-protected active sessions; local AOF persistence |

Ports in the table are development application ports; Kubernetes Services are internal and host access requires explicit loopback port-forwarding.

## System diagram

See the [current system diagram](../README.md#architecture) for the application, storage and messaging relationships. The diagrams below focus on individual boundaries; they are editable Mermaid source, rendered by GitHub.

## Request and delivery flows

1. A client logs in through Gateway → User Service. User Service creates a refresh family and Redis active-session marker. User, Account and Transaction validate signed access tokens and the active marker.
2. A customer monetary request goes through Gateway → Transaction Service. Feign calls Account Service for authorization and account validation. Transaction Service changes its own authoritative balance and transaction record under database locks and persists idempotency, outbox and projection state atomically.
3. An asynchronous outbox relay publishes the stored event to Kafka; Notification Service reserves its identity and persists one durable inbox intent. A separate worker retries SMTP independently of Kafka receipt.
4. A separate projection relay sends versioned internal HTTP updates to Account Service. That mirror can lag; stale versions are harmless and conflicting equal versions are rejected. The projection is not a second monetary mutation.
5. User and Account notification producers still publish directly; their event intents do not have the transactional outbox guarantee of monetary events.

See [Authentication](AUTHENTICATION.md), [Authorization](AUTHORIZATION.md), [Transaction consistency](TRANSACTION_CONSISTENCY.md), [Transactional outbox](TRANSACTIONAL_OUTBOX.md), [Notification inbox](NOTIFICATION_INBOX.md) and [Balance projection](BALANCE_PROJECTION.md).

## Authentication lifecycle

```mermaid
sequenceDiagram
    participant C as Client
    participant G as Gateway
    participant U as User Service
    participant D as User PostgreSQL
    participant R as Redis
    participant S as Resource service
    C->>G: Login credentials
    G->>U: POST login
    U->>D: Authenticate, lock user, revoke previous family, store refresh digest
    U->>R: Revoke previous marker, activate new session
    Note over U,R: Cross-store operations are not atomic
    D-->>U: DB transaction committed
    U-->>G: Access JWT and refresh token
    G-->>C: Token pair
    C->>G: Protected request with access JWT
    G->>S: Route request
    S->>S: Validate signature, claims and expiry
    S->>R: Check active session marker
    R-->>S: Matching user ID or denial
    S-->>G: Authorized result or rejection
    G-->>C: Response
    C->>G: Refresh token
    G->>U: POST refresh-token
    U->>D: Lock user and find token digest
    alt Active unused refresh token
        U->>R: Verify existing marker
        U->>D: Consume old digest, store new digest with same family expiry
        U-->>G: New token pair after commit
        G-->>C: Replace both tokens
    else Known consumed or expired token
        U->>R: Delete affected family marker
        U->>D: Revoke family
        U-->>G: HTTP 401
        G-->>C: Reauthenticate
    end
    C->>G: Logout with refresh token
    G->>U: POST logout
    U->>R: Delete family marker under user lock
    U->>D: Revoke family
    U-->>G: HTTP 204 after commit
    G-->>C: Logout complete
```

Simplified successful login, protected request, rotation/replay and logout paths. Resource service means User, Account or Transaction. The logout lock is acquired in PostgreSQL before Redis deletion; login revocation and marker activation are interleaved with database changes. Unknown refresh tokens are rejected without revoking an unrelated family. Redis lookup errors deny access; already in-flight operations are not cancelled. See [Authentication](AUTHENTICATION.md) for exact semantics.

## Monetary transaction lifecycle

```mermaid
sequenceDiagram
    participant C as Client
    participant G as Gateway
    participant T as Transaction Service
    participant A as Account Service
    participant D as Transaction PostgreSQL
    participant K as Kafka
    participant N as Notification Service
    participant I as Notification PostgreSQL
    C->>G: Monetary POST with JWT and Idempotency-Key
    G->>T: Forward request and JWT
    T->>T: Verify JWT, session and request
    T->>D: Reserve user ID and key in READ COMMITTED transaction
    alt Matching committed replay
        D-->>T: Original stored response
        T-->>G: HTTP 201 historical result
    else Conflicting fingerprint
        T-->>G: HTTP 409, no mutation
    else New intent
        T->>A: Validate account ownership and status via Feign
        A-->>T: Authorized account metadata
        T->>D: Lock authoritative rows in deterministic order
        T->>D: Persist balances, transaction, outbox, projection and response
        Note over T,D: One atomic DB commit or rollback
        T-->>G: HTTP 201 after commit
    end
    G-->>C: Monetary response
    par Outbox relay on committed state
        T->>D: Read due outbox event
        T->>K: Publish stable event ID
        K-->>T: Broker acknowledgement
        T->>D: Mark publication
        K->>N: Deliver event
        N->>I: Atomically reserve ID and persist inbox
        Note over N,I: Separate worker retries SMTP
    and Independent projection relay
        T->>D: Read due versioned balance intent
        T->>A: Internal credential and versioned snapshot
        A->>A: Lock account, apply version fencing
        A-->>T: Acknowledge accepted or stale version
        T->>D: Mark only matching delivered version
    end
```

The asynchronous branches represent independent workers for new committed intents, not side effects of a matching replay or rejected request. Their timing relative to the HTTP response is not guaranteed. Invalid requests and insufficient funds roll back; a failed network publication leaves a retryable intent. Account validation is not part of a cross-database atomic transaction. See [Transaction consistency](TRANSACTION_CONSISTENCY.md) and [Balance projection](BALANCE_PROJECTION.md).

## Deployment and diagnostics

- Docker Compose: local loopback ports, four PostgreSQL 18.7 databases, Kafka 4.4.0 KRaft and Redis 8.12.2-alpine. The optional monitoring and tracing overlays add three containers.
- Kubernetes: six Java Deployments, six infrastructure StatefulSets and six persistent claims; the Helm observability profile adds Jaeger, Prometheus and Grafana with two additional claims. Eureka registers pod identities/IP addresses.
- The default web management exposure is health only, with details hidden. The opt-in management listener uses port 9091 for health/Prometheus. OpenTelemetry exports traces to Jaeger; correlation IDs remain separate from trace and span IDs.
- The full stack is single-node and uses local storage and development credentials. ClusterIP is not network isolation; production-grade TLS, secret distribution, database replication and HA are out of scope.

See [Kubernetes](KUBERNETES.md), [Observability](OBSERVABILITY.md), [Configuration](CONFIGURATION.md) and the [verified test results](TESTING.md).

## Kubernetes deployment profile

```mermaid
flowchart TB
    Client[Local developer] -->|Loopback port-forward| GW[API Gateway]
    subgraph Cluster[Disposable single-node kind cluster]
        subgraph NS[Dedicated namespace - one Helm release]
            GW --> Apps[User, Account and Transaction Deployments]
            Apps --> DB[(Four PostgreSQL StatefulSets)]
            Apps --> Redis[(Redis StatefulSet)]
            Apps --> Kafka[(Kafka StatefulSet)]
            Kafka --> Notify[Notification Deployment]
            Notify --> DB
            GW -. discovery .-> Eureka[Eureka Deployment]
            Apps -. discovery .-> Eureka
            Notify -. registration .-> Eureka
            Conf[ConfigMap and external runtime Secret] -. configuration .-> Apps
            Conf -. configuration .-> GW
            Conf -. configuration .-> Notify
            subgraph Obs[Optional observability profile]
                Metrics[Six metrics Services on 9091] --> Prom[Prometheus StatefulSet]
                Graf[Grafana StatefulSet] -->|Queries| Prom
                Agent[Agent in six Java pods] -->|OTLP HTTP| Jaeger[Jaeger Deployment]
            end
            GW -. metrics .-> Metrics
            Apps -. metrics .-> Metrics
            Notify -. metrics .-> Metrics
            Eureka -. metrics .-> Metrics
            DB --- PVC[(Six banking PVCs)]
            Redis --- PVC
            Kafka --- PVC
            Prom --- MPVC[(Two monitoring PVCs)]
            Graf --- MPVC
        end
    end
```

Grouped database and PVC nodes indicate separate per-service volumes, not a shared database or shared claim. Prometheus scrapes six management Services; the arrows represent metric data flow. In the full profile there are seven Deployments, eight StatefulSets, 27 internal Services, three ConfigMaps and eight bound PVCs. The agent init containers are not additional pods. Jaeger has no durable trace volume. See [local tutorial](LOCAL_KUBERNETES_TUTORIAL.md), [chart guide](../helm/petrosbank/README.md) and [resilience scenarios](RESILIENCE.md).

## Historical diagram

The following image describes the earlier topology (including ZooKeeper and older security configuration). It is retained for historical reference only; it does not represent current data ownership, KRaft, Redis, reliable delivery, monitoring or Kubernetes.

[Open the historical PNG (not current topology)](assets/banking-app-architecture.png). For design rationale, see [architecture decision records](adr/README.md).
