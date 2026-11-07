---
slug: tpi-adopt-organizations
title: TPI organization scope adoption
description: 'Make a TPI service multi-organization on empty databases: organization_id NOT NULL, no backfill
  or TUP default, authoritative ownership, async context, events with organization and DLT.'
when_to_use: Use when adding organization_id, multi-org, multitenant, X-Organization-Id, TUP UUID, backfill
  or fallback, Flyway dev seed/placeholder, course ownership, body ids, org events/DLT, MULTI_ORG_MODE.
stack: java
type: skill
owning_team: Identidad y Usuarios
version: 2
tags:
- Flyway
- Kafka
- TPI
- gateway
- multi-org
- organizations
---

## Rule

Organizations and permissions are already in develop. One deployment serves several organizations, and no row, event or
file may cross from one to another. **Databases start empty**: volumes are wiped for the new platform, so there is no
data to migrate. The only seed is the TUP organization (`00000000-0000-4000-8000-000000000001`), created by Users. Your
service never writes, defaults to or falls back to that id: the organization always comes from the request context or the
persisted row. No backfills, no `DEFAULT` organization, no "missing organization means TUP" toggle.

The **gateway does not resolve organizations**. It propagates the signed `org_id` as `X-Organization-Id` for person
tokens only, checks the organization status in Redis and applies the service matrix by UUID. It has no slug lookup and no
default. For a service token the gateway **deletes** `X-Organization-Id`; the service sends `?organization_id=`. Your
service owns its row validations.

If the PR was opened before this model, merge develop first (`tpi-merge-develop`), then follow these steps for every
table, endpoint and event the PR adds.

References: `references/organization-rollout.md` (configuration after #313/#78), `references/O16-ISOLATION.md` (isolation
rules), `references/users-events.md` (envelope and lifecycle), `references/STATUS.md` (Redis status read by the gateway).

## Step 1: Decide which tables own an organization

- A table reached from a request directly (course, cohort, challenge, item, wallet) gets its own
  `organization_id UUID NOT NULL`.
- A child always reached through its parent may inherit it instead (`requireViaParent`); write that decision down.
- Uniqueness becomes per organization (`UNIQUE (organization_id, code)`), otherwise two organizations collide.
- Outbox and processed-event tables carry the organization too:
  - the processed-events key includes the organization: `(consumer, event_id, organization_id)`;
  - a global catalogue event uses a **partial unique index** `WHERE organization_id IS NULL`, because a plain unique key
    does not deduplicate `NULL` (Backoffice V150);
  - the outbox rows for tenant events are `organization_id NOT NULL`; only the explicit global types may be `NULL`, with a
    `CHECK` that enforces the pair.
- **Files and objects:** if the service stores files, the key or object path includes the organization. Never a shared
  prefix between organizations. If the service does not store files, say so in the PR.

## Step 2: The migration

**Open PR vs develop.** A migration that exists only in your open PR is edited **in place**; do not add a second
migration for the same change and recreate your local volume. A migration already in develop is immutable, except for the
declared cutover of new volumes (all databases are recreated, with a note in the PR and the owner's approval).

The column is born `NOT NULL`, with no default:

```sql
ALTER TABLE challenge ADD COLUMN organization_id UUID NOT NULL;
CREATE INDEX idx_challenge_organization ON challenge (organization_id);
```

For a new table, declare it in `CREATE TABLE` directly. Rules:

- No `UPDATE ... SET organization_id`, no `DEFAULT '<uuid>'`, no literal organization id in any migration or seed. If the
  migration only works because the table has rows, it is written for a database that no longer exists.
- No database default: new rows get their organization from the parent or the context in code, so a missing value fails
  loudly instead of landing in the wrong organization.
- **No entity default either.** Remove every constructor, `@PrePersist`, `@ColumnDefault` or `columnDefinition` that
  assigns TUP or any other organization. The organization is a required argument of the factory or constructor; add a
  test or ArchUnit rule that fails when a tenant entity is created without one.
- **Dev seed placeholder:** if the service has `db/dev-seed/R__*.sql` or `db/seed/R__*.sql`, the organization comes from
  `${dev_organization_id}` and the config declares
  `spring.flyway.placeholders.dev_organization_id=${DEV_ORGANIZATION_ID}`. Do **not** use
  `SPRING_FLYWAY_PLACEHOLDERS_DEV_ORGANIZATION_ID`: it binds `dev.organization.id`, the placeholder does not resolve and
  the seed fails. No default; if the variable is missing, Flyway fails. Add a binding test.
- `tpi-integration-readiness` reports TUP and organization literals as errors. Users is the only exception: it owns the
  seed.

## Step 3: Isolation in code

`ResourceOrgGuard` (from `authz-starter`) always runs, even with `AUTHZ_MODE=off`:

```java
organizations.require(caller, cohortRow, Cohort::organizationId);
organizations.requireViaParent(caller, activityRow, row -> courses.findById(row.courseId()).orElse(null), Course::organizationId);
UUID organizationId = organizations.organizationFromParent(caller, parentCourse, Course::organizationId);
```

- The organization of a row comes from the **persisted row or its persisted parent**, never from the body, query or
  path. On create, persist the value returned by `organizationFromParent`.
- **Ownership is authoritative.** The owner of a resource is resolved from the source of truth (for a course, the Courses
  service) or from a validated event. If the owner is unknown, reject the request. Never "the first request that touches
  the row owns it": a person could claim an unowned UUID.
- **Every foreign id is resolved, including ids in the body.** `course_cohort_id` in a request body is not a source of
  organization, but if it is not resolved to its persisted row, the caller can choose another organization's row. Resolve
  path, query **and body** ids and validate them with `requireSameOrganization`.
- Another organization, a missing row and a missing parent all answer the **same** 404 as your normal "not found". A 403
  confirms that the row exists in another institution.
- Lists and searches filter by the caller's organization in the query itself, not after loading.
- **Service tokens:** use `?organization_id=`; the gateway deletes `X-Organization-Id` for them. The header is not a
  source of organization. Validate the service scope and the organization, and use the signed `X-Delegated-User` only to
  attribute the action, never as the permission grant.
- Platform accounts (no organization) do not reach organization data except through an audited support grant.

## Step 4: Events

- Stamp `organization_id` on every event you publish, read from the persisted row, in **both** the Kafka header and the
  envelope. The two values must match; if they differ, the event is malformed: retry and dead-letter it. Keep
  `event_version` unless the payload changes incompatibly.
- On consume, validate it: an event without an organization, or for an unknown or inactive organization, is retried and
  dead-lettered. It is never applied to TUP.
- **Global events are the explicit exception.** Only types declared global (`PARAMETER_CATALOG_DECLARED`,
  `GLOBAL_CONFIGURATION_CHANGED`, system audit) travel with `organization_id: null` in envelope and header, and their
  outbox row carries a `CHECK` that proves it. A tenant event without organization is not a global event.
- **Asynchronous context:** after validating the event, open `OrganizationJobContext`/`captureAsyncContext` with the
  organization of the row or the event, restore it when the work ends, and cover both the listener and the retry worker
  with a test. REV-LLM found a listener that validated the event but whose repository then failed because the context
  was missing.
- If you cache or schedule per organization, react to `ORGANIZATION_SUSPENDED` / `ORGANIZATION_REACTIVATED` on
  `users.events`. **Verify the producer in the SHA you deploy**: Users publishes the state in Redis and, in develop, also
  lifecycle events through the outbox. If the producer is not confirmed, leave the consumer off and do not depend on it.
- When you call Users or another service, always send the organization (`?organization_id=` for service calls, the
  delegated person's context otherwise).
- If the AsyncAPI contract declares `additionalProperties: false`, update it before adding the field.

## Step 5: The mode and the matrix

- `MULTI_ORG_MODE` takes `off`, `shadow`, `on`. Bind it as a string or enum, never a boolean: a boolean cannot express
  `shadow`.
- `off` **does not provide an organization**: a request without one is still rejected, and several services reject it in
  `off`. The switch only decides whether the row guard throws or logs. `shadow` computes and logs, `on` enforces. The
  switch is per service and does not replace the context.
- The compose matrix in `registry/services.yml` is indexed by **organization UUID**. TUP is rendered with its UUID and
  `services: all`; any other organization lists services explicitly and an absent organization is closed. There is no
  per-slug entry, no `GATEWAY_TUP_ORGANIZATION_ID` and no `COURSE_ORIGIN_ORGANIZATION_ID`.
- The platform owner enables a second organization only after every consumer of your events is ready.

## Done when

- Every owned table has `organization_id NOT NULL` with no default; the migration was edited in place if it only existed
  in the open PR, and it contains no organization literal.
- Dev seeds declare `spring.flyway.placeholders.dev_organization_id=${DEV_ORGANIZATION_ID}` and a binding test proves it.
- No entity constructor, `@PrePersist` or `@ColumnDefault` assigns an organization; a test creates each entity without one
  and expects failure.
- Cross-organization access answers your normal 404 in tests (one test per guarded resource type), and body ids are
  resolved, not trusted.
- Events carry `organization_id` in header and envelope, they match, tenant events without it go to the DLT, global
  types are `null` with a `CHECK`, and the listener plus retry worker have the async context.
- A migration test runs on an empty database, and `check_integration.py` shows no `MULTI_ORG_MODE` boolean or TUP errors.
