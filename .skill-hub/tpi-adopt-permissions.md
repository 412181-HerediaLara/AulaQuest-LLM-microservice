---
slug: tpi-adopt-permissions
title: TPI person permissions adoption
description: 'Adopt TPI person permissions in a Spring Boot service: catalogue codes, authz-starter, @RequirePermission
  with legacy roles, off/shadow/on, the M2M bypass and the final-handler trap.'
when_to_use: Use when replacing @PreAuthorize/hasRole, permisos, packs, authz-starter, AUTHZ_MODE, shadow
  diffs, 403 after adoption, a missing catalogue code, a final handler, or a service token/M2M 403.
stack: java
type: skill
owning_team: Identidad y Usuarios
version: 2
tags:
- M2M
- Spring
- TPI
- authz-starter
- permissions
---

## Rule

A **permission** says which person may act (`service.entity.action`). A **pack** is a named set of permissions a person
holds in an organization. Services never see packs: they ask Users for the effective permissions of an account and cache
them. Adopt permissions by emulating develop: each endpoint keeps exactly the access develop gives it, now expressed as a
permission. Adding or changing a permission must not change what any person can do.

Permissions are already in develop: a PR that still checks roles directly is adapted before it merges. Run
`tpi-integration-readiness` first if you have not.

Two limits are part of the rule, not footnotes:

- `authz-starter` **0.1.0 skips `@RequirePermission` for `service` and `assessment` principals**
  (`PermissionEvaluator.require` returns early for `identity.excluded()`). `AUTHZ_MODE=on` proves person permissions, not M2M
  authorization. An endpoint a service token can reach needs its own service scope (`hasRole('MS')` plus the scope) and
  the organization.
- A `final` handler (or a final controller class) is never intercepted by the starter's proxy and runs with uninitialized
  fields. Never mark the annotated method or its controller `final`.

References (snapshots; read the one you need):
- `references/integrating-the-authz-starter.md`: the order of the work, short. Read it first.
- `references/authz-starter-README.md`: the library (install, configuration, annotations, isolation, cache, logs).
- `references/permissions.md` and `references/permissions-workflow.md`: how the catalogue is declared and checked.
- `references/permission-catalogue.md`: why Users refuses to start with a bad catalogue.

## Step 1: Inventory what develop allows

Before writing code, list every endpoint with its current rule (`@PreAuthorize`, `hasRole`, manual role checks in
services, "teacher of this course" checks). This table is the contract you must preserve, and it goes into the PR as
evidence. Note rules that check data, not only role (owner of the row, member of the cohort): those stay as code next
to the permission.

## Step 2: Declare the codes in the registry

In `tpi-system-compose`, `registry/services.yml`, under your service:

```yaml
    permissions:
    - code: community.forum.write
      label: "Foros: administrar"
      label_en: "Forums: manage"
      description: "Administrar foros dentro de la organización."
      description_en: "Manage forums in the organization."
      scope: organization
      default_packs: [PROFESSOR, GESTOR, ADMIN]
```

- Three lowercase parts; the first is your service segment. Actions are `read` and `write`; a third action needs a
  `reason` explaining why it is not read or write.
- `scope: organization` for everything a person does inside an institution; `platform` only for platform staff.
- `default_packs` reproduces develop: the packs whose role could do it before.
- A permission code must never equal one of your M2M scopes (`offers`/`needs`): different concepts.
- Add `users.authz.read` to your `needs`; compose then sets `USERS_AUTHZ_BASE_URL`.
- Run `scripts/render-registry.sh` and `scripts/render-registry.sh --check`. Commit the regenerated
  `registry/generated/*` together with `services.yml`; never hand-edit generated files.
- Registry changes are owned by the platform: open the compose PR (or ask Identity) and rebase before merge.

**Users migration rule (today):**

- A **new** code with `default_packs`: **no Users migration**. `FactoryPackSeeder` reads `default_packs` and
  `permission_catalog_seen_codes` at startup and adds the pair once after a Users redeploy.
- **Renaming or removing** a code that is already in a pack: update `FactoryPack` and add a Users migration; the seeder
  only adds, it never removes or renames. Syncing `FactoryPack` for parity is about the enum and tests, not the seed.
- Order matters: merge compose and redeploy Users **before** the service PR, or have the catalogue in the same release.
  With `authz.catalog-path` set, the service does not start if a code is missing, even in `off`.

## Step 3: Add the starter in mode off

- Dependency `ar.edu.utn.frc.tup.p4:authz-starter` with a **released** version (Boot 3 services:
  `authz-starter-boot3`). A `-SNAPSHOT` breaks every clean build. If your build cannot reach a Maven repository, vendor
  the released jar under `.mvn/tpi-libs/` exactly as the starter README says, and record in the PR who approved it and
  which release it came from. Never vendor a SNAPSHOT.
- Configuration (property names are the contract; defaults matter):

```properties
authz.mode=${AUTHZ_MODE:off}
authz.users-base-url=${USERS_AUTHZ_BASE_URL:}
authz.catalog-path=${AUTHZ_CATALOG_PATH:}
authz.kafka.enabled=${AUTHZ_KAFKA_ENABLED:false}
authz.kafka.group-id=${spring.application.name}-authz-${INSTANCE_ID:local}
```

  No `localhost` fallback for the Users URL and no other variable name: compose renders `USERS_AUTHZ_BASE_URL` (it ends
  in `/api/users`). A default other than `off` makes the service deny or fail to start wherever Users is not reachable.
- Provide a `ServiceTokenProvider` bean that returns **your service's** token for audience Users and scope
  `users.authz.read`, using the client credentials you already have. Never a person's token.
- Any mode other than `off` without a Users URL and a token provider fails at startup by design.

## Step 4: Annotate

```java
@RequirePermission(value = "community.forum.write", legacyRoles = {"PROFESSOR", "GESTOR", "ADMIN"})
@PostMapping("${app.api.community}/forums")
ResponseEntity<ForumResponse> create(...) { ... }
```

- `legacyRoles` is exactly the old rule. Delete the old role annotation in the same change, so there is one rule.
- Keep data checks (owner, membership) in code; the permission is the "may this person ever do this" part.
- With `authz.catalog-path` set, the application refuses to start if a code is not in the catalogue.
- **No `final`**: not on the annotated method, not on the controller class. `PermissionAdvisor` uses a proxy; a final
  method is not intercepted and runs over the proxy with fields that were never initialized. Add a test or ArchUnit rule
  that fails on `final` annotated handlers.

### Callers of service and assessment tokens

- `@RequirePermission` **does not authorize M2M** in `authz-starter` 0.1.0: `X-Principal-Type: service` and `assessment`
  are excluded before the permission and before `AUTHZ_MODE` is read.
- An endpoint reachable by a service token needs `@PreAuthorize("hasRole('MS')")` (or an explicit service-scope check)
  **and** the organization (`?organization_id=`, from the row or the context).
- A delegated call uses the signed `X-Delegated-User`; it identifies the actor but does not grant that actor's
  permissions. `requireDelegatedActor` is the helper; validate the actor's permission when the action is attributed to
  them.
- Test each M2M endpoint with a service token: allowed scope → success, missing/wrong scope → 403, wrong audience → 403.
  Until the starter is fail-closed, `AUTHZ_MODE=on` is not global M2M enforcement.

### Tests

- One allowed and one denied case per annotated endpoint through the security filter is the minimum, not the proof.
  REV-LLM found a parity test covering 30 methods over 327 annotations because it silently skipped missing routes.
- Build an **exhaustive** matrix route → develop rule → permission → `default_packs`, derived from `origin/develop` or a
  versioned fixture. The test fails when an annotated route is not in the matrix and when a listed route disappears.
- Add one service-token case per M2M endpoint. Add one test that creates each tenant entity without an organization and
  expects failure.

## Step 5: Shadow, then on

1. Deploy with `AUTHZ_MODE=shadow`. The legacy role still decides; every disagreement is logged as
   `authz.shadow.diff` with the endpoint, the account and both answers.
2. Exercise the service with each pack (see `tpi-verify-integration`) and review **every** diff:
   - a pack missing a code the role had → fix `default_packs` in the registry;
   - a code granted that the role never had → remove it, or ask the product owner if develop was wrong;
   - never "fix" a diff by widening a permission to match a current bug.
3. Only with zero unexplained diffs switch to `AUTHZ_MODE=on` for that environment. The rollout is per service, after the
   shadow and with the pack matrix reviewed; it is not a global switch. Keep the equivalence table in the PR.
4. Enable invalidation (`authz.kafka.enabled=true`) only when `users.events` and `users.events.DLT` exist, the
   invalidation consumer is deployed and tested, and the group id is unique per replica. If it fails, set it back to
   `false` without touching the topics.

## Rules

- Permissions never travel in a token, cookie or header; the starter asks Users and caches them.
- If Users is down the cache serves up to 5 more minutes, then denies. Reversals, exports and downloads get no grace.
- Hiding a control in the front is not authorization: every request is validated in your backend.
- Do not commit with `AUTHZ_MODE` defaulting to anything but `off`; turning a mode on is a deployment variable.
- A service token does not evaluate `@RequirePermission`; do not use one to test a person rule. A person token does not
  authorize an M2M endpoint.
- Do not use `SPRING_FLYWAY_PLACEHOLDERS_DEV_ORGANIZATION_ID`; it binds `dev.organization.id`. The dev seed uses
  `spring.flyway.placeholders.dev_organization_id=${DEV_ORGANIZATION_ID}`, with no default.

## Done when

- `check_integration.py --catalog ...` has no `starter`, `config` or `permissions` errors.
- The service starts in `off` and in `shadow` against the stack, and every shadow diff has a written verdict.
- The exhaustive route → rule → permission → packs matrix is in the PR, and every annotated handler is `final`-free.
- Each M2M endpoint has an allowed/denied service-token test.
- The catalogue, the Users redeploy and the service are in the same release.

