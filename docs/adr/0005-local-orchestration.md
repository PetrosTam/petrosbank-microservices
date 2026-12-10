# ADR 0005 - Eureka with isolated Kubernetes and Helm

[Decision index](README.md)

Status: adopted in the Commit 74 baseline (retrospective record).

## Context

Existing Gateway and Feign clients rely on Eureka; the project needs repeatable local orchestration without replacing its working service-discovery model.

## Decision

Retain Eureka pod-IP registration and use Kubernetes DNS for stable infrastructure endpoints. Package the validated native resources in a standalone Helm chart with staged startup and schema checks. Keep Compose as a separate deployment option.

## Alternatives considered

Kubernetes-native discovery could remove Eureka but requires coordinated application/routing changes. Independent chart resource definitions would risk drift without parity checks.

## Consequences

Two discovery layers remain. Fixed service names require one release per namespace. Single replicas and local storage do not guarantee HA. Chart rollback does not roll back monetary state.

## Evidence and related documentation

[Kubernetes](../KUBERNETES.md), [Helm chart](../../helm/petrosbank/README.md). Commit 74 verified native and Helm deployments, upgrade, rollback and recovery.
