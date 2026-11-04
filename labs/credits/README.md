# Isolated credit laboratory

This laboratory runs G03 controllers through MockMvc, the real M1 admission/quotation/
settlement path, a loopback OpenAI-compatible WireMock server and disposable PostgreSQL.
Identity/Courses are test fixtures. It does not demonstrate the shared server or frontend.
No paid inference, real keys, shared database changes or production flags are involved.
Synthetic fixture prices are arithmetic inputs, never production tariff proposals.

## Run

Java 21, Docker, Maven dependencies and the pgvector infrastructure image are required.
From the repository root:

```powershell
./labs/credits/run.ps1
```

On Linux/macOS (also Git Bash), with Python 3:

```bash
bash labs/credits/run.sh
```

Both runners select the complete TutorEconomicBudgetIT class, accept additional test cases
and require a fresh report with executed tests, zero failures/errors/skips. They do not
match method names or enforce a fixed count. They do not replace the full Maven verify gate.
The POSIX runner is also executed by the economic-laboratory GitHub Actions job.

Coverage includes administrative assignment/recharge, reserve before dispatch, positive
settlement, replay without duplicate credit or inference, personal-key exemption and fallback,
and missing/misaligned/future prices rejected before account initialization in both Tutor
and multidomain requests. The class also exercises retrieval/classification. Testcontainers
owns cleanup; no shared compose down, host volume deletion or SSH belongs to these runners.
All laboratory fixtures remain under app/src/test, outside the production JAR; no production
profile, endpoint, permission bypass or alternative pricing resolver is added.

## Offline preparation tooling

```bash
python3 -B -m unittest discover -s labs/credits -p 'test_*.py' -v
```

The independent offline-tooling CI job runs this standard-library-only suite on pull requests
to develop/main/release. It covers immutable SQL proposals in its own isolated PostgreSQL,
Compose import preservation, rejection and confidentiality, without starting llm-service.
Python is operator/test tooling, not a microservice or production JAR dependency.

catalog.py cannot execute SQL or connect to Docker/BD. The proposal reference does not
authorize writes. [OPERATIONS.md](OPERATIONS.md) defines human review and approval boundaries.
The sole [closure record](../../docs/registro/2026-11-04-pr402-revision.md) records the actual
validated commit, tests, gates and limitations. Remote CI results are reported separately
from a local run; adding a workflow alone is not a passed CI execution.
