# Vía B — embeddings en el pipeline real (Spike 04 §10.7.6)

> Reporte generado durante el spike el 2026-10-10 (harness no versionado).

## Cómo se midió

- **Modelo:** `intfloat/multilingual-e5-base` (endpoint OpenAI-compatible (http://localhost:8080/v1)).
- **Corpus:** `rag-benchmark-corpus.json` (estado `DRAFT_PENDING_CATEDRA`, sintético), indexado con este modelo en `pgvector` HNSW.
- **Pipeline:** retrieval denso + `SupportPolicy` vigente (`min_score`, `top_k`, `min_chunks`) + citas. Es el camino productivo, no el harness de la Vía A.

## Resultado (KPIs del pipeline)

| Modelo | recall@3 | cita | abstención | cruces entre cohortes | KPI |
|---|---:|---:|---:|---:|:---:|
| `intfloat/multilingual-e5-base` | 100,0 % | 100,0 % | 0,0 % | 0 | ✓ |

- **Corrida:** `ad87664e-4840-4074-879e-e2919efe41df` · casos evaluados: 40, cumplidos: 30.
- Paridad con la Vía A: el `recall@3` debería coincidir con `comparacion-embeddings-intfloat-multilingual-e5-base.md`.
