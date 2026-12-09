# Architecture

[Documentation index](README.md)

## Overview

This project demonstrates a modular banking backend using a microservices architecture.

The system includes separate services for users, accounts, transactions, notifications, service discovery, and API gateway routing. Each main business service owns its own PostgreSQL database and communicates through REST APIs and Kafka events.

The project includes practical enterprise backend features such as:

- Central API Gateway entry point
- Eureka service discovery
- JWT authentication
- Refresh token authentication flow
- Role-based endpoint protection
- Per-service PostgreSQL databases
- Kafka-based event communication
- Correlation ID propagation
- Request and response tracing logs
- Request duration logging
- Consistent structured error responses
- Spring Boot Actuator health and info metadata
- Docker Compose local infrastructure

## System diagram

![System Architecture](assets/banking-app-architecture.png)

## Services

| Service | Port | Responsibility |
|---|---:|---|
| API Gateway | `8080` | Central entry point and route forwarding |
| User Service | `8081` | Registration, login, JWT issuance, refresh tokens, user profiles |
| Account Service | `8082` | Account creation, account limits, account status, balance ownership |
| Transaction Service | `8083` | Deposits, withdrawals, transfers, balance lookup, transaction history |
| Notification Service | `8084` | Consumes Kafka events and prepares notification workflows |
| Eureka Server | `8761` | Service registry and discovery |
| Kafka (KRaft) | `9092` / `29092` internal | Event streaming |
| PostgreSQL Databases | 5433-5436 (host) | Separate database per service |

## Tech Stack

### Backend

- Java 25 LTS
- Spring Boot 4.2.0 / Spring Cloud 2026.0.0
- Spring Security
- Spring Cloud Gateway
- Spring Cloud Netflix Eureka
- Spring Data JPA
- Hibernate
- Maven

### Authentication

- JWT access tokens
- Refresh tokens
- Role-based access control

### Data

- PostgreSQL
- Database-per-service pattern
- Flyway versioned migrations per database-backed service

### Messaging

- Apache Kafka
- KRaft combined broker/controller (single-node development topology)
- Spring Kafka

### Infrastructure

- Docker
- Docker Compose
- Eureka Service Discovery
- API Gateway

### Observability

- Spring Boot Actuator
- Health endpoints
- Info metadata
- Correlation ID logging
- Request duration logging
- Structured error responses

Redis 8.12 stores password-protected active session markers, checked by all three resource services; the authentication protocol is described in [Authentication](AUTHENTICATION.md). The diagram represents the historical baseline topology, not the current KRaft deployment. See [Roadmap](ROADMAP.md) for future changes.
