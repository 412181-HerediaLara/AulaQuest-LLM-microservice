# Reporte de la última corrida del benchmark RAG (#4006)

- **Fecha:** 2026-10-07T18:14:13.538155-03:00
- **Commit:** `f1270f80`
- **Corrida:** `b32b735a-94b9-4b1f-a035-527b92cb8fc1`
- **Corpus:** `rag-benchmark-corpus.json` (DRAFT_PENDING_CATEDRA, sintético) con embeddings `multilingual-e5-base` (ONNX local)
- **Política:** `min_score = -1.0`, `top_k = 8`, `min_chunks = 1`
- **Casos evaluados:** 40, cumplidos: 30

## KPIs de EP-09

| KPI | Valor | Objetivo | Estado |
|---|---:|---:|:---:|
| recall@3 | 100,0 % | ≥ 85 % | ✓ |
| Cita o abstención | 100,0 % | 100 % | ✓ |
| Cruces entre cohortes | 0 | 0 | ✓ |

Tasa de cita: 100,0 % · tasa de abstención: 0,0 % · KPI de la corrida (`kpi_achieved`): cumplido

## Consultas fallidas (10)

| Consulta | Motivo |
|---|---|
| Recomendame una rutina de entrenamiento de fuerza | Debía abstenerse y respondió sin respaldo |
| Cual es la capital de Australia? | Debía abstenerse y respondió sin respaldo |
| Como se calcula el PBI de un pais? | Debía abstenerse y respondió sin respaldo |
| Dame la historia del Imperio Romano en la antiguedad | Debía abstenerse y respondió sin respaldo |
| Como funciona el protocolo QUIC a nivel de transporte? | Debía abstenerse y respondió sin respaldo |
| Cuales son los requisitos legales para abrir una pyme en Argentina? | Debía abstenerse y respondió sin respaldo |
| Explica la teoria de cuerdas en fisica moderna | Debía abstenerse y respondió sin respaldo |
| Como se configura un balanceador de carga Nginx con TLS mutuo? | Debía abstenerse y respondió sin respaldo |
| Cual es la mejor receta de empanadas saltenas? | Debía abstenerse y respondió sin respaldo |
| Como se despliega un cluster de Kafka en produccion? | Debía abstenerse y respondió sin respaldo |
