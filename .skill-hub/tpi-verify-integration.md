---
slug: tpi-verify-integration
title: TPI end-to-end integration verification
description: 'Prove a TPI integration through the real gateway: integrated develop stack, per-account
  organization, allow/deny matrix, service-token checks, event contracts and browser evidence.'
when_to_use: Use when asked to probar, validar, smoke or verificar la integración, check permissions or
  organizations, a second org, a service token, an M2M matrix, Kafka headers, or evidence before a PR/rollout.
stack: shared
type: skill
owning_team: Identidad y Usuarios
version: 2
tags:
- E2E
- M2M
- TPI
- gateway
- smoke
- verification
---

## Rule

Unit tests prove the code; this proves the deployment: gateway, Users, catalogue, grants and your service together. A
direct call to the service or a mocked gateway is not evidence. Run against the **integrated stack of develop** (or a
staged copy with the same SHAs), not a lone branch: the release deploys the set of develop. Record the SHA of every
service involved.

Talk to the person in their language; the evidence table can stay as the script prints it.

## 1. Preconditions

- The stack is the integrated develop stack (or a staged copy with the same SHAs); note each SHA.
- Users has the catalogue that contains your codes, and your client has `users.authz.read` and every M2M scope you need.
- Test accounts per pack: at least one that **should** be allowed (teacher, gestor or admin) and one that **should not**
  (student). For organization data, an account of a **second** organization too. Use the dedicated QA accounts of the
  environment; never personal accounts or accounts another person is using.
- The second organization and its accounts are created in **staging**, with empty volumes and the same SHAs. Production
  keeps only TUP and the dedicated rollout accounts.

## 2. Gateway matrix (scripted)

Write a `checks.json` with the endpoints from your equivalence table (`tpi-adopt-permissions` step 1): for each
endpoint, one allowed account → 2xx, one denied account → 403, and, for organization data, the other organization's
account → 404 (the same body as a missing row). Add `GET /api/<segment>/public/ping` → 200.

```json
{
  "organization_slug": "tup",
  "accounts": {
    "teacher": {"email_env": "SMOKE_TEACHER_EMAIL", "password_env": "SMOKE_TEACHER_PASSWORD"},
    "student": {"email_env": "SMOKE_STUDENT_EMAIL", "password_env": "SMOKE_STUDENT_PASSWORD"},
    "other_org": {"email_env": "SMOKE_OTHER_EMAIL", "password_env": "SMOKE_OTHER_PASSWORD", "organization_slug": "other-org"}
  },
  "checks": [
    {"account": null, "method": "GET", "path": "/api/community/public/ping", "expect": 200},
    {"account": "teacher", "method": "GET", "path": "/api/community/forums", "expect": 200},
    {"account": "student", "method": "POST", "path": "/api/community/forums", "body": {}, "expect": 403},
    {"account": "other_org", "method": "GET", "path": "/api/community/forums/{id}", "expect": 404, "expect_type": "route-not-found"}
  ]
}
```

`organization_slug` may be global or per account; the account value wins. The script logs in **once per account** and
reuses the session: Users rate-limits logins and second-factor challenges (429). If you hit 429, wait the full window
before a single retry; parallel testers on the same accounts must take turns.

### Service-token checks

Add `service_checks` to prove the M2M boundary without a person session. Set `organization_id_env` (or
`organization_id`) at the top level or per check; `{organization_id}` in the path is replaced with it:

```json
{
  "service_checks": [
    {"name": "course cohort read", "client_id_env": "SMOKE_CLIENT_ID", "client_secret_env": "SMOKE_CLIENT_SECRET",
     "audience": "course-service", "scopes": ["course.cohorts.read"],
     "method": "GET", "path": "/api/course/course-cohorts/{id}?organization_id={organization_id}", "expect": 200},
    {"name": "wrong audience", "client_id_env": "SMOKE_CLIENT_ID", "client_secret_env": "SMOKE_CLIENT_SECRET",
     "audience": "llm-service", "scopes": ["course.cohorts.read"],
     "method": "GET", "path": "/api/course/course-cohorts/{id}?organization_id={organization_id}", "expect": 403,
     "expect_type": "invalid-audience"}
  ]
}
```

The token endpoint is `POST /api/users/public/auth/token` with `{clientId, clientSecret, grantType, scope, audience}`.
Print only the status and the `problem+json` `type`, never the token. The check proves 403 `invalid-audience` and 200/403
per scope; `AUTHZ_MODE=on` does not replace it, because `authz-starter` 0.1.0 skips service principals.

## 3. Shadow review (before switching to on)

With `AUTHZ_MODE=shadow`, run the matrix and the normal flows, then collect the `authz.shadow.diff` log lines of your
service. Every diff gets a verdict in the PR: fixed in `default_packs`, removed, or accepted by the product owner. Zero
unexplained diffs is the bar for `on`.

Enable `AUTHZ_KAFKA_ENABLED=true` only when `users.events` and `users.events.DLT` exist, the invalidation consumer is
deployed and tested. If it fails, set it back to `false` without touching the topics.

## 4. Cross-service and events

- Trigger the flows where your service calls another (or is called): the caller's log must show the token request for the
  right audience succeeding, with `?organization_id=` on organization data, and no `is not allowed for this client` or
  backoff lines (see `micro-to-micro-calls-with-a-service-token`).
- Publish/consume one event of each type you changed. `organization_id` must be in **both** the Kafka header and the
  envelope and the two must match. A tenant event without organization must land in the DLT, not in TUP's data. A global
  event is the explicit exception: `null` in both, with the outbox `CHECK`.
- If the AsyncAPI declares `additionalProperties: false`, update it before adding a field; otherwise a valid event is
  rejected.
- Note response times: calls near 3 s may be cut by the gateway time limiter and surface as 503.

## 5. Browser walk (the flows people use)

Automated API checks miss what the front does. Walk the real screens that use your service with each pack, including
**creating** data and the other side **using** it (teacher creates, student answers/buys/joins, teacher sees the result).
Also walk a platform account (no organization) and a second-organization account. For each step record: renders, console
errors, failed calls (status, path, time), and any difference from develop's behaviour with the file and line on both
sides. Keep the browser context alive while working: a fresh login per script hides session problems (expiry, refresh)
that real users will hit.

Resources: one headless browser at a time, screenshots only (no video or traces), and stop if the machine runs low on
memory.

## 6. Evidence for the PR

- The SHA of each service and the environment.
- The matrix table from the script, including the `problem+json` `type` (`access-denied` vs `invalid-audience`, not just
  the number), the service-token checks, the shadow verdicts, and the browser findings ranked by severity.
- The QA data you created (type, id, name, prefix like `QA-<topic>`), and what you restored.
- What was not covered and why.

Never include tokens, cookies, passwords, OTPs or secrets in the evidence.
