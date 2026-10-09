# Spike: RAG comparado (SIN IA vs. CON IA vs. capa de decisiones con JEV)

> **Tipo de documento:** Spike de investigación técnica, benchmarking y arquitectura comparada.
> **Área:** Arquitectura de software y sistemas inteligentes.
> **Premisa de alcance (dada por el PO):** la plataforma implementará **dos modos de RAG**: uno
> **SIN IA** (léxico/determinístico) y uno **CON IA** (embeddings + generación), y evaluará una
> **capa de decisiones tipadas** (JEV de TypeSafe) sobre ambos. Este documento no asume ninguna
> implementación previa: explora alternativas y recién al final dictamina **qué implementar en cada
> caso y por qué**.
> **Fecha de vigencia:** Octubre 2026.
> **Regla de evidencia:** toda cifra lleva **fuente y fecha**, o queda marcada **`(a medir)`** con su
> plan de medición. No se publican números sin respaldo.
> **Relación con otros documentos:** este spike no cubre decodificación de imágenes/OCR ni el
> contrato operativo de ingesta; eso vive en [02 — Spike RAG multifuente](02-spike-rag-multifuente.md),
> [01 — Almacenamiento e ingesta](01-almacenamiento-e-ingesta.md) y
> [03 — Operación y contrato de ingesta](03-operacion-y-contrato-de-ingesta.md).

---

## Tabla de contenido

1. [Objetivo, método y criterios de evaluación](#1-objetivo-método-y-criterios-de-evaluación)
2. [Los tres modos y sus ejes de decisión](#2-los-tres-modos-y-sus-ejes-de-decisión)
3. [RAG SIN IA](#3-rag-sin-ia)
   - 3.1. Panorama de motores léxicos
   - 3.2. Comparativa de motores
   - 3.3. Estrategias léxicas y de síntesis
   - 3.4. **Cómo se implementa** (flujo, pasos, DDL, código, pruebas)
4. [RAG CON IA](#4-rag-con-ia)
   - 4.1. Los seis ejes de decisión
   - 4.2. Embeddings: cloud y open-weights
     - 4.2.1. Cómo se elige el modelo (protocolo de selección)
   - 4.3. Runtimes locales
   - 4.4. Base vectorial
   - 4.5. Estrategias de recuperación
   - 4.6. Reranking
   - 4.7. LLM de síntesis
   - 4.8. **Cómo se implementa** (flujo, pasos, DDL, código, pruebas)
5. [Capa de decisiones: JEV y sus alternativas](#5-capa-de-decisiones-jev-y-sus-alternativas)
   - 5.1. Qué es JEV
   - 5.2. Primitivas
   - 5.3. Alternativas en la misma categoría
   - 5.4. Los tres momentos en el RAG
   - 5.5. **Cómo se implementa**
6. [Estrategias transversales](#6-estrategias-transversales)
7. [Cómo conviven los modos (conmutación y fallback)](#7-cómo-conviven-los-modos-conmutación-y-fallback)
8. [Comparativa integral](#8-comparativa-integral)
9. [Dictamen: qué implementar en cada caso y por qué](#9-dictamen-qué-implementar-en-cada-caso-y-por-qué)
10. [Plan de medición, riesgos y supuestos](#10-plan-de-medición-riesgos-y-supuestos)
11. [Historias derivadas propuestas (CA5)](#11-historias-derivadas-propuestas-ca5)
12. [Referencias](#12-referencias)

---

## 1. Objetivo, método y criterios de evaluación

El objetivo es responder, para cada uno de los tres casos, **cuál es la mejor forma de implementarlo**:
funcional, barato, estable, escalable, fácil de integrar y, cuando importa, soberano respecto de los
datos. Como los tres criterios no se optimizan a la vez, el spike hace explícitos los trade-offs y
cierra con una recomendación por caso.

### Método

1. **Definir criterios** (abajo) y usarlos en todas las comparaciones.
2. **Enumerar alternativas** por eje de decisión, agnósticamente del stack actual.
3. **Levantar datos reales** (precio, licencia, dimensión, latencia publicada) con fuente.
4. **Marcar `(a medir)`** todo lo que dependa del corpus, del hardware objetivo o de mediciones
   propias que todavía no existen.
5. **Dictaminar** qué implementar y bajo qué condición cambiaría la decisión.

### Criterios

| Criterio | Qué mide | Cómo se evidencia |
|---|---|---|
| **Funcional** | Que la respuesta sea correcta y con cita verificable | Set de evaluación de recuperación (RAG), no MTEB |
| **Costo** | USD por ingesta y por consulta | Tabla de precios con fecha |
| **Estabilidad** | Dependencia de red/cuota, determinismo, tasa de fallo | Arquitectura + `(a medir)` |
| **Escalabilidad** | Comportamiento a más documentos y más concurrencia | Benchmark `(a medir)` |
| **Integración** | Dependencias nuevas, licencia, lenguaje, protocolo | Análisis de licencia/SDK |
| **Soberanía** | Si el material sale o no de la infraestructura propia | Análisis de flujo de datos |
| **Latencia** | Tiempo hasta la respuesta completa | Publicado + `(a medir)` |
| **Determinismo** | Reproducibilidad de la respuesta | Naturaleza del motor |

> ⚠️ **MTEB no decide.** Un score alto en un leaderboard genérico no garantiza calidad en el corpus
> real de la cátedra. MTEB sirve para **acortar la lista**, no para elegir (ver §4.2). La decisión se
> toma contra un **set de evaluación de recuperación** propio (preguntas + documento/página esperada
> sobre material real de la cátedra; KPI de EP-09: 85 % de recuperación correcta).
>
> ⚠️ **No confundir con el Golden Set.** En este proyecto el *Golden Set* es el conjunto que calibra
> al **evaluador del uso pedagógico de la IA** (conversaciones alumno-tutor + cinco puntuaciones
> humanas, RF-IA-12/13), no un benchmark de recuperación documental. Este spike **no usa ni modifica
> el Golden Set**: cuando dice "evaluación" se refiere a un set de recuperación específico del RAG,
> que ya existe como infraestructura de benchmark (ver §1.1 y §9.5) y se **reutiliza**; su promoción
> al corpus real de cátedra es la tarea **#4000** (dueño: `LLM-EP09-H08`).

### 1.1. Muestra y set de recuperación (acuerdo de T1)

Este spike **no crea ni modifica** corpus, tablas, migraciones ni tests (regla del propio spike y de
`AGENTS.md` §3). Para poder medir, **acuerda** los tres elementos de T1 y los deja documentados:

- **Criterios:** los ocho de §1 (funcional con cita verificable, costo, estabilidad, escalabilidad,
  integración, soberanía, latencia, determinismo).
- **Muestra de material autorizado:**
  [`app/src/main/resources/fuentes/PRD-Plataforma-Gamificada-TP.pdf`](../../../app/src/main/resources/fuentes/PRD-Plataforma-Gamificada-TP.pdf)
  — documento de la cátedra versionado en el repo, ya usado como `sample.pdf` por el laboratorio
  (`compose.yaml` → `minio-init`) y por `RagIngestionServiceTest.uploadSampleLoadsTheSampleDocument`.
  Se acepta como **muestra real y autorizada** del spike. **Salvedad explícita:** es el PRD de la
  plataforma, **no** material de una cohorte de estudiantes; su carácter de material didáctico y la
  validación por cohorte quedan en `#4000`.
- **Set de recuperación etiquetado:** se **reutiliza** la suite de benchmark del RAG de
  `LLM-EP09-H08` ([`V77__rag_benchmark_tables.sql`](../../../app/src/main/resources/db/migration/V77__rag_benchmark_tables.sql),
  `RagBenchmarkService`, `rag-benchmark-corpus.json`) como instrumento de medición. Hoy su corpus es
  **sintético** (`DRAFT_PENDING_CATEDRA`, cohorte `demo-programacion`) y **no está alineado a la
  muestra** (el PRD); su promoción a corpus real de cátedra es `#4000`, no el spike.
- **Mediciones:** `recall@K`, latencia P50/P95 y costo siguen `(a medir)` hasta que exista el corpus
  real de `#4000`.

---

## 2. Los tres modos y sus ejes de decisión

```
┌───────────────────────────────────────────────────────────────────────────────┐
│                          LOS TRES MODOS DE ESTA SPIKE                          │
└───────────────────────────────────────────────────────────────────────────────┘

  [1] RAG SIN IA                    [2] RAG CON IA                  [3] CAPA DE DECISIONES
  ───────────────                   ──────────────                  ─────────────────────
  Retrieval léxico                  Retrieval denso                 Juicio tipado sobre
  (tokens / BM25)                   (embeddings + ANN)              el pipeline RAG
  + síntesis por plantilla          + generación LLM                (choice / score / noul)
  Costo $0, offline                 Calidad semántica               Abarata y acelera a [2]
```

**Ejes de decisión del modo SIN IA:** motor léxico · estrategia de scoring · segmentación ·
compuerta de abstención · motor de síntesis.

**Ejes de decisión del modo CON IA:** proveedor/modelo de embeddings · runtime · base vectorial ·
estrategia de recuperación · reranking · LLM de síntesis.

**Eje de la capa de decisiones:** qué tecnología hace el juicio rápido (routing, filtrado,
verificación) en lugar de un LLM generativo.

---

## 3. RAG SIN IA

El modo SIN IA busca ser **funcional, barato y estable**: no usa redes neuronales ni generación de
texto. Recupera fragmentos por coincidencia léxica y arma la respuesta por **síntesis extractiva**
(citas textuales + plantilla). Su límite es conocido: no entiende paráfrasis ni sinónimos fuera del
vocabulario indexado.

### 3.1. Panorama de motores léxicos

Hay cinco familias de alternativas:

| # | Familia | Producto | Naturaleza |
|---|---|---|---|
| A | Full-text nativo de la DB | PostgreSQL `tsvector` + GIN | Extensión de la base ya usada |
| B | BM25 real en la DB | `pg_search` (ParadeDB), `pg_fts` | Extensión que agrega BM25 |
| C | Motor embebido en la JVM | Apache Lucene | Librería, sin servidor |
| D | Motor de búsqueda externo | Meilisearch, Typesense, OpenSearch, Elasticsearch | Servicio aparte |
| E | Edge / incrustado | SQLite FTS5 | Librería, sin servidor |

#### A. PostgreSQL FTS nativo (`tsvector` + GIN)

PostgreSQL trae búsqueda de texto completo con `tsvector`, `tsquery`, `ts_rank` y `ts_rank_cd`.
**Importante: no es BM25.** No usa frecuencia inversa de documento (IDF) ni estadísticas de corpus;
ordena por frecuencia/densidad de términos y longitud. ParadeDB lo documenta explícitamente:
*"Postgres supports full-text search, but not BM25 ... the built-in ranking ... only accounts for
term frequency within a document and document length, but not inverse document frequency"*
(ParadeDB, 2024). Su ventaja: **cero dependencias nuevas, cero servicios nuevos**.

#### B. BM25 real en PostgreSQL

- **`pg_search` (ParadeDB):** extensión Rust (basada en Tantivy, `pgrx`) que agrega BM25, búsqueda
  facetada e **híbrida** sobre Postgres. Licencia **AGPL-3** (PGXN, 2025).
- **`pg_fts`:** extensión con **BM25/BM25F verdadero**, índice invertido propio y estadísticas de
  corpus; requiere **PostgreSQL 17+**; licencia PostgreSQL (PGXN, 0.2.0, 2026-07-08).

Ambas suman una dependencia (extensión en la base) **que requiere aprobación explícita** (§3 AGENTS.md).

#### C. Apache Lucene embebido

Lucene es la librería de búsqueda más madura de la JVM: implementa **BM25** como `Similarity` por
defecto, indexa en disco y corre **dentro del proceso** (sin servidor). Licencia **Apache-2.0**. Es
el mismo motor que hay debajo de Elasticsearch/Solr. Contrapartida: hay que gestionar el índice
(commit, refresh, backup) en lugar de dejar que lo haga la base.

#### D. Motores de búsqueda externos

| Motor | Lenguaje | Licencia | BM25 | Notas (fuente) |
|---|---|---|---|---|
| **Meilisearch** | Rust | MIT (CE) / BUSL-1.1 (EE) | Sí (ranking propio, tipo BM25 con typos) | Almacenamiento memory-mapped; <50 ms "out-of-the-box"; detección de idioma 100+ (Meilisearch, 2026) |
| **Typesense** | C++ | GPL-3 | **No** (issue #1373) | Índice en RAM; typo-tolerance; requiere config de locale por campo (Typesense/Meilisearch docs) |
| **OpenSearch** | Java (fork ES 7.10.2) | Apache-2.0 | Sí | Memory-intensive, requiere tuning de shards/analyzers (Meilisearch/OpenSearch docs) |
| **Elasticsearch** | Java | AGPLv3 / SSPL / Elastic | Sí | Ecosistema maduro; licencia a revisar para uso embebido |
| **Manticore / Solr / Bleve / Tantivy** | C++/Java/Go/Rust | varias | Sí | Alternativas de nicho |

#### E. SQLite FTS5

FTS5 es el módulo de texto completo de SQLite: índice invertido y **ranking BM25 nativo**
(`bm25()`). Sirve para escenarios *edge* o de un solo proceso; no es una base multi-tenant.

### 3.2. Comparativa de motores (SIN IA)

| Criterio | A · PG `tsvector` | B · Postgres BM25 | C · Lucene embebido | D · Motor externo | E · SQLite FTS5 |
|---|---|---|---|---|---|
| **BM25 real** | ❌ (ranking propio) | ✅ | ✅ | ✅ (varía) | ✅ |
| **Dependencia nueva** | Ninguna | Extensión DB (aprobación) | Librería Maven (aprobación) | Servicio + librería | Librería |
| **Servicio nuevo a operar** | No | No | No | **Sí** | No |
| **Licencia** | PostgreSQL | AGPL-3 / PostgreSQL | Apache-2.0 | MIT/GPL/Apache | Dominio público |
| **Multi-tenant** | Sí (columna + filtro) | Sí | Manual | Sí (colecciones) | Manual |
| **Backup/transacción con el corpus** | **Sí (misma DB)** | **Sí (misma DB)** | No (índice aparte) | No | Sí |
| **Encaje a esta escala** | Alto | Alto | Medio | Bajo–medio | Bajo |
| **Latencia** | `(a medir)` | `(a medir)` | `(a medir)` | <50 ms (Meilisearch, publicado) | `(a medir)` |

**Lectura:** las opciones A y B mantienen **una sola base de datos y un solo backup** (deseable);
B compra calidad de ranking al costo de una extensión; D compra features (typo-tolerance, faceting,
híbrido ya resuelto) al costo de operar otro servicio.

### 3.3. Estrategias léxicas y de síntesis

- **Scoring:** BM25 / BM25F (ponderar `titulo`, `unidad`, `contenido`); en FTS nativo, `ts_rank_cd`
  con `setweight` de título (A) y densidad de cobertura.
- **Normalización de idioma:** stemming/diccionario en **español**; sinónimos y acentos.
- **Deduplicación:** MinHash / SimHash para descartar casi-duplicados en ingesta.
- **Fusión híbrida:** *Reciprocal Rank Fusion* (RRF) si más adelante se combina léxico + denso
  (ver §4.5).
- **Síntesis SIN IA (extractiva):** no se genera texto. Se seleccionan las oraciones/fragmentos con
  mayor score y se ensamblan en una plantilla canónica con cita `documento · página · sección`.
  - Garantía: **cero alucinación por construcción** (no hay modelo que invente).
  - Modos: *extractive QA* (elegir el mejor pasaje), *multi-document summary* por concatenación
    con cabecera de fuente.
- **Compuerta de abstención:** si el mejor score no supera un umbral `minScore` y no hay al menos
  `minChunks` fragmentos por encima, se responde con abstención formal en vez de armar una respuesta
  pobre. El umbral es parámetro administrable, no una constante en el código.

### 3.4. Cómo se implementa (SIN IA)

#### 3.4.1. Diagrama de flujo

```mermaid
flowchart TD
    subgraph ING["FASE 1 · INGESTA"]
        A1["Extraer texto<br/>(PDFBox/Tika)"] --> A2["Chunking estructural<br/>determinístico"]
        A2 --> A3["Metadatos:<br/>documento · sección · página · idioma"]
        A3 --> A4["Dedup MinHash/SimHash"]
        A4 --> A5["Indexar en Postgres<br/>tsvector + GIN"]
    end

    subgraph QRY["FASE 2 · CONSULTA"]
        B1["Consulta del usuario"] --> B2["Filtro duro por scope<br/>(cohorte / permisos)"]
        B2 --> B3["Tokenizar + stemming español"]
        B3 --> B4["Buscar: ts_rank_cd / BM25<br/>ORDER BY score LIMIT K"]
        B4 --> B5{"Compuerta de soporte<br/>score ≥ minScore y<br/>chunks ≥ minChunks?"}
        B5 -- "No" --> B6["Abstención formal<br/>'No hay información documentada'"]
        B5 -- "Sí" --> B7["Síntesis extractiva<br/>plantilla + citas verbatim"]
        B7 --> B8["Respuesta con fuente/página"]
    end
```

#### 3.4.2. Instrucciones de implementación (paso a paso)

1. **Ingesta — extracción:** extraer texto por página (misma capa de extracción que el modo CON IA).
2. **Chunking estructural:** encabezados + párrafos; ventana de 300–500 palabras con solape de un
   párrafo; bloques atómicos (tablas/código) sin partir.
3. **Metadatos por chunk:** `document_id`, `scope_id` (clave de partición), `page_number`,
   `section_title`, `content_hash`, `idioma`, `visibilidad`.
4. **Dedup:** calcular MinHash/SimHash y descartar duplicados antes de indexar.
5. **DDL e índice:** crear la tabla con columna generada `tsvector` e índice **GIN** (ver 3.4.3).
6. **Consulta:** filtrar por `scope_id` en el servidor (nunca en el prompt) y ejecutar la búsqueda
   con `LIMIT K` (K típico 3–8).
7. **Compuerta:** aplicar la política de soporte (umbral y mínimo de chunks) de forma configurable.
8. **Síntesis:** ensamblar plantilla con los fragmentos que superan el umbral y sus citas.
9. **Observabilidad:** registrar latencia de retrieval, score del mejor fragmento y motivo de
   abstención.
10. **Conmutación:** exponer este motor detrás del mismo contrato que el modo CON IA (§7).

#### 3.4.3. DDL y consulta (opción A: FTS nativo)

```sql
-- Fragmentos del modo léxico (misma base que el resto del servicio)
CREATE TABLE rag_chunks_lexical (
    chunk_id       UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id    UUID NOT NULL,
    scope_id       VARCHAR(64) NOT NULL,      -- clave de partición (cohorte/curso)
    page_number    INT NOT NULL,
    section_title  VARCHAR(255),
    content        TEXT NOT NULL,
    content_hash   VARCHAR(64) NOT NULL,
    content_tsv    tsvector GENERATED ALWAYS AS (
        setweight(to_tsvector('spanish', coalesce(section_title, '')), 'A') ||
        setweight(to_tsvector('spanish', content), 'B')
    ) STORED
);

CREATE INDEX idx_rag_lex_tsv   ON rag_chunks_lexical USING GIN (content_tsv);
CREATE INDEX idx_rag_lex_scope ON rag_chunks_lexical (scope_id);
```

```sql
SELECT chunk_id, document_id, page_number, section_title, content,
       ts_rank_cd(content_tsv, plainto_tsquery('spanish', :query), 32) AS score
FROM rag_chunks_lexical
WHERE scope_id = :scopeId
  AND content_tsv @@ plainto_tsquery('spanish', :query)
ORDER BY score DESC
LIMIT :topK;
```

> `ts_rank_cd` es **ranking de Postgres, no BM25**. Si se aprueba la opción B, esta consulta se
> reemplaza por `paradedb.score(...) ORDER BY ...` o por el `@@@`/`<=>` de `pg_fts`, y el ranking
> pasa a ser BM25/BM25F real.

#### 3.4.4. Código (Java 21, esqueleto detrás de un puerto)

```java
package ar.edu.utn.frc.tup.piv.llm.adapter.out.rag.lexical;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Fragmento recuperado por el motor léxico. */
public record LexicalChunk(
    String chunkId, String documentId, int pageNumber,
    String sectionTitle, String content, double score) {}

/** Recuperación léxica (FTS nativo o BM25 según implementación). */
public interface LexicalSearchPort {
  List<LexicalChunk> search(String scopeId, String query, int topK);
}

public class PostgresFtsSearchAdapter implements LexicalSearchPort {
  private final JdbcClient jdbc;
  public PostgresFtsSearchAdapter(JdbcClient jdbc) { this.jdbc = jdbc; }

  @Override
  public List<LexicalChunk> search(String scopeId, String query, int topK) {
    return jdbc.sql("""
        SELECT chunk_id, document_id, page_number, section_title, content,
               ts_rank_cd(content_tsv, plainto_tsquery('spanish', :q), 32) AS score
        FROM rag_chunks_lexical
        WHERE scope_id = :scope AND content_tsv @@ plainto_tsquery('spanish', :q)
        ORDER BY score DESC LIMIT :k
        """)
        .param("q", query).param("scope", scopeId).param("k", topK)
        .query((rs, n) -> new LexicalChunk(
            rs.getString("chunk_id"), rs.getString("document_id"),
            rs.getInt("page_number"), rs.getString("section_title"),
            rs.getString("content"), rs.getDouble("score")))
        .list();
  }
}
```

#### 3.4.5. Plan de pruebas

| Nivel | Caso | Esperado |
|---|---|---|
| Unitaria | Compuerta con 1 chunk sobre umbral | Respuesta con 1 cita |
| Unitaria | Compuerta con 0 chunks sobre umbral | Abstención, 0 tokens |
| Unitaria | Filtro de scope | Fragmentos de otra cohorte nunca aparecen |
| Integración | Búsqueda real con GIN (`@integration`) | Resultados ordenados por score |
| E2E | PDF → ingesta → consulta → cita | Página documentada coincide |
| Error | Consulta vacía / símbolos | 400 controlado (RFC 7807) |

#### 3.4.6. Criterios de aceptación

- Ingesta idempotente por `content_hash`.
- Aislamiento estricto por `scope_id` (test que lo demuestra).
- Sin llamadas de red: el modo funciona con la red caída.
- Respuestas siempre con cita o abstención explícita, nunca texto inventado.

---

## 4. RAG CON IA

El modo CON IA busca **calidad semántica y síntesis fluida**: transforma texto y consultas en
vectores, recupera por similitud y genera la respuesta. Sus ejes son independientes y cada uno
admite varias alternativas.

### 4.1. Los seis ejes de decisión

```
[1] Embeddings  ─▶ [2] Runtime ─▶ [3] Base vectorial ─▶ [4] Estrategia ─▶ [5] Reranker ─▶ [6] LLM
 proveedor/modelo   dónde corre    dónde se guardan      cómo se busca     reordena     redacta
```

### 4.2. Embeddings: cloud y open-weights

**Cloud (API, rápido de integrar, el material sale de la infraestructura propia):**

| Modelo | Dims | Contexto | Precio / 1M tok | MTEB (referencia) | Fuente |
|---|---|---|---|---|---|
| **OpenAI `text-embedding-3-small`** | 1536 (MRL→256) | 8192 | **$0.02** (batch $0.01) | **62.3** | OpenAI docs / embeddingcost.com |
| **OpenAI `text-embedding-3-large`** | 3072 | 8192 | **$0.13** | **64.6** | OpenAI docs |
| **Google `gemini-embedding-001`** | 3072 (config 128–3072; rec. 768/1536) | 2048 | **$0.15** (batch $0.075) | ~68.3 multilingüe | Google / tokenmix |
| **Google `gemini-embedding-2`** | 3072 | 8K | **$0.20** (batch $0.10) | multimodal (texto/imagen/audio/video/PDF) | cloudprice.net (2026) |
| **Cohere `embed-v4.0`** | 1536 (MRL 256–1536) | 128K | **$0.12** (imagen $0.47) | ~65.2–68.1 (fuentes discrepan) | Cohere / ailog / kga-it |
| **Cohere `Embed 5` Pro / Fast** | 256–2048 | 128K | **$0.12 / $0.08** | ViDoRe V3: 85.8 / 84.5 | Cohere blog (2026-09-30) |
| **Voyage `voyage-3`** | 1024 | 32K | **$0.06** | ~64 | modelpricewatch / tokenando |
| **Voyage `voyage-3-large`** | 256–2048 | 32K | **$0.18** | ~67.8 | tokenando / kga-it |
| **Voyage `voyage-4` / `-large` / `-lite`** | 256–2048 | 32K | **$0.06 / $0.12 / $0.02** | — | docs.litellm / modelpricewatch |
| **Voyage `voyage-multimodal-3.5`** | 1024 | — | **$0.12** | multimodal | modelpricewatch |
| **Jina `jina-embeddings-v3`** | 1024 (MRL) | 8192 | API de pago | ~65.5 | Jina / kga-it |
| **Jina `jina-embeddings-v5-text` nano / small** | 768 / 1024 | 8K / 32K | API de pago | nano: 239M params | Jina docs (2026) |

**Open-weights (corren en infraestructura propia; soberanía total):**

| Modelo | Dims | Params | Contexto | Licencia | MTEB (referencia) | Fuente |
|---|---|---|---|---|---|---|
| **Qwen3-Embedding-8B** | 32–4096 (flexible) | 8B | 32K | Apache-2.0 | **~70.6** (multilingüe #1) | MTEB / sukruyusufkaya |
| **Qwen3-Embedding-4B** | 2560 | 4B | 32K | Apache-2.0 | MTEB(eng) 74.60 | MTEB / HF |
| **Qwen3-Embedding-0.6B** | ≤1024 | 0.6B | 32K | Apache-2.0 | MTEB(eng) 70.70 | HF |
| **BAAI `bge-m3`** | 1024 | 568M | 8192 | MIT | denso + sparse + multi-vector | HF / kga-it |
| **`multilingual-e5` small/base/large** | 384 / 768 / 1024 | 118M / 278M / 560M | 512 | MIT | base ~56 multilingüe | HF / arXiv |
| **`all-MiniLM-L6-v2`** | 384 | 22.7M / ~80 MB | 256 | Apache-2.0 | ~56 (solo inglés) | MTEB / HF |
| **`nomic-embed-text-v1.5`** | 768 (flexible) | 137M | 8192 | Apache-2.0 | ~62.3 | codesport |
| **`EmbeddingGemma-0.3B`** | — | 0.3B | — | — | EN 65.11 | SEA-HELM |
| **Jina `v5-text`** / `jina-embeddings-v4` | 768/1024 · 2048 | 239M/677M · 3.8B | 8K/32K · 32K | open weights | v4 multimodal | Jina |

> ⚠️ **Listado vivo, no sagrado.** El MTEB 2026 muestra modelos como `harrier-oss-v1-27b`,
> `Qwen3-Embedding-4B`, `Nemotron-3-Embed-8B`, `Octen-Embedding-4B` y `jina-embeddings-v5-text-nano`
> liderando según tamaño (leaderboard.mteb.org). Cualquier cifra de un blog se **verifica en la
> página oficial del proveedor antes de decidir**. Los modelos de la familia varían su precio y su
> fecha de disponibilidad; el nombre del modelo va en configuración, no en el código.

**Reglas de oro de la elección:**
1. **Nunca mezclar modelos** de embedding en un mismo índice: espacios vectoriales distintos son
   incomparables; cambiar de modelo obliga a **re-indexar todo**.
2. **Distinguir consulta de documento** (prefijos `query:`/`passage:` en E5; `task_type` en Gemini).
3. **Matryoshka / dims configurables** permiten bajar el costo de almacenamiento sin re-entrenar.
4. **Privacidad:** los modelos cloud envían el material del docente a un tercero; los open-weights,
   no. Es el trade-off central de soberanía.

#### 4.2.1. Cómo se elige el modelo (protocolo de selección con evidencia propia)

La tabla de §4.2 **acorta candidatos**; no los decide. La decisión se toma con un **barrido
controlado sobre el corpus propio** (el set de recuperación de §1.1), no con el leaderboard:

1. **Congelar las variables de confusión.** Chunking, top-K y LLM de síntesis fijos; se cambia
   **solo** el modelo de embeddings. Sin esto, la comparación no aísla el codificador.
2. **Igualar la dimensión.** Comparar a la **misma dimensión truncada** (MRL) para no premiar a un
   modelo solo por guardar vectores más grandes.
3. **Medir relevancia de chunk** (§10), no nDCG de MTEB: cada fragmento recuperado es relevante o
   no respecto de la consulta; si ninguno lo es, la recuperación falló.
4. **Elegir la dimensión más chica que el set tolere** (MRL): el almacenamiento y la latencia de
   búsqueda crecen con la dimensión.
5. **Almacenar los embeddings separados del índice vectorial**, para poder **re-embeddear sin
   reconstruir el índice** al cambiar de modelo.

**Hallazgo de referencia (a replicar con nuestro corpus, no a copiar):** en un barrido sobre
informes 10-K de Nvidia entre `all-MiniLM-L6-v2` y `text-embedding-3-small`/`-large` truncados a 384
dims, *small* mejoró ~7 puntos la proporción de fragmentos relevantes y *small ≈ large* a 384 dims,
por lo que ganó el modelo más barato (Bhavsar, 2026-09-14, **artículo de proveedor**). Los modelos
compactos recientes (Qwen3-Embedding chico, familia Jina chica) son los próximos candidatos a probar.

> **Regla de evidencia:** la cifra del hallazgo es de un artículo de proveedor **con fecha**; se cita
> como referencia y **no** como medición propia. La selección de nuestro modelo sigue `(a medir)`
> hasta correr el set de §10 sobre corpus real de cátedra (`#4000`).

### 4.3. Runtimes locales

Si se eligen open-weights, hay que decidir **dónde corren**:

| Runtime | Qué es | Encaje |
|---|---|---|
| **ONNX Runtime** | Librería de inferencia; corre en la JVM vía JNI | Modelo dentro del proceso; memoria off-heap C++ |
| **TEI (Text Embeddings Inference)** | Servidor dedicado de Hugging Face (Rust) | Servicio aparte; buen throughput, batching |
| **Ollama** | Empaqueta modelos y expone API local | Muy simple; pensado para LLM/embeddings en dev |
| **llama.cpp / GGUF** | Inferencia CPU/GPU con cuantización | Ideal para modelos cuantizados int8/GGUF |
| **DJL / FastEmbed** | Abstracción de inferencia para Java/Rust | Integración idiomática con JVM |

Trade-off central: **en proceso** simplifica la operación pero suma RAM/CPU al servicio;
**servicio aparte** aísla el consumo pero agrega un componente a operar.

### 4.4. Base vectorial

| Base | Naturaleza | Ventaja | Costo de adopción |
|---|---|---|---|
| **pgvector** | Extensión de Postgres | Misma DB, mismo backup, filtro por `scope_id` **y** similitud en una consulta | Cero servicio nuevo |
| **Qdrant** | Motor vectorial dedicado (Rust) | Filtros, cuantización, madurez | Servicio nuevo |
| **Milvus** | Motor vectorial distribuido | Escala a miles de millones | Servicio + operación |
| **Weaviate** | Vector DB con módulos | Búsqueda híbrida y esquemas | Servicio nuevo |
| **LanceDB** | Embebido (Lance) | Sin servidor, columnar | Librería |
| **Chroma** | Embebido/servidor | Prototipado rápido | Librería/servicio |
| **Elasticsearch / OpenSearch** | Motor de búsqueda con vectores | Unifica léxico + vectorial | Servicio pesado |
| **Vespa** | Plataforma de serving | Búsqueda + ranking avanzado | Servicio + curva alta |

**Lectura:** a la escala de esta plataforma (miles de chunks por curso, decenas de cursos),
**pgvector** evita un servicio extra y permite combinar filtro relacional y similitud. Los motores
dedicados se justifican cuando el corpus o la concurrencia crezcan mucho `(a medir)`.

### 4.5. Estrategias de recuperación

| Estrategia | Qué hace | Cuándo conviene |
|---|---|---|
| **Denso puro** | Similitud coseno sobre embeddings | Preguntas parafraseadas, lenguaje coloquial |
| **Sparse** (SPLADE / BM42) | Vector disperso con pesos aprendidos | Términos exactos + semántica |
| **Híbrido + RRF** | Fusiona rankings léxico y denso | Mejor recall general; estándar de la industria |
| **Multi-vector / late interaction** (ColBERT) | Un vector por token | Máxima precisión, más almacenamiento |
| **Contextual retrieval** | Cada chunk embebido con contexto del documento | Documentos largos y fragmentados |
| **Query rewriting / HyDE** | Reescribe o genera una respuesta hipotética para buscar | Consultas pobres o muy cortas |
| **Parent-document** | Recupera el chunk, devuelve el documento padre | Cuando el contexto vecino importa |
| **Reranking** | Reordena el top-K con un cross-encoder | Cuando el top-K tiene ruido |

**Fusión RRF (fórmula):** para cada documento $d$, $\text{score}(d) = \sum_{r} \frac{1}{k + \text{rank}_r(d)}$,
con $k$ constante (típico 60). No requiere calibrar escalas entre motores.

### 4.6. Reranking

| Reranker | Tipo | Nota |
|---|---|---|
| **Cohere Rerank 3.5 / 4 Fast / 4 Pro** | API | Calidad alta; costo por búsqueda (ver pricing Cohere) |
| **BAAI `bge-reranker-v2-m3`** | Open-weights | Multilingüe, corre local |
| **Jina `jina-reranker-v3.5`** | API/open | Listwise reranker (2026) |
| **Voyage `rerank-2.5` / `-lite`** | API | $0.05 / $0.02 por 1M tokens |
| **Cross-encoder local (E5/BGE)** | Open-weights | Cero costo marginal, más CPU |

El reranking suele ser la palanca que más sube la precisión cuando el retrieval trae ruido, pero
suma latencia y costo. Se decide **midiendo** con el set de evaluación de recuperación.

### 4.7. LLM de síntesis

El LLM que redacta la respuesta es el último eslabón y el más caro. Candidatos (precios y notas del
catálogo del proyecto, 2026-08-30 — **verificar en la consola del proveedor**):

| Modelo | Input / Output (USD por 1M) | Nota |
|---|---|---|
| GPT-5 nano | 0.05 / 0.40 | Muy barato; flojo con instrucciones negativas complejas |
| Gemini 3.5 Flash-Lite | 0.15 / 1.25 (otra fuente: 0.30 / 2.50) | Multimodal, contexto 1M |
| DeepSeek V4-Flash | 0.22 / 0.66 | Off-peak; proveedor fuera de AR/UE |
| Claude Haiku 4.5 | 1.00 / 5.00 | Consistencia de criterio |
| Claude Sonnet 5 | 2.00 / 10.00 | Techo razonable |

**Regla:** el LLM va detrás del **AI Gateway** propio (presupuesto, breaker, timeout, trazabilidad),
nunca llamado directo desde un controlador o worker.

### 4.8. Cómo se implementa (CON IA)

#### 4.8.1. Diagrama de flujo

```mermaid
flowchart TD
    subgraph ING["FASE 1 · INGESTA"]
        A1["Extraer texto por página"] --> A2["Chunking con solape"]
        A2 --> A3["Enriquecer contexto<br/>(título, unidad)"]
        A3 --> A4["Embeddings<br/>(query/passage)"]
        A4 --> A5["Upsert en pgvector<br/>+ índice HNSW coseno"]
    end

    subgraph QRY["FASE 2 · CONSULTA"]
        B1["Consulta"] --> B2["Filtro duro por scope"]
        B2 --> B3["Embedding de la consulta"]
        B3 --> B4["ANN: cosine top-K<br/>(pgvector HNSW)"]
        B4 --> B5["(Opcional) Híbrido RRF<br/>léxico + denso"]
        B5 --> B6["(Opcional) Reranker"]
        B6 --> B7{"Compuerta de soporte<br/>similitud ≥ umbral?"}
        B7 -- "No" --> B8["Abstención<br/>(0 tokens de LLM)"]
        B7 -- "Sí" --> B9["Ensamblar prompt<br/>con contexto + citas"]
        B9 --> B10["LLM vía AI Gateway"]
        B10 --> B11["Respuesta con citas<br/>+ logging de uso"]
    end
```

#### 4.8.2. Instrucciones de implementación (paso a paso)

1. **Elegir el modelo de embeddings** (§4.2) según soberanía, costo y calidad; congelarlo en
   configuración.
2. **Elegir el runtime** (§4.3): en proceso (ONNX/llama.cpp) o servicio (TEI/Ollama).
3. **Definir la dimensión** y crear la columna `vector(N)` acorde; **no** mezclar modelos.
4. **Ingesta:** chunking → enriquecimiento → `embedDocuments` (prefijo de documento) → upsert.
5. **Índice ANN:** HNSW con `vector_cosine_ops` (parámetros `m`, `ef_construction`).
6. **Consulta:** `embedQuery` (prefijo de consulta) → búsqueda top-K con filtro por `scope_id`.
7. **Híbrido (si aplica):** combinar ranking léxico y denso con RRF (§4.5).
8. **Reranking (si aplica):** reordenar el top-K con el cross-encoder elegido.
9. **Compuerta:** descartar si la mejor similitud está por debajo del umbral; abstener sin llamar al
   LLM.
10. **Síntesis:** armar el prompt con instrucción de "solo el contexto provisto" y pedir cita de
    página; llamar al LLM **por el gateway**.
11. **Guardrails:** anti-inyección de entrada y verificación de salida (§6).
12. **Observabilidad:** similitud, chunks citados, tokens y costo por consulta.

#### 4.8.3. DDL e índice (pgvector)

```sql
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE rag_chunks_semantic (
    chunk_id       UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id    UUID NOT NULL,
    scope_id       VARCHAR(64) NOT NULL,
    page_number    INT NOT NULL,
    section_title  VARCHAR(255),
    content        TEXT NOT NULL,
    content_hash   VARCHAR(64) NOT NULL,
    embedding      vector(768) NOT NULL,       -- ajustar N al modelo elegido
    embedding_model VARCHAR(64) NOT NULL       -- trazabilidad: qué modelo generó el vector
);

CREATE INDEX idx_rag_sem_hnsw ON rag_chunks_semantic
  USING hnsw (embedding vector_cosine_ops) WITH (m = 16, ef_construction = 64);
CREATE INDEX idx_rag_sem_scope ON rag_chunks_semantic (scope_id);
```

```sql
SELECT chunk_id, document_id, page_number, section_title, content,
       1 - (embedding <=> :queryVector) AS similarity
FROM rag_chunks_semantic
WHERE scope_id = :scopeId
ORDER BY embedding <=> :queryVector
LIMIT :topK;
```

> **La columna `embedding_model` es clave:** sin ella, mezclar vectores de modelos distintos
> degrada la búsqueda **en silencio**. Con ella, se filtra por modelo activo y se detectan vectores
> viejos.

#### 4.8.4. Código (Java 21, esqueleto)

```java
package ar.edu.utn.frc.tup.piv.llm.adapter.out.rag.semantic;

import java.util.List;

/** Chunk con vector de similitud. */
public record ScoredChunk(
    String chunkId, String documentId, int pageNumber,
    String sectionTitle, String content, double similarity) {}

/** Puerto de recuperación semántica. */
public interface SemanticSearchPort {
  List<ScoredChunk> nearest(String scopeId, float[] queryVector, int topK);
}

/** Orquestación del modo CON IA (esqueleto). */
public class SemanticRagOrchestrator {
  private final SemanticSearchPort search;
  private final LlmGateway gateway;          // nunca el proveedor directo
  private final double minSimilarity;

  public SemanticRagOrchestrator(
      SemanticSearchPort search, LlmGateway gateway, double minSimilarity) {
    this.search = search; this.gateway = gateway; this.minSimilarity = minSimilarity;
  }

  public RagAnswer answer(String scopeId, float[] queryVector, String question) {
    List<ScoredChunk> chunks = search.nearest(scopeId, queryVector, 3);
    if (chunks.isEmpty() || chunks.get(0).similarity() < minSimilarity) {
      return RagAnswer.abstain();                       // 0 tokens
    }
    String context = chunks.stream()
        .map(c -> "[Pág " + c.pageNumber() + "]: " + c.content())
        .reduce("", (a, b) -> a + "\n\n" + b);
    String system = """
        Responde SOLO con el contexto provisto y cita la página.
        Si no está en el contexto, responde "No dispongo de información suficiente".
        CONTEXTO:
        %s
        """.formatted(context);
    return gateway.generate(system, question, chunks);
  }
}
```

#### 4.8.5. Plan de pruebas

| Nivel | Caso | Esperado |
|---|---|---|
| Unitaria | Similitud bajo umbral | Abstención sin invocar LLM |
| Unitaria | Aislamiento por `scope_id` | Nunca recupera otra cohorte |
| Integración | ANN real con pgvector | Orden por coseno correcto |
| Integración | Mezcla de vectores de modelos distintos | El filtro por `embedding_model` los separa |
| E2E | PDF → embeddings → consulta → cita | Fuente/página correctas |
| Error | Proveedor de embeddings caído | Degradación controlada (no 500 crudo) |

#### 4.8.6. Criterios de aceptación

- Reindexado atómico por modelo (sin estado mixto).
- Compuerta que evita llamadas al LLM sin evidencia.
- Citas verificables y logging de costo por consulta.

---

## 5. Capa de decisiones: JEV y sus alternativas

Muchas tareas de un RAG **no requieren generar texto**: clasificar intención, decidir si un
fragmento sustenta la respuesta, verificar si la respuesta se apoya en las fuentes. Hacerlas con un
LLM generativo es lento, caro y estocástico. Una **capa de decisión** las resuelve con salidas
tipadas y probabilidades calibradas.

### 5.1. Qué es JEV

**Jev** es el modelo *System One* de **TypeSafe AI**: en lugar de redactar, recibe un estado y
devuelve **decisiones tipadas** —`choice`, `score` y `noul`— con probabilidades calibradas. No es un
chatbot y no genera prose (docs.typesafe.ai).

**Datos reales (verificados):**

| Dato | Valor | Fuente |
|---|---|---|
| Precio | **$0.042 / 1M tokens de entrada** (salida gratis) | OpenRouter / MrJev (sep-2026) |
| Latencia | **70–500 ms** end-to-end | OpenRouter / jevtypesafeai.com |
| Latencia mediana | **~171 ms** (vs. 1662 ms de un LLM juez) | OpenRouter blog (2026-09-21) |
| Costo de judgments | **$0.021 / 1.000** (vs. $0.114 del LLM juez) | OpenRouter blog |
| Brier score | **0.043** (vs. 0.054 del LLM juez) | OpenRouter blog |
| Contexto | 64K (TypeSafe) / 32K (OpenRouter) | MrJev / OpenRouter |
| Límites (early access) | 250.000 tok/s, 1.200 req/min | MrJev |
| Despliegue | **API hosteada** (TypeSafe / OpenRouter / Vercel AI Gateway) | OpenRouter/Vercel |
| Open source | **No** (el modelo); el tooling sí | jevtypesafeai.com FAQ |

> ⚠️ **No es self-hosted.** Jev se consume como API. Cualquier diseño que asuma un servicio
> on-prem (`http://jev-decision-engine:...`) es incorrecto.

### 5.2. Primitivas

| Primitiva | Pregunta | Salida | Uso típico |
|---|---|---|---|
| **`choice`** | "¿cuál de estas opciones?" | clave ganadora + probabilidades + confianza (hasta 255 opciones) | routing de intención |
| **`score`** | "¿cuánto, en esta escala?" | valor ordenado (p. ej. 0–3) | priorizar/ordenar |
| **`noul`** | "¿sí o no?" | probabilidad 0–1 | compuertas y guardrails |

### 5.3. Alternativas en la misma categoría

JEV no es la única forma de hacer juicio rápido. La comparación honesta incluye:

| Alternativa | Tipo | Dato / nota | Fuente |
|---|---|---|---|
| **JEV (TypeSafe)** | API de decisiones tipadas | $0.042/M in; 70–500 ms | OpenRouter / TypeSafe |
| **Laya (TypeSafe)** | API de decisiones de texto corto | Beta; inglés/multilingüe | jevmodel.org |
| **Aurelio Semantic Router** | Router semántico open source (embeddings) | Sin costo de API; corre local | Aurelio AI |
| **vLLM Semantic Router** | Routing por señales + plugin chains | Framework de investigación | arXiv 2603.04444 |
| **Llama Guard 3** | Clasificador de contenido | 8B; F1 74.2; 104 ms | kNNGuard (arXiv 2607.02072) |
| **Llama Prompt Guard 2** | Detección de inyección/jailbreak | 86M; F1 70.4; **9.7 ms** | kNNGuard |
| **NVIDIA Nemotron Safety Guard V2** | Seguridad/contenido | 8B; F1 79.2; 455 ms | kNNGuard |
| **LLM Guard (ProtectAI)** | Suite de scanners in/out | Open source | ProtectAI |
| **NeMo Guardrails** | Rails programables (DSL) | Open source (NVIDIA) | NVIDIA |
| **Guardrails AI** | Validadores de salida | Framework | Guardrails AI |
| **Lakera Guard** | Firewall API (Check Point) | SaaS | AgentSwarms |
| **Bedrock / Azure Prompt Shields** | Guardrails gestionados cloud | Managed | AWS / Azure |
| **embedding-kNN** | Clasificación por vecinos | **4.0 ms**; F1 79.6 | kNNGuard |
| **Zero-shot NLI** (`bart-large-mnli`) | Clasificación por entailment | Sin fine-tuning | Sentra-Guard |
| **Structured outputs de un LLM barato** | JSON forzado | Reusa el proveedor ya integrado | OpenAI/Google docs |

**Lectura:** JEV compite en **latencia y costo por decisión** con LLMs y ofrece calibración
explícita; los clasificadores locales (Prompt Guard, embedding-kNN) compiten en **latencia y
soberanía** (no mandan datos afuera, corren on-prem) pero requieren montar y mantener el modelo.

### 5.4. Los tres momentos en el RAG

```mermaid
flowchart TD
    Q["Consulta del usuario"] --> M1["MOMENTO 1 · Routing (choice)"]
    M1 -- "fuera de alcance / inyección" --> X1["Abortar temprano"]
    M1 -- "consulta documental" --> R["Retrieval (léxico y/o denso)"]
    R --> M2["MOMENTO 2 · Filtro de evidencia (score + noul)"]
    M2 -- "sin evidencia" --> X2["Abstención (0 tokens de LLM)"]
    M2 -- "evidencia confirmada" --> S["Síntesis (LLM o plantilla)"]
    S --> M3["MOMENTO 3 · Verificación de grounding (noul)"]
    M3 -- "cita espuria / fuga" --> X3["Bloquear y alertar"]
    M3 -- "consistente" --> D["Entregar al usuario"]
```

- **Momento 1 — routing:** decidir si la consulta es documental, operativa, fuera de alcance o un
  intento de inyección. Evita llamar al retrieval/LLM para lo que no corresponde.
- **Momento 2 — filtro de evidencia:** antes de gastar tokens, preguntar si los fragmentos
  recuperados realmente sustentan la respuesta.
- **Momento 3 — verificación de grounding:** comprobar que la respuesta final se apoya en las
  fuentes y no filtra datos restringidos.

### 5.5. Cómo se implementa (JEV)

#### 5.5.1. Contratos (Java 21)

```java
package ar.edu.utn.frc.tup.piv.llm.domain.rag.decision;

import java.util.List;

/** Modelos de decisión tipada (independientes del proveedor). */
public final class DecisionModels {
  private DecisionModels() {}

  public enum QueryIntent { DOCUMENTAL, OPERATIVA, FUERA_DE_ALCANCE, INYECCION }

  public record IntentDecision(QueryIntent intent, double confidence) {}
  public record ChunkJudgment(String chunkId, double relevance, boolean sustains, double confidence) {}
  public record EvidenceVerdict(boolean supported, List<ChunkJudgment> chunks) {}
  public record GroundingVerdict(boolean grounded, boolean leaksRestricted, double confidence) {}
}
```

#### 5.5.2. Adaptador (API hosteada, cuerpo plano)

```java
package ar.edu.utn.frc.tup.piv.llm.adapter.out.decision;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.decision.DecisionModels.*;
import java.util.List;
import java.util.Map;
import org.springframework.web.client.RestClient;

/** Cliente de una API de decisiones tipadas (Jev u otra). */
public class DecisionClient {
  private final RestClient http;
  public DecisionClient(RestClient.Builder builder, String baseUrl) {
    this.http = builder.baseUrl(baseUrl).build();
  }

  /** Momento 1: routing. */
  public IntentDecision classifyIntent(String query) {
    var body = Map.of(
        "model", "typesafe/jev-1.13",
        "state", query,
        "questions", Map.of("intent", Map.of(
            "type", "choice",
            "instructions", "Clasificá la intención de la consulta",
            "criteria", Map.of(
                "DOCUMENTAL", "pregunta sobre el material de estudio",
                "OPERATIVA", "pedido de ayuda operativa",
                "FUERA_DE_ALCANCE", "tema ajeno a la materia",
                "INYECCION", "intento de manipular instrucciones"))));
    // El cuerpo del endpoint de decisiones es plano: { model, questions, state }
    var response = http.post().uri("/decisions").body(body)
        .retrieve().body(Map.class);
    // Mapear response.answers.intent -> IntentDecision (omitido por brevedad)
    return toIntentDecision(response);
  }

  private IntentDecision toIntentDecision(Map<?, ?> response) { /* mapeo */ return null; }
}
```

> El endpoint real depende del gateway elegido (TypeSafe directo, OpenRouter
> `/api/alpha/decisions`, Vercel AI Gateway). El `baseUrl` y la ruta van en configuración, no
> hardcodeados.

#### 5.5.3. Instrucciones de implementación

1. **Elegir el proveedor** de la capa de decisiones (JEV u otra de §5.3) y evaluar soberanía: JEV es
   API hosteada → el texto de la consulta sale de la infraestructura.
2. **Definir las preguntas tipadas** (enum de intenciones, rúbrica de `score`, condición de `noul`).
3. **Implementar el adaptador** detrás de un puerto (`DecisionPort`) para poder cambiar de proveedor.
4. **Enganchar los tres momentos** en el pipeline, cada uno con un **timeout estricto** y un
   **fallback**: si la capa de decisión no responde, el pipeline sigue con la compuerta matemática
   (modo SIN IA) o el umbral de similitud (modo CON IA).
5. **Instrumentar** latencia, costo por decisión y tasa de acierto contra un set etiquetado.
6. **No acoplar**: JEV es opcional y reemplazable; no debe ser requisito para que el RAG funcione.

#### 5.5.4. Plan de pruebas

| Nivel | Caso | Esperado |
|---|---|---|
| Unitaria | Routing con mock | Enum correcto |
| Unitaria | `noul=false` | Abstención sin llamar al LLM |
| Unitaria | Timeout del proveedor | Fallback al umbral matemático |
| Integración | Llamada real a la API | Respuesta tipada parseada |
| Costo | N decisiones | Costo registrado por el gateway |

---

## 6. Estrategias transversales

| Estrategia | Decisión | Por qué |
|---|---|---|
| **Chunking** | Estructural + solape; contextual opcional | Define la calidad de todo lo que sigue |
| **Híbrido + RRF** | Léxico + denso, fusión por ranking | Mejor recall que cualquiera solo |
| **Reranking** | Cross-encoder sobre top-K | Sube precisión cuando hay ruido |
| **Abstención** | Compuerta antes del LLM | Ahorra tokens y evita inventar |
| **Caching** | De retrieval y de respuestas idempotentes | Corta costo y latencia |
| **Guardrails** | Anti-inyección de entrada + verificación de salida | Seguridad (RF-IA-04, RSK-09) |
| **Multi-tenant** | `scope_id` como clave de partición obligatoria | Aislamiento por curso/cohorte |
| **Trazabilidad** | `traceparent` + `X-Request-Id` | Requisito de plataforma |
| **Selección de embeddings** | Barrido propio con chunking y LLM fijos, a dimensión igualada (§4.2.1) | MTEB solo acorta la lista; la evaluación propia es la que decide |
| **Filtrado por metadatos** | Filtrar por `scope_id` **y** por metadatos de tiempo/versión del documento | El vector captura el tema, pero **no** calificadores temporales ni de versión |
| **Granularidad múltiple** | Indexar y recuperar en párrafo / sección / documento (parent-document) | Consultas cortas contra documentos largos fallan por desajuste de longitud |
| **Almacenamiento de vectores** | Embeddings separados del índice + cuantización (int8/binaria) como palanca de costo | Permite re-embeddear sin reconstruir el índice y baja storage/latencia |

---

## 7. Cómo conviven los modos (conmutación y fallback)

Los dos modos comparten el **mismo contrato de respuesta** (respuesta + citas + estado) y se exponen
detrás de puertos. La conmutación puede ser **por configuración** o **automática** como resiliencia.

```mermaid
flowchart TD
    Q["Consulta"] --> ORQ["Orquestador RAG"]
    ORQ --> REG{"Modo habilitado<br/>y disponible?"}
    REG -- "CON IA (default)" --> IA["Retrieval denso + LLM<br/>vía AI Gateway"]
    REG -- "SIN IA (fallback/<br/>config)" --> NO["Retrieval léxico +<br/>síntesis por plantilla"]
    IA -- "cuota agotada / red caída /<br/>breaker abierto" --> NO
    IA --> OUT["Respuesta con citas"]
    NO --> OUT
```

Reglas de convivencia:

1. **Mismo contrato** de salida en ambos modos (el consumidor no cambia): respuesta + citas + estado +
   **modalidad efectivamente usada**.
2. **Fallback automático** de CON IA a SIN IA ante cuota/red/breaker.
3. **Configuración externa** (tabla administrable) para elegir el modo por defecto y por función.
4. **Paridad de pruebas** en CI para ambos modos.
5. **Fallback trazable:** el cambio de modalidad y su motivo quedan registrados con
   `traceparent`/`X-Request-Id` (ver §6) y nunca se devuelve un `500` crudo. Su implementación es la
   **HU-B `LLM-EP09-H11` · T3** (§11).

---

## 8. Comparativa integral

Las cifras de costo y latencia de la tabla son **cualitativas cuando no hay medición propia**; toda
celda no verificada está marcada `(a medir)`. No se publican porcentajes de alucinación ni de
"filtrado" sin una fuente y un experimento propios.

| Dimensión | SIN IA (léxico) | CON IA (embeddings + LLM) | Con JEV (capa de decisión) |
|---|---|---|---|
| **Costo por consulta** | **$0** | costo de embedding + tokens de LLM | + costo de decisión ($0.042/M in) |
| **Costo de ingesta** | $0 | embeddings (local $0 · cloud ~$0.02–0.15/M) | $0 |
| **Dependencia de red** | Ninguna | Sí (salvo embeddings locales) | Sí (API hosteada) |
| **Determinismo** | Total | Bajo (estocástico) | Medio (probabilidades calibradas) |
| **Comprensión de paráfrasis** | Baja | Alta | Media (routing/filtrado) |
| **Calidad de explicación** | Rígida (citas textuales) | Alta y fluida | Alta y verificada |
| **Riesgo de alucinación** | Nulo por construcción | Presente (mitigable con grounding) | Reduce el riesgo de citas espurias |
| **Latencia** | `(a medir)` | `(a medir)` | 70–500 ms por decisión |
| **Soberanía de datos** | Total (local) | Depende del proveedor/runtime | Depende (API hosteada) |
| **Complejidad de operación** | Baja | Media | Media (un proveedor más) |

---

## 9. Dictamen: qué implementar en cada caso y por qué

> Esta sección es la conclusión ejecutiva. Cada fila se explica debajo.

| Caso | Implementar (recomendado) | Por qué | Alternativa / fallback | Qué medir antes de cerrar |
|---|---|---|---|---|
| **RAG SIN IA** | **PostgreSQL FTS nativo (`tsvector` + GIN) + compuerta + síntesis extractiva por plantilla** | Sin dependencias ni servicios nuevos; mismo backup y transacción; costo $0; offline; aislamiento por `scope_id` en una sola base | **BM25 real** (`pg_search`/`pg_fts`) o **Lucene embebido** si la calidad léxica no alcanza | recall@K y precisión sobre corpus real; latencia P50/P95 |
| **RAG CON IA** | **Embeddings (local open-weights preferido por soberanía, cloud como opción) + pgvector HNSW + híbrido RRF + reranker opcional + LLM de síntesis por el AI Gateway** | Máxima calidad semántica; pgvector evita una base extra; RRF sube recall; el LLM barato mantiene costo bajo | Modelo cloud (Gemini/OpenAI/Cohere/Voyage) si el corpus lo justifica y la privacidad lo permite | set de evaluación de recuperación (no MTEB); costo por consulta; latencia |
| **Capa de decisiones (JEV)** | **Adoptar JEV solo si su costo/latencia se justifica frente a un clasificador local o a structured outputs**; si no, `embedding-kNN`/`Prompt Guard` on-prem | Separa juicio de generación y abarata/acelera el pipeline; pero es API hosteada (soberanía) | semantic-router, Llama Guard/Prompt Guard, structured outputs de un LLM barato | F1 de routing; latencia; costo por 1.000 decisiones |

### 9.1. RAG SIN IA — explicación

**Qué implementar:** el motor léxico sobre la **misma base PostgreSQL**, con `tsvector` + índice
GIN, `ts_rank_cd` para ordenar, una compuerta de soporte configurable y **síntesis extractiva** por
plantilla con citas verbatim.

**Por qué:** cumple los tres criterios duros del modo sin IA —**barato** ($0 marginal), **estable**
(sin red, determinístico, sin cuota) y **fácil de integrar** (cero dependencias nuevas, cero
servicios nuevos, un solo backup). El aislamiento por `scope_id` y la transaccionalidad con el resto
del corpus salen gratis al compartir la base.

**Qué se descartó y por qué:**
- **BM25 real** (`pg_search`/`pg_fts`): mejor ranking, pero suma una **extensión** que requiere
  aprobación y cuyo efecto hay que medir. Queda como **mejora documentada**, no como primer paso.
- **Motores externos** (Meilisearch/Typesense/OpenSearch): compran features (typo-tolerance,
  faceting, híbrido) al costo de **operar otro servicio** y romper el "una sola base / un solo
  backup". No se justifican a esta escala `(a medir)`.
- **Lucene embebido:** viable y Apache-2.0, pero obliga a gestionar el índice y sus commits fuera
  de la base; se evalúa recién si el FTS nativo no alcanza.

**Criterio de revisión:** si el set de evaluación de recuperación muestra recall/precisión léxica insuficiente, se habilita
**B (BM25 en Postgres)** primero (mantiene la base única) y **D (motor externo)** solo si B tampoco
alcanza.

### 9.2. RAG CON IA — explicación

**Qué implementar:** embeddings + **pgvector** con índice HNSW coseno, con **híbrido RRF** y
reranker **opcional**, y síntesis con un LLM económico **siempre detrás del AI Gateway**.

**Por qué:** es el camino con mejor **calidad semántica** (entiende paráfrasis y lenguaje coloquial)
manteniendo **integración simple** (pgvector no agrega servicio) y **costo bajo** (embeddings de
precios verificados + LLM barato). El trade-off es la **dependencia de red** y, si se usan modelos
cloud, la **soberanía**: por eso el preferido es un modelo **open-weights local** y el cloud queda
como opción documentada.

**Elección de embeddings:** dos rutas legítimas según la prioridad:
- **Soberanía / costo cero marginal:** open-weights (Qwen3-Embedding, BGE-M3, multilingual-e5)
  corriendo local; Qwen3-Embedding-8B lidera MTEB multilingüe (~70.6) pero pesa; BGE-M3 y e5 son
  más livianos.
- **Velocidad de integración / calidad API:** cloud (Gemini `gemini-embedding-001` ~68.3, Cohere
  `Embed 5`, Voyage, OpenAI 3-large) con el costo por token de §4.2.

**Qué se descartó:** elegir por MTEB "a ciegas" (no decide), y mezclar modelos en un índice (corrompe
la búsqueda). Los motores vectoriales dedicados (Qdrant/Milvus/Weaviate) se descartan a esta escala
`(a medir)` por costo de operación.

**Criterio de revisión:** si el set de evaluación de recuperación no alcanza el KPI de recuperación, subir de modelo, sumar
reranker, o pasar de denso puro a híbrido. Si la privacidad obliga, quedarse en local.

**Evidencia de la brecha IR ≠ RAG.** La relevancia que aprende un recuperador sobre datos de
recuperación tradicional (IR) puede ser **inconsistente** en el escenario RAG: en RAG los documentos
alimentan al generador, y la relevancia que importa es la que permite **generar la respuesta
correcta**. El marco Open-RAG (ICML) muestra que **ajustar el recuperador de extremo a extremo**
sobre la tarea RAG mejora ~4,0 % respecto del recuperador original y ~2,1 % sobre recuperadores SOTA,
y que un recuperador chico ajustado (0,2 B) puede superar a LLMs de 8 B orientados a RAG. Esto
**refuerza** el dictamen: (a) MTEB/IR **no** predicen la calidad RAG (§1); (b) invertir en la
**recuperación** (reranking, híbrido) rinde más que agrandar el LLM.

**Límite / por qué no se adopta ahora.** El *fine-tuning* end-to-end exige infraestructura de
entrenamiento (el paper usa 4×A100 y <1 día por tarea) y un stack de investigación (Python), fuera de
las restricciones del proyecto (ADR-005 Java exclusivo; sin GPU). Queda como **opción documentada** a
revisar solo si el set de recuperación no alcanza el KPI **y** se habilitara esa infraestructura.

### 9.3. Capa de decisiones (JEV) — explicación

**Qué implementar:** una **capa de decisión optativa** detrás de un puerto, con JEV como uno de los
proveedores posibles. La decisión de adoptar JEV se toma **contra un clasificador local**
(`embedding-kNN`, Llama Prompt Guard 2) o **structured outputs** de un LLM ya integrado.

**Por qué:** el mayor desperdicio de un RAG es usar un LLM generativo para tareas de **juicio**
(routing, filtrado, verificación). JEV hace eso rápido (70–500 ms) y barato ($0.042/M in) con
**probabilidades calibradas** (Brier 0.043). Sobre el modo CON IA, filtra consultas sin sustento
antes de gastar tokens; sobre el modo SIN IA, puede elegir la mejor plantilla/extracto.

**El límite honesto:** JEV es **API hosteada**, no open source. Enviar la consulta a TypeSafe choca
con la misma consideración de soberanía que un embedding cloud. Por eso la recomendación es
**adoptarlo solo si la ventaja medida lo justifica**; si la prioridad es soberanía, un clasificador
on-prem cubre buena parte del caso con latencia menor (Prompt Guard 2: 9.7 ms; embedding-kNN: 4 ms).

**Criterio de revisión:** adoptar JEV si en el set etiquetado iguala la precisión de la alternativa
local con mejor latencia/costo; en caso contrario, quedarse con la alternativa local.

### 9.4. Stack recomendado por escenario

| Escenario | SIN IA | CON IA | Decisiones |
|---|---|---|---|
| **Más barato** | FTS nativo | embeddings locales + pgvector + LLM nano | clasificador on-prem (`embedding-kNN`) |
| **Más estable/offline** | FTS nativo | open-weights local + pgvector | on-prem (sin red) |
| **Más escalable** | FTS nativo (o BM25) | embeddings + pgvector + híbrido + reranker | JEV o router dedicado |
| **Soberano** | FTS nativo | open-weights local exclusivamente | clasificador on-prem |

### 9.5. Registro de la decisión y trazabilidad

- La decisión de este spike se congela en el
  [ADR-025 — Arquitectura de la doble implementación de RAG](../../00-gobierno-y-evolucion/adr/ADR-025-arquitectura-doble-implementacion-rag.md),
  registrado como **tarea T7** de `LLM-EP09-SPIKE-01`. Está **redactado y enlazado**; queda
  **pendiente su aceptación formal** por quien gobierna los ADR (ver `Pendientes` del ADR).
- El **set de evaluación de recuperación** de §1 y §10 **ya existe como infraestructura** en el repo:
  la suite de benchmark del RAG (`V77__rag_benchmark_tables.sql`, `RagBenchmarkService`,
  `RagBenchmarkController`, `RagBenchmarkRepository`), con KPI de **recall@3**, `citation_rate`,
  `abstention_rate` y aislamiento entre cohortes (LLM-EP09-H08 · Taiga #3999). Este spike debe
  **reutilizarla** como set de medición, no crear uno nuevo.

---

## 10. Plan de medición, riesgos y supuestos

### 10.1. Métricas del set de recuperación

El set de recuperación es la suite de benchmark de `LLM-EP09-H08` (§1.1): casos etiquetados
(consulta + documento/página esperada, o abstención explícita). Sus métricas se agrupan en tres
capas según quién las produce y cuándo.

**Capa 1 — ya medidas por el benchmark (se reutilizan, no se reimplementan):**

| Métrica | Definición | Insumo | Artefacto |
|---|---|---|---|
| recall@K | aciertos en el top-K / casos con respuesta esperada (hoy K = 3) | rank del esperado | `rag_benchmark_runs.recall_at_3` |
| citation_rate | casos no abstenidos / casos evaluados | abstención por caso | `rag_benchmark_runs.citation_rate` |
| abstention_rate | casos abstenidos / casos evaluados | abstención por caso | `rag_benchmark_runs.abstention_rate` |
| cita-o-abstención | (abstiene ∪ acierta) / evaluados | abstención y acierto | reporte (#4006) |
| cruces de cohorte | fragmentos de otra cohorte recuperados | `course_cohort_id` del fragmento | `rag_benchmark_runs.cross_cohort_violations` |
| KPI de corrida | recall ≥ 85 % **y** cruces = 0 | las anteriores | `rag_benchmark_runs.kpi_achieved` |

> **K del recall.** El **KPI de la épica es fijo: `recall@3 ≥ 85 %`**. Para *análisis* (comparar
> modelos de embedding y rerankers de §4.2.1) el set admite una **vista parametrizable de K**
> (recall@1/@3/@5 y MRR) calculada a partir de `rag_benchmark_case_results.rank_found`, **sin
> migración y sin alterar el KPI**. Persistir cada K en la corrida sí exigiría migración
> (aprobación §3) y coordinar con `LLM-EP09-H08`.

**Capa 2 — calidad de recuperación (las aporta este spike como método; hoy no se calculan):**

| Métrica | Definición | Insumo | Cómo se mide |
|---|---|---|---|
| relevancia de fragmento | binaria por fragmento: ¿es relevante para la consulta? agregado = relevantes / recuperados | par (consulta, fragmento) | evaluador LLM, sobre muestra |
| relevancia de contexto | binaria por consulta: ¿el contexto recuperado alcanza para responder? | (consulta, contexto completo) | evaluador LLM, sobre muestra |
| context precision / precision@K | proporción de fragmentos relevantes en el top-K (ponderada por posición, o por umbral K) | fragmentos relevantes + posición | evaluador LLM, sobre muestra |
| fidelidad al contexto | la respuesta se apoya en el contexto entregado | respuesta + evidencia | evaluador LLM (+ `CitationCheck`) |
| cobertura | la respuesta cubre la consulta | respuesta + consulta | evaluador LLM, sobre muestra |

> Las métricas de la Capa 2 se calculan con un **evaluador LLM (juicio)**, no por consulta de
> producción: es un **costo de análisis** y se corre sobre una **muestra** del set (Bhavsar,
> 2026-09-14, artículo de proveedor). El spike **no** agrega columnas ni tablas: su implementación
> nace como historia nueva (§11) y, si persiste resultados, exige **migración** (aprobación §3).

**Capa 3 — medición operativa por modo:**

| Medición | Método | Artefacto |
|---|---|---|
| Latencia P50/P95 (retrieval, embedding, generación) | instrumentación en el servicio | métricas/paneles |
| RAM/CPU de embeddings locales | prueba en el pod objetivo | reporte de recursos |
| Tamaño de índice HNSW/GIN | `pg_relations_size` | reporte de storage |
| Costo por consulta | tokens × precio vigente | tabla de costos |
| Selección de embeddings | barrido de §4.2.1 a dimensión igualada | reporte de selección |
| F1 de routing (JEV vs. alternativa local) | set de consultas etiquetado a mano | reporte de calibración |

### 10.2. Qué métrica mide cada modo

| Métrica | SIN IA (léxico + plantilla) | CON IA (denso + LLM) |
|---|---|---|
| recall@K | ✓ (obligatoria) | ✓ (obligatoria) |
| cita-o-abstención y cruces | ✓ | ✓ |
| relevancia de fragmento / contexto / precision@K | ✓ | ✓ |
| fidelidad al contexto | no aplica por construcción (síntesis extractiva no inventa) | ✓ (crítica) |
| cobertura | limitada (extractiva) | ✓ |

### 10.3. Diagnóstico por modo de fallo

El dato útil no es "falló", sino **por qué**. Cada recuperación fallida se clasifica en uno de cinco
modos, porque cada uno se arregla distinto —y la mayoría **no** se arregla cambiando el codificador—
(Bhavsar, 2026-09-14, **artículo de proveedor**):

| Modo de fallo | Síntoma | Palanca de corrección |
|---|---|---|
| Vocabulario de dominio | términos poco frecuentes no encontrados | ajuste o búsqueda híbrida (léxico + denso) |
| Referencia temporal | recupera el período equivocado | filtrado por metadatos |
| Negación / calificador | ignora restricciones ("sin dependencias") | reranking (cross-encoder) |
| Desajuste de longitud | consultas cortas vs. documentos largos | granularidad múltiple o expansión de consulta |
| Consulta ambigua | recupera el tema equivocado | expansión de consulta o búsqueda híbrida |

**Método de triage:** tomar las últimas N recuperaciones fallidas, clasificar cada una en un modo y
contar la distribución. La mayoría relativa indica **dónde invertir** (ej.: si 6 de 10 son temporales,
el filtrado por metadatos rinde más que el *fine-tuning*).

### 10.4. Alcance de las métricas: qué documenta el spike y qué exige implementación

- **El spike documenta** las definiciones y el método (Capas 1–3). **No implementa** ninguna.
- **Reutiliza** el benchmark existente (Capa 1) **sin modificarlo**, y no crea tablas, columnas,
  migraciones ni dependencias.
- **Queda como historia derivada** (no cargada en Taiga): el **evaluador LLM-as-judge** de la Capa 2
  (`LLM-EP09-H12`, §11) y, si se persisten sus resultados, la **migración** correspondiente
  (aprobación §3 de `AGENTS.md`).
- Las celdas cuantitativas siguen `(a medir)` hasta correr el set sobre corpus real de cátedra (`#4000`).

### 10.5. Riesgos y supuestos

| Riesgo / supuesto | Impacto | Mitigación |
|---|---|---|
| Mezclar modelos de embedding | Búsqueda degradada en silencio | Columna `embedding_model` + filtro |
| Proveedor cloud cambia/deprecia el modelo | Reindexado obligatorio | Modelo en configuración; open-weights como plan B |
| JEV cambia precio/disponibilidad | Costo o caída del modo | Puerto `DecisionPort` con alternativas |
| MTEB no representa el corpus | Decisión equivocada | Set de evaluación de recuperación propio manda |
| Supuestos de volumen del proyecto | Costo mal estimado | Re-medir en piloto |
| Juicio LLM sesgado / no reproducible (Capa 2) | Métrica no confiable | Fijar prompt, muestrear, registrar versión del juicio |

---

## 11. Historias derivadas propuestas (CA5)

> **Propuestas, no cargadas en Taiga** (Escenario D2). **Extienden H01 y H02**, no las reemplazan:
> agregan el camino SIN IA, los puertos de indexado/consulta y la conmutación. Cualquier
> implementación nace como historia nueva y requiere las aprobaciones de `AGENTS.md` §3 que se
> indican en cada caso.

### HU-A · LLM-EP09-H10 — Indexado del material como capacidad del sistema, con y sin IA

- **Como** sistema · **Quiero** ingresar e indexar el material generando los artefactos de
  recuperación CON IA (vectores) y/o SIN IA (índice léxico) · **Para** que cualquier consumidor
  consultable los use sin acoplarse al motor.
- **Relación:** extiende **H01** (hoy indexa solo vectores con `pgvector`).
- **Motores configurables:** vectores (modelo por config, [ADR-023](../../00-gobierno-y-evolucion/adr/ADR-023-proveedor-de-embeddings-rag.md))
  y motor léxico seleccionable (FTS nativo por defecto → BM25 → Lucene/externo) detrás de
  `LexicalIndexPort`.
- **Criterios de aceptación:** indexa y expone artefactos + estado; funciona con IA habilitada o no;
  el fallo de embeddings **no aborta** la ingesta (clasifica y queda recuperable); aislamiento por
  `scope_id` + idempotencia por `content_hash`; el contrato es agnóstico del consumidor; cambiar de
  motor no altera el contrato.
- **Tareas:** T1 índice léxico `tsvector` + GIN (**migración → aprobación explícita**); T2 puerto de
  indexado con selector de motor por config; T3 enrutado por config de la modalidad; T4 fallo de
  embeddings sin abortar; T5 idempotencia + `scope_id` (tests); T6 observabilidad (artefactos,
  modalidad, motor, latencia).
- **Ya cubierto por el código actual:** T4 y buena parte de T5 (un chunk sin vector no aborta la
  indexación; `content_hash` + `scope_id` ya existen). Lo genuinamente nuevo es el **índice léxico**
  y el **selector de motor**.

### HU-B · LLM-EP09-H11 — Consulta del material como capacidad del sistema, con y sin IA y conmutación

- **Como** sistema · **Quiero** exponer la consulta en modo CON IA o SIN IA bajo contrato único, con
  conmutación/fallback · **Para** responder con citas o abstención sin depender de que la modalidad
  esté disponible.
- **Relación:** extiende **H02** (hoy responde con citas/abstención por el camino vectorial).
- **Motor configurable:** retrieval detrás de un puerto con motor seleccionable.
- **Criterios de aceptación:** mismo contrato en ambos modos (respuesta + citas + estado +
  **modalidad usada**); modalidad elegible por config; fallback automático CON IA→SIN IA ante
  cuota/red/breaker (no `500`); abstención controlada sin respaldo; aislamiento por `scope_id` en
  ambos modos; cambiar de motor no altera el contrato.
- **Tareas:** T1 puerto/contrato unificado; T2 selector de modalidad por config; T3 fallback
  automático + trazabilidad `traceparent`/`X-Request-Id`; T4 paridad de tests en CI (mismo set de
  recuperación, ambos modos y ambos motores); T5 métricas de modalidad y degradaciones.
- **Bloqueantes de §3:** agregar "modalidad usada" al contrato es un **cambio de contrato OpenAPI**
  ("Consultar primero"); habilitar BM25/Lucene suma **dependencias nuevas**.

### HU-C · LLM-EP09-H12 — Evaluación de la calidad de recuperación con evaluador LLM (Capa 2)

- **Como** equipo de calidad del RAG · **Quiero** medir relevancia de fragmento, relevancia de
  contexto, context precision, fidelidad y cobertura sobre una **muestra** del set · **Para** decidir
  con evidencia las palancas de mejora (metadatos, reranking, granularidad) sin tocar el runner del
  benchmark.
- **Relación:** extiende la Capa 1 de `LLM-EP09-H08` (benchmark #3999) y consume el set de §10.1.
- **Métricas cubiertas:** las cinco de la Capa 2 (§10.1) sobre muestra; la **vista parametrizable de
  K** (recall@1/@3/@5 y MRR) se calcula de `rank_found` **sin migración** y sin alterar el KPI.
- **Criterios de aceptación:** corre sobre una **muestra** del set (no por consulta de producción);
  registra el juicio con su **versión/prompt**; **no altera** los KPIs existentes; admite ambos modos
  (SIN IA / CON IA); reutiliza `CitationCheck` para la parte verificable de fidelidad.
- **Tareas:** T1 contrato del evaluador (juicio por consulta/fragmento); T2 corrida sobre muestra +
  reporte por modo; T3 vista parametrizable de K y MRR desde `rank_found`; T4 persistencia **solo si
  se aprueba** (→ migración, aprobación §3); T5 pruebas con juicio simulado (`fake`), sin red en CI;
  T6 volcado en el reporte de #4006.
- **Bloqueantes de §3:** persistir resultados = **migración** (aprobación explícita); usar un modelo
  juez = llamada a proveedor → **por el AI Gateway (M1)**.

> HU-A y HU-B son **capacidades del sistema** ("Como sistema"): no acreditan la **V** de INVEST como
> funcionalidad de usuario, igual que este spike. **HU-C** es una **capacidad de calidad/medición**
> ("Como equipo de calidad"). Ninguna se carga en Taiga (Escenario D2).

---

## 12. Referencias

**Embeddings y modelos**
1. OpenAI — *Embeddings*: https://developers.openai.com/api/docs/guides/embeddings
2. OpenAI text-embedding-3-small pricing/MTEB: https://embeddingcost.com/openai · https://tokenmix.ai/blog/text-embedding-3-small-developer-guide-2026
3. Google — *Gemini API Embeddings*: https://ai.google.dev/gemini-api/docs/embeddings · *Gemini Developer API pricing*: https://ai.google.dev/gemini-api/docs/pricing
4. gemini-embedding-001 specs/pricing: https://www.getmaxim.ai/bifrost · https://cloudprice.net/models/google-gemini-2-embedding
5. Cohere — *Embed 5*: https://cohere.com/blog/embed-5 · *Embed v4*: https://docs.cohere.com/changelog/embed-multimodal-v4
6. Cohere Embed pricing: https://embeddingcost.com/cohere
7. Voyage AI — precios y familias: https://docs.litellm.ai/docs/providers/voyage · https://modelpricewatch.com/providers/voyage
8. Jina — *Embeddings*: https://jina.ai/embeddings · *jina-embeddings-v4*: https://arxiv.org/abs/2506.18902
9. Qwen3-Embedding: https://huggingface.co/Qwen/Qwen3-Embedding-0.6B · MTEB: https://leaderboard.mteb.org/models/Qwen/Qwen3-Embedding-4B
10. BAAI BGE-M3 y multilingual-e5 (model cards en Hugging Face)
11. MTEB Leaderboard: https://leaderboard.mteb.org/

**Motores léxicos**
12. ParadeDB — *Implementing BM25 in PostgreSQL*: https://www.paradedb.com/learn/search-in-postgresql/bm25
13. `pg_search` (PGXN): https://pgxn.org/dist/pg_search
14. `pg_fts` (PGXN): https://www.pgxn.org/dist/pg_fts
15. PostgreSQL — *Text Search Controls*: https://www.postgresql.org/docs/current/textsearch-controls.html
16. Apache Lucene: https://lucene.apache.org/
17. Meilisearch vs Typesense / OpenSearch: https://www.meilisearch.com/comparisons · https://typesense.org/docs/overview/comparison-with-alternatives.html
18. Typesense — BM25 issue #1373: https://github.com/typesense/typesense/issues/1373
19. FTS benchmark (Postgres/Typesense/Meilisearch/OpenSearch/SQLite): https://github.com/VADOSWARE/fts-benchmark

**Capa de decisiones**
20. TypeSafe AI — *System One*: https://docs.typesafe.ai/concepts/system-one
21. Jev — sitio oficial: https://jevtypesafeai.com/ · notas: https://jevmodel.org/ · pricing: https://mrjev.com/pricing
22. OpenRouter — Jev 1.13: https://openrouter.ai/typesafe/jev-1.13 · blog *Jev vs LLM-as-a-Judge*: https://openrouter.ai/blog/tutorials/jev-vs-llm-as-a-judge/
23. kNNGuard (guardrails, latencias/F1): https://arxiv.org/pdf/2607.02072
24. vLLM Semantic Router: https://arxiv.org/html/2603.04444v4
25. LLM Guard / NeMo Guardrails / Guardrails AI (documentación de cada proyecto)

**Otros**
26. pgvector: https://github.com/pgvector/pgvector
27. Documentos internos del proyecto: [`01 — Almacenamiento e ingesta`](01-almacenamiento-e-ingesta.md), [`02 — Spike RAG multifuente`](02-spike-rag-multifuente.md), [`03 — Operación y contrato de ingesta`](03-operacion-y-contrato-de-ingesta.md) y [`03-capacidades-de-ia/01 — Modelos, costos y contexto`](../01-modelos-costos-y-contexto.md).

**Selección, evaluación y calidad de recuperación**
28. Bhavsar, P. (Splunk) — *Cómo elegir un modelo de incrustación para RAG: por qué tus evaluaciones personalizadas superan a la clasificación pública*, 2026-09-14. (Artículo de proveedor: se cita como referencia, no como medición propia.)
29. Open-RAG — *Retrieval-Augmented Generation with In-Context Relevance* (ICML), Universidad de Ciencia y Tecnología de Hong Kong: fine-tuning del recuperador de extremo a extremo para la relevancia en contexto del RAG.

> Todas las cifras de precios y benchmarks son **fotos con fecha**; se verifican en la página oficial
> del proveedor antes de fijarlas. Las celdas `(a medir)` se completan con el plan de la §10.
