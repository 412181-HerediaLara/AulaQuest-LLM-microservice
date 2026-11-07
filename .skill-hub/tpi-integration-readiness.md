---
slug: tpi-integration-readiness
title: TPI integration readiness check
description: 'Read-only readiness check of a TPI service branch against develop: Flyway, TUP hard-codes,
  authz-starter, config, permission codes and the Angular front, routed to the skill that fixes each gap.'
when_to_use: Use before adapting a PR to orgs/permissions, merging develop or opening a PR, or to ask
  what is missing to integrate; Flyway collision, TUP fallback, front default slug.
stack: shared
type: skill
owning_team: Identidad y Usuarios
version: 2
tags:
- Flyway
- TPI
- front
- organizations
- permissions
- readiness
---

## Rule

Run this check before adapting a branch and again before opening the PR; every ERROR it reports is a rule of the current
platform, not a style preference. Databases start empty, only Users seeds the TUP organization, no service defaults to or
falls back to TUP, and everything merges to develop and is deployed together.

The check is read-only and is the entry point: it tells a team where its branch stands and routes each gap to the
skill that fixes it. Talk to the person in their language (the teams write Spanish); code, commits and identifiers stay
in English.

## 1. Run the check

```sh
git -C <repo> fetch origin develop
python3 -I "${SKILL_DIR}/scripts/check_integration.py" <repo> \
  --ref origin/<your-branch> \
  --develop-ref origin/develop \
  --catalog <tpi-system-compose>/registry/generated/permissions.json
```

`${SKILL_DIR}` is the folder where this skill was installed (the `SKILL.md` and `scripts/` next to it). With the
catalogue entry, decode the attached `check_integration.py` next to this file and use its path.

- `--ref` is the branch the PR will come from. **Every scan reads that ref** through `git show`/`git ls-tree`, so the
  result does not depend on what is checked out. Pass `--worktree` to scan the working tree instead; the report then
  warns when `HEAD` is not the ref.
- `--catalog` validates permission codes against the compose branch you integrate against, not an old copy. Without it,
  codes are counted but not validated.
- `--front` also scans the Angular app (`src/environments/environment*.ts`, `src/app`). It runs automatically when the
  repo contains `src/app`.
- `--fresh-volumes` downgrades a deleted develop migration from ERROR to WARN. Use it only for the declared cutover of
  new volumes, and put the note in the PR: *migration deleted on purpose; all databases are recreated*.
- The script never writes. Exit code 1 means at least one ERROR.

Show the person the table, then explain each ERROR and WARN in one line with its fix. INFO lines about destructive SQL
or `UPDATE` statements are not errors, but on empty databases they usually mean the migration was written for data that
no longer exists: ask whether it is needed at all. The report prints the SHA checked, the ref and whether the files came
from the ref or the working tree; keep those three facts as evidence.

## 2. Route each finding

| Finding | Why it matters | Skill |
|---|---|---|
| `flyway` collision, deleted develop migration, branch-only versions below develop's latest | A database that already ran develop's migration fails validation at startup; a deleted one can never be undone | `tpi-merge-develop` |
| `git` behind develop | The PR and the rollout test an outdated base; collisions appear only after the merge | `tpi-merge-develop` |
| `starter` SNAPSHOT or no resolvable artifact | A clean build (CI, server) cannot resolve the dependency | `tpi-adopt-permissions` |
| `config` AUTHZ_MODE default not off | The service denies or fails at startup where Users is not reachable yet | `tpi-adopt-permissions` |
| `config` users-base-url name, localhost or path | Compose renders `USERS_AUTHZ_BASE_URL` ending in `/api/users`; anything else is silently wrong on the server | `tpi-adopt-permissions` |
| `config` MULTI_ORG_MODE as a boolean | The rollout uses `off`, `shadow`, `on`; a boolean cannot take `shadow` | `tpi-adopt-organizations` |
| `flyway`, `config` or `organizations` hard-codes the TUP organization | Volumes start empty; a TUP default or fallback puts another organization's data in TUP | `tpi-adopt-organizations` |
| `config` dev seed without `spring.flyway.placeholders.dev_organization_id=${DEV_ORGANIZATION_ID}` | `SPRING_FLYWAY_PLACEHOLDERS_DEV_ORGANIZATION_ID` binds `dev.organization.id`, the seed fails and the service does not start | `tpi-adopt-organizations` |
| `organizations` entity default (`@PrePersist`, `@ColumnDefault`, constructor) assigns an organization | A row created without an explicit organization lands in the wrong tenant | `tpi-adopt-organizations` |
| `permissions` code not in the catalogue | With `authz.catalog-path` set the service does not start; without it the permission can never be granted | `tpi-adopt-permissions` |
| `permissions` `@PreAuthorize`/`hasRole` left after adding the starter | Two rules decide the same endpoint and drift | `tpi-adopt-permissions` |
| `permissions` `@RequirePermission` on a route a service token can reach | `authz-starter` 0.1.0 skips `@RequirePermission` for `service`/`assessment`; the endpoint needs its own service scope | `tpi-adopt-permissions` |
| 503 or 400 `Scope ... is not allowed for this client` between services | The service client lacks an M2M scope; the registry, the grant or the audience is wrong | `micro-to-micro-calls-with-a-service-token` |
| `front` `defaultOrganizationSlug` in the environment | The front must not invent a default organization; the slug comes from `/o/:slug` or the session | `tpi-front-permissions` |
| `front` literal `/o/tup` | Hard-coded organization routes break every other organization | `tpi-front-permissions` |
| `front` missing `permissionGuard` or `PERMISSION_CODES` | Routes are gated by role or not gated at all | `tpi-front-permissions` |
| `config` insecure HTTP committed | A local-only flag would reach the server | Move it to a local override |

`tpi-service-scopes` is no longer a separate entry: its TPI registry, grant and `?organization_id=` content lives in
`micro-to-micro-calls-with-a-service-token`.

After fixes, `tpi-verify-integration` proves the result through the real gateway.

## 3. The order of a team's integration

0. **Inventory first.** Two tables in the PR:
   - events you consume, with the producer, the topic and *does it send `organization_id`?*;
   - calls you make, with the callee, the scope, and *does it send `?organization_id=`?*
   Merge producers and callers before the consumer. Eight services were blocked in the wave because this inventory was
   missing.
1. Merge develop into the branch and fix Flyway (`tpi-merge-develop`).
2. Declare the service's permissions and needs in the compose registry (`tpi-adopt-permissions`; M2M mechanics in
   `micro-to-micro-calls-with-a-service-token`).
3. Organization scope: `organization_id NOT NULL` on rows (no backfill, no default), isolation guard, events
   (`tpi-adopt-organizations`).
4. Starter in `off`, annotations with legacy roles, then `shadow`, review every diff, then `on`
   (`tpi-adopt-permissions`). `on` does not prove M2M authorization: the starter skips service principals.
5. Verify through the gateway with real accounts and a service token (`tpi-verify-integration`).
6. Re-run this check; open the PR to develop only with zero ERROR.

The release deploys the set of develop, not one team's branch. Your verification is evidence for the global rollout; you
do not deploy your service alone.

## 4. Rules that apply to every step

- Emulate develop's behaviour: a permission reproduces what a role allowed before. A current bug is not turned into a
  permission, and a hole develop has is reported, not copied silently.
- A migration that exists only in your open PR is edited or renumbered in place; recreate your local volume. A migration
  already in develop is immutable. Exception: the declared cutover of new volumes may delete or renumber a develop
  migration with a note in the PR, the owner's approval and a full recreation of every database (Community V12 is the
  example). Outside that cutover, add a forward migration.
- `MULTI_ORG_MODE=off` never provides an organization: the request without organization is rejected just the same.
  `off`/`shadow`/`on` decide whether the row guard throws or logs; they do not build the context.
- `AUTHZ_MODE=on` enforces person permissions, not M2M: `service` and `assessment` principals are excluded before
  `@RequirePermission` is evaluated. An M2M endpoint needs its own service scope (`hasRole('MS')` plus scope) and the
  organization.
- No credentials in code, logs, reports or PR text. Secrets come from Vault or the environment.
- Ask the platform owner (Identity) before changing anything outside your repo: the compose registry, Users grants, the
  catalogue or the server.

## Report

End with a short summary for the person: the check's counts before and after, the SHA and ref checked, whether the tree
was at that ref, what was fixed, what is left and who owns it (their team, the platform owner, another team). Keep the
table from the script as evidence for the PR.
