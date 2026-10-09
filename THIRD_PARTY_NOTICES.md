# Third-party notices

This file lists the third-party **datasets and word lists** that `llm-service` distributes or depends
on, with their origin, version and license (EP-08, task `H05-07`). Regular Maven libraries are
covered by their own POM metadata and are not repeated here.

## `com.modernmt.text:profanity-filter` 1.0.1

| | |
|---|---|
| **What we use** | The bundled dictionaries `com/modernmt/text/profanity/dictionary.es` and `dictionary.en` (term + score per line), loaded by `ProfanityDetector` |
| **Origin** | ModernMT — <https://github.com/modernmt/profanity-filter> |
| **Distributed as** | Maven Central, `com.modernmt.text:profanity-filter:1.0.1` (the dictionaries ship inside the JAR) |
| **License** | **Apache License 2.0** — <https://www.apache.org/licenses/LICENSE-2.0> |
| **Verified** | 2026-09-24, against the published POM on Maven Central (`<licenses>`: Apache License, Version 2.0) and the `LICENSE` file of the upstream repository. Upstream has no `NOTICE` file, so there is nothing extra to reproduce |

> **License discrepancy resolved.** Earlier EP-08 documents listed this list as **CC-BY-4.0**, while
> `02-decisiones-y-pendientes.md` said **Apache-2.0**. Apache-2.0 is correct. CC-BY-4.0 is the
> license of **LDNOOBW** ("List of Dirty, Naughty, Obscene and Otherwise Bad Words"), which was only
> evaluated as a plan B and **is not included** in this repository.

This entry stays for as long as the dictionaries are in the repository or its history. The
deterministic detectors are retired in `H03-08` and the dependency is removed in `H03-09`.

## Moderation golden set and corpus

The messages in the moderation corpus and golden set (`H05-01`, `H05-03`) are **written by the
team** (synthetic). They are not copied from any third-party dataset and contain no real student
messages. If a future version adapts cases from a public dataset, that dataset must be listed here
with its license **before** the cases are merged.
