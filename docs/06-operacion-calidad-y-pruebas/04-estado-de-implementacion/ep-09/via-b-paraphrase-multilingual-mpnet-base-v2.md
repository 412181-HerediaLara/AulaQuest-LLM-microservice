# Vía B — embeddings en el pipeline real (Spike 04 §10.7.6)

> Reporte generado durante el spike el 2026-10-10 (harness no versionado).

## Cómo se midió

- **Modelo:** `paraphrase-multilingual-mpnet-base-v2` (ONNX local, vía provider onnx-local).
- **Corpus:** `rag-benchmark-corpus.json` (estado `DRAFT_PENDING_CATEDRA`, sintético), indexado con este modelo en `pgvector` HNSW.
- **Pipeline:** retrieval denso + `SupportPolicy` vigente (`min_score`, `top_k`, `min_chunks`) + citas. Es el camino productivo, no el harness de la Vía A.

## Resultado (KPIs del pipeline)

| Modelo | recall@3 | cita | abstención | cruces entre cohortes | KPI |
|---|---:|---:|---:|---:|:---:|
| `paraphrase-multilingual-mpnet-base-v2` | 93,3 % | 100,0 % | 0,0 % | 0 | ✓ |

- **Corrida:** `37f380ba-54e8-42bd-9245-317a19632d62` · casos evaluados: 40, cumplidos: 28.
- Paridad con la Vía A: el `recall@3` debería coincidir con `comparacion-embeddings-paraphrase-multilingual-mpnet-base-v2.md`.
