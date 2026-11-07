---
slug: tpi-merge-develop
title: Merging develop into a TPI adoption branch
description: 'Merge develop into a long-lived TPI branch safely: merge not rebase, keep both behaviours,
  handle Flyway collisions, edit only an open PR''s migration, recreate volumes and verify before push.'
when_to_use: Use when merging develop, syncing an adoption branch, a Flyway checksum/version/out-of-order
  error, adapting a PR to orgs/permissions, an open-PR migration, the fresh-volumes cutover, or before
  push.
stack: shared
type: skill
owning_team: Identidad y Usuarios
version: 2
tags:
- Flyway
- TPI
- develop
- git
- migrations
---

## Rule

This prepares the branch to merge to **develop**; there is no deployment per team. The release deploys the set of
develop, so a branch alone is never deployment evidence. Merge, never rebase a shared branch; keep both behaviours; and
treat a migration as a promise to every database that ran it, with the one exception of the declared cutover of new
volumes.

Adoption branches live for weeks while develop moves. Each merge is where collisions appear: the same file changed on both
sides, and above all **two migrations with the same version**.

## Step 1: Map before merging

```sh
git fetch origin develop "+refs/heads/<branch>:refs/remotes/origin/<branch>"
git merge --ff-only origin/<branch>          # teammates may have pushed; diverged? merge it, never rebase
git merge-tree --write-tree --name-only origin/<branch> origin/develop   # conflicting files
git diff --name-only HEAD...origin/develop -- '**/db/migration/**'       # develop's new migrations
```

Write down: conflicting files, develop's new migrations (versions), ours (versions), and whether any of ours sit at or
below develop's latest. Run `tpi-integration-readiness` now to get the Flyway list in one table.

Also write the **cross-team inventory** the PR needs:

| Direction | Event or call | Other team | Sends/receives `organization_id`? | Merge order |
|---|---|---|---|---|
| consume | `course.events` → `COURSE_ACTIVATED` | Courses | yes | producer first |
| call | `GET /api/course/...` | Courses | `?organization_id=` | caller after the callee |

Producers and callers merge before the consumer; everything goes to develop.

## Step 2: Merge and resolve

```sh
git merge --no-ff origin/develop -m "chore: merge origin/develop into <branch>"
```

- Resolve each conflict keeping **both** intents: develop's new behaviour and our adoption (permissions, organization).
  If they truly contradict, stop and ask the owner of the code instead of picking one.
- A feature develop added after our adoption must be adopted too: new endpoints get `@RequirePermission` with the same
  legacy roles their siblings use; new tables get `organization_id`.

## Step 3: Flyway rules

| Situation | What to do | Why |
|---|---|---|
| Our migration has the same version as one of develop's | Rename **ours** to the next free version above develop's latest | Develop's is applied wherever develop ran; ours is only on dev databases |
| Our migration exists only in this open PR and is below develop's latest | Edit or renumber it **in place**, then recreate your local volume | It was never applied outside your machine; a second migration for the same change is noise |
| Our migration is already in develop and is below develop's latest | Do not touch it; add a new forward migration | Renumbering an applied migration breaks every database that ran it |
| Develop has a migration we deleted or changed | Restore develop's file byte for byte; express our intent in a new forward migration | Deleting an applied migration breaks validation everywhere, and its effect already happened |
| Declared cutover of new volumes | A develop migration may be deleted or renumbered **only** with a note in the PR, the owner's approval and a full recreation of every database (Community V12 is the example) | Outside the cutover there is no exception |
| We want to undo what a develop migration did | A new forward migration that redoes it | History is append-only |
| Even a whitespace edit to an applied file | Revert it | It changes the checksum |

`out-of-order` does not make renumbering safe by itself: keep the caveat only where the service deliberately runs
`out-of-order` in every environment. Versions are numeric (`V109__x.sql`) or timestamp (`V20261027120000__x.sql`),
whichever the repo uses; keep one series. After renumbering, re-run the check: zero `flyway` errors.

## Step 4: Local databases

Volumes start empty on the new platform, so no environment needs its history patched.

- If you changed a migration that exists only in your open PR: drop that service's local volume and let Flyway rebuild it.
- If the declared cutover touched a develop migration: **recreate every database**, not just yours.

Do not edit `flyway_schema_history`, add an out-of-order override or write a migration to "repair" data: on a fresh
database none of that runs, and it hides real ordering mistakes.

## Step 5: Verify and push

- Build and run the tests the repo's CI runs (on a machine with enough memory, one heavy job at a time).
- Start the service against an empty database: Flyway must build the whole schema from scratch.
- `git merge-base --is-ancestor origin/<branch> HEAD` (fast-forward only). Read every new commit message: Conventional
  Commits, English, no tool attribution, no session links, no PC names, local paths or internal host names.
- Push: `git push origin HEAD:refs/heads/<branch>`. Never force, never push to develop or main directly.

## Done when

The check reports zero `flyway` and `git` errors, the cross-team inventory and merge order are in the PR, the service
starts on an empty database (or every database was recreated for the cutover), tests pass, and the push was a
fast-forward.
