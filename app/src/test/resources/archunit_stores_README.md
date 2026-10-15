# ArchUnit application-to-adapter stores

`archunit_store` freezes the `origin/develop` violations outside the PR #174 classes
tracked by `PR_174_PENDING_CLASSES`. `archunit_store_develop` contains the full
`origin/develop` violation set used to distinguish the PR delta. The PR snapshot in
`archunit_store_pr174_pendiente/violations.txt` records the current debt and must only
shrink when those dependencies are removed.

## Regenerate the develop stores

1. Create a clean temporary worktree at `origin/develop` and copy this branch's
   `ArchitectureTest.java` into its matching test package.
2. To generate the full develop store, set `freeze.store.default.path` to
   `src/test/resources/archunit_store_develop` and temporarily change the frozen rule
   to use `applicationAdapterDependencyRule()`.
3. To generate the primary store, change the frozen rule back to
   `applicationAdapterDevelopRule()` and set the path to
   `src/test/resources/archunit_store`.
4. For both runs, temporarily set `freeze.store.default.allowStoreCreation=true` and
   `freeze.store.default.allowStoreUpdate=true`, then run:

   ```bash
   ./mvnw -Dtest=ArchitectureTest#applicationDoesNotDependOnAdaptersBeyondDevelopDebt \
     -Dsurefire.failIfNoSpecifiedTests=false test
   ```

5. Copy both generated stores back to the feature worktree and restore
   `freeze.store.default.allowStoreCreation=false` and
   `freeze.store.default.allowStoreUpdate=false` in `archunit.properties`.

Never generate or update either develop store from a feature branch. Never regenerate
the PR snapshot to accept new dependencies; remove resolved violation lines from it as
the PR debt is retired. The `applicationAdapterDependenciesAddedByPr174DoNotGrow` test
fails when the current PR delta contains a violation absent from that snapshot.

## PR #174 G3 residual measurement (2026-10-13)

Before retiring the four Grupo A classes, the PR delta contained 71 current
application-to-adapter violations; the previous snapshot contained 154 lines.
The 83 removed lines were stale, and the 71 measured violations were all already
in the snapshot. This was measured with the PR store temporarily empty so the
architecture test reported the live delta against the unchanged develop store.

## PR #174 integration measurement — F3 + G3 A + G3 B (2026-10-13)

With the integrated branch (F3, G3 grupo A and G3 grupo B) the PR store was
emptied and the live delta was re-measured against the unchanged develop store:
it is now zero. The G3 port migrations retired every application-to-adapter
dependency that PR #174 had added, so `violations.txt` keeps no accepted debt and
only the explanatory header remains. The snapshot still may only shrink.
