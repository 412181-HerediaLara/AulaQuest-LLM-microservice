---
slug: micro-to-micro-calls-with-a-service-token
title: Micro-to-micro calls with a service token
description: How a service requests, caches and sends its own client_credentials token, declares offers/needs
  in the compose registry, keeps the per-environment grant, and sends organization_id.
when_to_use: 'Use when a service calls another microservice: client_credentials, scope and audience, offers/needs
  in registry/services.yml, Users grant, ?organization_id=, or 400/401/403 invalid-audience.'
stack: java
type: skill
owning_team: Identidad y Usuarios
version: 2
tags:
- audience
- client-credentials
- gateway
- grants
- http
- microservices
- offers
- organization
- registry
- resilience
- scope
- service-token
---

## Rule

A service never forwards the caller's identity. When it needs another microservice it asks for its **own** `client_credentials` token — one per destination — and calls through the Gateway; the scope must be declared by the callee in `offers` and by the caller in `needs` in the compose registry, and the caller's client must hold that grant in the environment. The token names the destination in `aud` and the operation in `scope`. If the call touches organization data, send `?organization_id=` with the organization of the persisted row or the validated context: the Gateway never sends `X-Organization-Id` on a service token.

## Registry and grant: two places that must agree

1. **The registry.** In `tpi-system-compose/registry/services.yml`, the callee lists the scope in `offers` and the caller lists it in `needs`. A scope the callee does not offer cannot be used; do not invent one on the caller side.
2. **The grant in Users, per environment.** The caller's service client must actually hold the scope. On an empty database Users seeds the clients and grants from `registry/generated/clients.txt`. On an environment that already runs, update the existing grant in place.

Run `scripts/render-registry.sh` and its `--check`; commit `services.yml` with the regenerated files. A scope-only change never justifies re-running `scripts/seed-service-client-v2.sh`: that deletes and recreates the client and rotates its secret. If the credential itself must rotate, change it in Vault, not the grant. `clients.txt` is generated; never edit it by hand. A manual grant that is not in the registry is lost the next time the environment starts empty.

`users.authz.read` is the scope every permission consumer needs.

## Request the token

`POST {gateway}/api/users/public/auth/token` with `{clientId, clientSecret, grantType: client_credentials, scope, audience}`. `audience` is mandatory and must name the target service (`users-service`, `llm-service`, …): without it the token is not issued (`400`), and a token whose `aud` does not match the destination is rejected with `403 invalid-audience`.

- **Cache the token per (audience, scope) until `exp`**, with a few seconds of skew, in memory. One token per request adds a round trip per call; reusing a token for another destination is a 403.
- Read `clientId`/`clientSecret` from configuration bound to Vault files — see [[typed-configuration-env-vars-and-secret-files]]. Never a literal, a log line or the compose file.
- On `401` the token expired: request it once more, never loop. On `403` the scope or the audience is wrong: do not retry.

## Make the call

- Base URL is the Gateway (`app.gateway-url`): `{gateway}/api/{target}/...`. Never a peer host, a container name or a fixed port, even if Eureka showed it: the Gateway is the only door that validates your token and balances.
- Use the Spring-managed `RestClient.Builder`/`WebClient.Builder` so `traceparent` propagates, and forward the `X-Request-Id` you received. One id crosses the whole chain.
- Timeout **3 s**; retry **GET only** (so your GETs must be idempotent); breaker opens at 50% failures over 20 calls. Long operations are async, not a longer timeout.
- Send `Authorization: Bearer <token>`; never the cookie, never `X-User-*` (the Gateway strips them anyway). A write is not retried by the client; when the peer's contract defines an `Idempotency-Key`, follow it.
- **Organization:** when the call reads or writes an organization's row, send `?organization_id=<uuid>` built from the persisted row or the validated context. The Gateway strips `X-Organization-Id` from service tokens, so the query parameter is the only channel; never take the organization from the request body, a slug, a default or TUP.
- **Delegation:** if the action is attributed to a person, request the token with `on_behalf_of: <user-uuid>`; the Gateway injects `X-Delegated-User` on the private service-token request. The callee trusts it only because the token is a verified service token. It identifies the actor, not their permissions; a service-only call sends no delegated user.

## When there is no user behind it

A scheduled job or a Kafka consumer is a valid origin: there is no incoming identity to forward. Do not invent `X-User-*`; generate a well-formed `X-Request-Id`, request the token and call. Resolve the organization from the persisted row or event you are processing and send it as `?organization_id=`. The peer sees `X-Principal-Type: service` and decides with the scope.

## On the receiving side

A service-only endpoint is protected with `@PreAuthorize("hasRole('MS')")` and checks the scope; a mixed one checks the roles it needs and treats `MS` explicitly. Remember an endpoint with no annotation accepts **any** authenticated principal, service tokens included. The caller's scopes arrive in `X-Service-Scopes` (the `MS` role first).

**authz-starter 0.1.0 limitation:** `service` and `assessment` principals are excluded before `@RequirePermission` is evaluated. `PermissionEvaluator.require` returns early for `identity.excluded()`, and `AuthzIdentity` marks those types as excluded. As a result, `AUTHZ_MODE=on` does **not** prove M2M authorization, and a service token does not evaluate a person permission. An endpoint reachable by a service must require its own scope (`hasRole('MS')` plus the scope) and validate the organization; a delegated action must use `requireDelegatedActor`. Add an allowed/denied test with a real service token for every M2M endpoint.

## Failures you will see

| Symptom | Cause | Fix |
|---|---|---|
| `400` from `/auth/token` | Missing or invalid `audience` or `scope` | Send the target's `audience` and a scope it offers |
| `400 "Scope 'x' is not allowed for this client"` | The grant is missing in this environment | Add the scope to `needs` and have the platform owner update the grant in place |
| `TOKEN_FAILURE_BACKOFF_OPENED audience=...` | Repeated token failures; the provider stops asking for a while | Fix the grant; the backoff closes by itself |
| `401` from the token endpoint or the peer | Expired token, wrong secret, or a person token used for a service call | Request the callee's audience with `client_credentials`; retry once on `401` |
| `403 invalid-audience` at the Gateway | The token was issued for another destination | Request a token whose `aud` is the target |
| `403` from the peer | Token lacks the scope the endpoint requires, or the delegated person lacks the permission | Compare the endpoint's scope with `needs`; check the person's permissions |
| `404` from the peer | Missing `?organization_id=`, or the row belongs to another organization | Send the row's or context's organization; never fall back to TUP |
| `503` at about 3 s through the Gateway | Gateway time limiter cut a slow call | Measure the callee; ask for a per-service gateway timeout if legitimate |
| Works locally, fails on the server | The server's Users has older grants | Compare `clients.txt` with the environment's grants |

Never translate a peer's 401/403 into 500. A `503` with `Retry-After` means retry; never send the user to log in again.

## Verify before claiming it works

Round-trip against a real platform: a diagnostic endpoint that requests the token and calls a private endpoint of the peer, with `tpi-system-compose/skills/integrate-micro-gateway/scripts/test-round-trip.sh`. Include a service-token call with the destination's `audience`, the required `scope` and `?organization_id=`; print only the status and `problem+json` `type`, never the token. Mock the token endpoint with WireMock for unit tests; a test that mocks only the peer proves nothing about `aud` or scope.

## See also

- [[tpi-adopt-permissions]] — the permission side of `authz-starter`, including the service/assessment bypass.
- [[tpi-adopt-organizations]] — organization scoping, `?organization_id=` and event rules.
- [[api-gateway-contract-for-services-behind-it]] — the Gateway contract (headers, errors, limits).

