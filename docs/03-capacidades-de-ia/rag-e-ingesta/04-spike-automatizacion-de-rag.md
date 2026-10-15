# Spike 04 — Automatización de RAG (RAG comparado: SIN IA vs. CON IA vs. capa de decisiones con JEV)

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
   - 1.2. ¿Por qué recuperar y no embeber todo el corpus?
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
   - 4.9. El modo CON IA frente al contexto largo y al costo
5. [Capa de decisiones: JEV y sus alternativas](#5-capa-de-decisiones-jev-y-sus-alternativas)
   - 5.1. Qué es JEV
   - 5.2. Primitivas
   - 5.3. Alternativas en la misma categoría
   - 5.4. Los tres momentos en el RAG
   - 5.5. **Cómo se implementa**
6. [Estrategias transversales](#6-estrategias-transversales)
   - 6.1. Estrategias de chunking
   - 6.2. Caching semántico, compresión de contexto y descomposición de latencia
   - 6.3. Deduplicación de casi-duplicados (ingesta)
     - 6.3.1. Umbrales y parámetros: qué significa cada uno
7. [Cómo conviven los modos (conmutación y fallback)](#7-cómo-conviven-los-modos-conmutación-y-fallback)
8. [Comparativa integral](#8-comparativa-integral)
9. [Dictamen: qué implementar en cada caso y por qué](#9-dictamen-qué-implementar-en-cada-caso-y-por-qué)
10. [Plan de medición, riesgos y supuestos](#10-plan-de-medición-riesgos-y-supuestos)
   - 10.6. Casos límite de español e idiomas anidados
   - 10.7. Protocolo de comparación de modelos de embeddings (registro vivo)
11. [Historias derivadas propuestas (CA5)](#11-historias-derivadas-propuestas-ca5)
12. [Proceso operativo del RAG SIN IA](#12-proceso-operativo-del-rag-sin-ia)
    - 12.6. Contrato de entrada con Tema 02 (material por referencia autorizada)
    - 12.7. Ampliación del contrato: multiformato, `source_type` y `visibility`
13. [Referencias](#13-referencias)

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
  — documento de la cátedra versionado en el repo, usado por
  `RagIngestionServiceTest.uploadSampleLoadsTheSampleDocument`.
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

### 1.2. ¿Por qué recuperar y no embeber todo el corpus?

Con ventanas de contexto de un millón de tokens, la pregunta obligada es si el RAG sigue teniendo
sentido. La respuesta de este spike es que **la ventana sube el umbral del RAG, no lo elimina**, por
tres razones que aplican de lleno al modo CON IA ([§4.9](#49-el-modo-con-ia-frente-al-contexto-largo-y-al-costo)
las cuantifica):

1. **Precisión que se degrada con la longitud.** Los modelos aprovechan mejor la información al
   inicio y al final del contexto que en el medio (*Lost in the Middle*, Liu et al., 2023); varios
   modelos que anuncian ventanas grandes no sostienen su calidad a esa longitud (*RULER*, 2024) y la
   degradación se agrava cuando la coincidencia entre pregunta y respuesta no es literal (*NoLiMa*,
   2025; *context rot*, Chroma, 2025). Son **referencias externas fechadas** (§13), no medición
   propia.
2. **Cada consulta paga toda la ventana.** Aun con caché de prefijos, el costo de entrada crece con
   el corpus completo y no con los fragmentos que la pregunta realmente necesita (§4.9.2).
3. **Cita verificable como requisito funcional.** El criterio funcional de §1 exige respuesta
   **con cita verificable por documento/página**. Recuperar un conjunto acotado de pasajes hace
   verificable la cita; un prompt con el corpus entero no la vuelve más fácil de comprobar.

**Regla práctica (adaptada a este proyecto):** con menos de ~200.000 tokens de contenido **estable**
que cambia poco, embeber todo el corpus en el prompt con caché es una alternativa válida; por
encima de eso, o si hay **permisos por usuario/cohorte**, **actualizaciones frecuentes** o **cita
obligatoria**, se construye recuperación. En esta plataforma el material es multi-tenant (por
`scope_id`), cambia con cada alta de documento y exige cita: el default es **recuperar**.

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
- **Deduplicación:** MinHash / SimHash para descartar casi-duplicados en ingesta (método completo en `§6.3`).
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
        A3 --> A4["Dedup casi-duplicados<br/>(SimHash · §6.3)"]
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

> **Entrada de material (común a ambos modos).** La FASE 1 no arranca de una subida a Tema 07: el
> material **entra por referencia autorizada** de **Tema 02 (Cursos)** y se indexa desde el objeto
> referenciado. El contrato completo (eventos, descriptor, URL prefirmada, integridad por hash,
> códigos de fallo y puntos abiertos) está en **§12.6**; el modo (SIN IA / CON IA) decide *cómo se
> recupera*, no *cómo llega el material*.

#### 3.4.2. Instrucciones de implementación (paso a paso)

1. **Ingesta — extracción:** extraer texto por página (misma capa de extracción que el modo CON IA).
2. **Chunking estructural:** encabezados + párrafos; ventana de 300–500 palabras con solape de un
   párrafo; bloques atómicos (tablas/código) sin partir.
3. **Metadatos por chunk:** `document_id`, `scope_id` (clave de partición), `page_number`,
   `section_title`, `content_hash`, `idioma`, `visibilidad`.
4. **Dedup:** calcular MinHash/SimHash y descartar duplicados antes de indexar. Método, umbrales y
   puerto en `§6.3` (intra-documento; cross-corpus queda diferido).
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
   no respecto de la consulta; si ninguno lo es, la recuperación falló. Incluir los **casos límite
   de español y de idiomas anidados** ([§10.6](#106-casos-límite-de-español-e-idiomas-anidados)) en
   ese set: un buen score multilingüe en un ranking no los garantiza.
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
| **Multi-query retrieval** | Genera N variantes de la consulta, recupera por cada una y deduplica con RRF | Consultas cortas o ambiguas; suma una llamada LLM por consulta `(a medir)` |
| **Parent-document** | Recupera el chunk, devuelve el documento padre | Cuando el contexto vecino importa |
| **MMR** | Reordena por relevancia menos redundancia (parámetro λ de diversidad) | Corpus redundante (FAQs, apuntes solapados) |
| **Reranking** | Reordena el top-K con un cross-encoder | Cuando el top-K tiene ruido |
| **Búsqueda agéntica (multi-ronda)** | El modelo decide qué buscar, lee, reformula y vuelve a buscar, combinando palabras clave, vectores y fuentes estructuradas | Preguntas de varios pasos y fuentes estructuradas; **no** para FAQ |
| **GraphRAG / LazyGraphRAG** | Grafo de entidades + resúmenes por comunidad construidos al indexar | Preguntas **globales** sobre todo el corpus; **no** búsquedas puntuales |

**Fusión RRF (fórmula):** para cada documento $d$, $\text{score}(d) = \sum_{r} \frac{1}{k + \text{rank}_r(d)}$,
con $k$ constante (típico 60). No requiere calibrar escalas entre motores.

> **Dos arquitecturas que se documentan, no se adoptan por defecto:**
>
> - **Búsqueda agéntica.** El modelo conduce la consulta: elige qué buscar, lee los resultados,
>   reformula y vuelve a buscar, combinando palabras clave, vectores y estructuras. Sirve para
>   preguntas de varios pasos y para fuentes estructuradas. Su costo es el de **cada ronda**: otra
>   llamada al modelo sobre un contexto que crece (§4.9.2). Regla: **limitar las rondas, registrar
>   cada consulta** y dejar la recuperación híbrida de un paso para preguntas tipo FAQ.
> - **GraphRAG / LazyGraphRAG.** Construyen un grafo de entidades y resúmenes por comunidad en la
>   indexación; superan al RAG convencional en **exhaustividad y diversidad** para preguntas
>   globales sobre el corpus, a costa de una indexación costosa. LazyGraphRAG baja esa indexación al
>   orden del RAG vectorial. Regla: **vale para preguntas sobre todo el corpus** (temas recurrentes,
>   vínculos entre entidades), **no** para búsquedas puntuales. Fuera del alcance de adopción de este
>   spike (referencias en §13).
>
> **Recuperación multimodal (cross-ref).** Para documentos visuales (presentaciones, formularios,
> escaneos, gráficos) existe la recuperación por **imagen de página** (ColPali: vectoriza la página
> con un modelo visión-lenguaje y compara por interacción tardía). El proyecto ya trata la ingesta
> visual con un pipeline determinístico (OpenCV/Tess4J) en el
> [spike RAG multifuente](02-spike-rag-multifuente.md); la variante vectorial por página queda como
> opción documentada, no adoptada acá.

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

### 4.9. El modo CON IA frente al contexto largo y al costo

Este apartado responde, del lado del modo CON IA, la pregunta que abre el spike (§1.2): ¿por qué
recuperar si un modelo puede recibir un millón de tokens? Tres lecturas, todas de **método**, no de
medición propia.

#### 4.9.1. Por qué el modo CON IA sigue recuperando

- **Precisión:** la calidad del uso del contexto decae con la longitud (*Lost in the Middle*, 2023;
  *RULER*, 2024; *NoLiMa*, 2025; *context rot* de Chroma, 2025 — referencias externas fechadas, §13).
  Encontrar un dato aislado ("aguja") no es lo mismo que **razonar sobre un corpus desordenado**.
- **Costo:** cada consulta paga la ventana que se envía, no la que se usa. La caché abarata el
  prefijo, no lo vuelve gratis (§4.9.2).
- **Cita verificable:** el criterio funcional de §1 exige cita por documento/página; entregar al
  modelo 5–20 pasajes acotados hace la cita **verificable**, que es exactamente lo que la compuerta y
  `CitationCheck` (§5.4, §6) explotan.

**Conclusión:** el contexto largo no reemplaza la recuperación; **reubica el umbral**. Por debajo de
~200.000 tokens de contenido estable, embeber todo es defendible por **simplicidad**; por encima, o
con multi-tenant, cambios frecuentes o cita obligatoria, la recuperación es el default.

#### 4.9.2. Escenario de costo ilustrativo

> ⚠️ **Aritmética sobre precios de lista, no una medición de proyecto.** Supuestos explícitos:
> 100.000 consultas/mes; modelo de gama media a **USD 2 / millón de tokens de entrada** y
> **USD 10 / millón de salida**; **entrada en caché al 10 %** del precio de entrada; reranker a
> **USD 0,05 / millón**; pasajes de 500 tokens; sin recargo por contexto largo. Los precios se
> **reverifican en la página oficial** antes de fijarlos (§13, regla de evidencia).

| Escenario | Tokens por consulta | Por consulta | Por 100.000 consultas |
|---|---|---|---|
| **RAG híbrido con reranking** | 6.000 entrada · 500 salida · 50 pasajes reordenados | USD 0,018 | USD 1.825 |
| **Base completa de 200K, en caché** | 200.000 en caché + 500 entrada · 500 salida | USD 0,046 | USD 4.600 |
| **La misma base, sin caché** | 200.500 entrada · 500 salida | USD 0,406 | USD 40.600 |
| **Prompt de 1M, en caché** | 1.000.000 en caché + 500 entrada · 500 salida | USD 0,206 | USD 20.600 |
| **Búsqueda agéntica, 4 rondas** | 50.000 entrada · 1.500 salida en 5 llamadas | USD 0,12 | USD 12.000 |

**Lectura.**

1. **Indexar es barato; consultar es lo caro.** Vectorizar y contextualizar el corpus tiene costo
   único; la decisión de costo se juega por consulta.
2. **A este volumen el RAG cuesta ~2,5× menos que el prompt completo en caché** (USD 1.825 vs.
   USD 4.600 por 100.000): meterlo todo gana por **simplicidad**, no por precio.
3. **Sin caché, el contexto completo se vuelve prohibitivo** (USD 40.600), y la caché no aplica si
   el corpus cambia seguido.
4. **La búsqueda agéntica cuesta varias veces el RAG clásico** (USD 12.000): se reserva para
   preguntas que realmente la necesitan (§4.5), no como default.

> Esta tabla es la contraparte cuantitativa de la comparativa cualitativa de
> [§8](#8-comparativa-integral).

#### 4.9.3. Regla operativa del modo CON IA

- **Default:** recuperación híbrida de un paso (denso + léxico + reranker opcional) —§4.5.
- **Contexto completo:** solo para corpus chicos y estables (< ~200K tokens) y sin requisito de cita
  por página.
- **Búsqueda agéntica / GraphRAG:** solo para preguntas de varios pasos o sobre **todo el corpus**,
  con rondas y costo acotados (§4.5).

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
| **Caching semántico** | Cachear por similitud de embedding (≥ umbral), no por hash exacto | Consultas repetidas o parafraseadas: corta llamadas al LLM (§6.2) |
| **Compresión de contexto** | Filtrar/comprimir los chunks recuperados antes del LLM | Cuando el top-K no entra en la ventana del modelo (§6.2) |
| **Guardrails** | Anti-inyección de entrada + verificación de salida | Seguridad (RF-IA-04, RSK-09) |
| **Multi-tenant** | `scope_id` como clave de partición obligatoria | Aislamiento por curso/cohorte |
| **Trazabilidad** | `traceparent` + `X-Request-Id` | Requisito de plataforma |
| **Selección de embeddings** | Barrido propio con chunking y LLM fijos, a dimensión igualada (§4.2.1) | MTEB solo acorta la lista; la evaluación propia es la que decide |
| **Filtrado por metadatos** | Filtrar por `scope_id` **y** por metadatos de tiempo/versión del documento | El vector captura el tema, pero **no** calificadores temporales ni de versión |
| **Granularidad múltiple** | Indexar y recuperar en párrafo / sección / documento (parent-document) | Consultas cortas contra documentos largos fallan por desajuste de longitud |
| **Almacenamiento de vectores** | Embeddings separados del índice + cuantización (int8/binaria) como palanca de costo | Permite re-embeddear sin reconstruir el índice y baja storage/latencia |

### 6.1. Estrategias de chunking

El chunking es la decisión de la fase de ingesta con más impacto sobre la calidad del retrieval:
define qué unidad se embebe y se recupera. Es **transversal a los dos modos** (alimenta tanto el
índice léxico como el vectorial) y se documenta acá como método; **no** se implementa ni se elige en
este spike. Síntesis de las estrategias relevantes para producción (Baigency, 2026-06-21; se cita
como referencia, no como medición propia):

| Estrategia | Cómo corta | Costo de ingesta | Cuándo conviene |
|---|---|---|---|
| **Fixed-size** | por N caracteres/tokens con solape, sin respetar estructura | Bajo | baseline simple y predecible |
| **Recursive** | por jerarquía de separadores: párrafo → oración → línea → palabra | Bajo | **default** para texto corrido y documentación |
| **Document-aware** | por estructura del documento (headers Markdown/HTML, bloques de código) | Bajo | documentación técnica con secciones claras |
| **Semantic** | mide similitud de embeddings entre oraciones adyacentes y corta en los cambios de tema | Alto (embebe durante el chunking) | documentos sin estructura explícita o con alta variabilidad temática |
| **Parent-document** | indexa child chicos para buscar y devuelve el parent grande | Medio (dos copias) | cuando el contexto vecino es determinante (normativa, contratos) |
| **Agentic** | un LLM decide los puntos de corte semánticamente coherentes | Muy alto (LLM por documento) | alta precisión y volumen acotado |

**Tamaño de chunk orientativo por tipo de documento** (mismo origen):

| Tipo de documento | Tamaño recomendado | Solape | Estrategia |
|---|---|---|---|
| Documentación técnica estructurada | 400–600 tokens | 10–15 % | Document-aware + recursive |
| Artículos, blogs, libros blancos | 256–512 tokens | 15–20 % | Recursive o semantic |
| Contratos y documentos legales | 200–400 tokens | 20–25 % | Agentic o semantic |
| Transcripciones de reuniones | 150–300 tokens | 15 % | Semantic |
| FAQs y bases de conocimiento | 100–200 tokens | 0–10 % | Fixed o document-aware por entrada |

**Regla operativa de selección (evita sobre-ingeniería):** arrancar con **recursive ~512 tokens +
10 % de solape**, medir **recall@5** sobre el set de recuperación (§1.1) y **solo añadir complejidad**
(semantic, parent-document, agentic) si ese baseline **no alcanza `recall@5 ≈ 0.70`** o si el
diagnóstico por modo de fallo (§10.3) lo justifica.

> ⚠️ **Tokens, no caracteres.** Las cifras de la tabla son en **tokens**; la equivalencia práctica en
> español es ≈ 4 caracteres por token. Un chunker que mida en caracteres debe documentar su
> equivalencia para no comparar contra estos rangos de forma engañosa. Además, el tamaño debe
> respetar la **ventana del modelo de embeddings** elegido (§4.2): p. ej. `multilingual-e5-base`
> tiene 512 tokens y rinde mejor con chunks de 256–512.
>
> ⚠️ **Cambiar de estrategia obliga a re-indexar.** Los embeddings son del texto exacto recibido: si
> cambia el tamaño, el solape o la estrategia, los vectores resultantes no son comparables con los
> anteriores. El reproceso reutiliza el **worker de reindexado por `embedding_model`** (ya existente,
> `V58`); la calibración inicial conviene hacerla sobre un subconjunto antes de comprometer una
> re-indexación completa. `(a medir)`.

**Chunking ≠ context engineering.** El chunking decide **cómo se divide** el documento en la
indexación; el *context engineering* decide, **en la consulta**, qué fragmentos recuperados entran al
prompt, en qué orden y con qué instrucciones. Son capas complementarias: `§4.5` (retrieval) y la
compresión de contexto de `§6.2` operan la segunda; `§6.1` opera la primera.

### 6.2. Caching semántico, compresión de contexto y descomposición de latencia

Tres optimizaciones de producción que la literatura destaca y que este spike **documenta como
método** (su implementación nace como historia derivada; ver §10.4 y §11). Todas las cifras
dependen del corpus y del hardware objetivo: `(a medir)`.

**Descomposición de latencia.** La latencia de una consulta RAG se acumula en tres tramos: embedding
de la consulta, búsqueda ANN y llamada al LLM de generación. El `TTFB` (time to first byte) con
streaming del LLM es mucho menor que la respuesta completa, lo que mejora la latencia percibida. La
instrumentación de `§10.1` (Capa 3) debe registrar los tres tramos por separado para saber dónde
optimizar.

**Caching semántico.** A diferencia del cache por **hash exacto** de la consulta (solo sirve para
consultas idénticas), el cache semántico devuelve la respuesta ya generada cuando el embedding de la
consulta nueva supera un **umbral de similitud** con una consulta previamente respondida. En un tutor
con muchas consultas que son variaciones de las mismas preguntas frecuentes, es la palanca que más
reduce llamadas al LLM. Implica **tabla/proceso nuevo** (requiere migración, aprobación `§3`) y una
política de invalidación (retirar material o activar una versión nueva debe invalidar las entradas
afectadas).

**Compresión de contexto.** El espacio disponible para el contexto recuperado es
`ventana_del_modelo − prompt_de_sistema − salida_reservada`. Con K grande, conviene un paso de
filtrado/compresión antes de armar el prompt: descartar los chunks menos relevantes o resumirlos con
un modelo barato, en lugar de inflar la ventana. Suma una llamada por consulta → impacto en
latencia/costo `(a medir)`.

### 6.3. Deduplicación de casi-duplicados (ingesta)

Es **transversal a ambos modos**: el corpus limpio alimenta tanto el índice léxico como el vectorial.
Ocurre **solo en Fase 1 (ingesta, offline)**, entre el chunking (`§6.1`) y el indexado
(`§3.4.2` paso 5 / `§4.8` paso 4). Este apartado documenta **método**; no crea tablas, migraciones ni
dependencias (`§10.4`).

**Motivo.** Texto repetido o casi repetido (encabezados/pies, el mismo párrafo en dos versiones del
apunte, citas repetidas, artefactos de OCR) infla el corpus, hace que el mismo contenido ocupe varias
posiciones del top-K y **contamina la síntesis extractiva**, que cita verbatim y no filtra ruido. En
el modo léxico, además, ensucia el ranking de `ts_rank_cd`/BM25.

**Dos capas:**

| Capa | Mecanismo | Detecta | Costo |
|---|---|---|---|
| Exacta | `content_hash` (SHA-256) | mismo texto byte a byte | trivial |
| Aproximada | **SimHash** sobre texto normalizado | textos casi iguales (diferencias menores) | bajo |

La capa exacta es, además, la base de la **idempotencia** de la ingesta que ya exige `§3.4.6`. La
capa aproximada se aplica **después**, solo sobre lo que pasó la exacta.

**Alcance de esta versión: intra-documento.** Se deduplica dentro de un mismo material, sin estado
entre documentos. Es stateless, no requiere tabla de firmas ni migración, y cubre el caso dominante
(repetidos internos). La deduplicación **cross-corpus** (firmas persistidas + LSH) queda como
**opción futura**, a habilitar solo si la medición muestra duplicados que atraviesan documentos —
misma regla que `§6.1`: no agregar complejidad sin dato `(a medir)`.

**Método (determinístico, sin redes neuronales):**

1. **Normalizar** el texto del chunk reutilizando la tokenización base del modo léxico (`§3.4.2`
   paso 3): minúsculas → quitar acentos/diacríticos → quitar puntuación → colapsar espacios.
2. **SimHash:** hashear cada token con un hash de 64 bits determinístico (semilla fija), acumular
   `+peso`/`−peso` por bit según el token y tomar el signo de cada bit como firma del chunk.
3. **Comparar** por **distancia de Hamming** entre firmas; bajo el umbral, el chunk es
   casi-duplicado y se **descarta**.
4. Los coeficientes/semilla son **fijos** ⇒ mismo texto produce el mismo resultado (determinismo y
   pruebas reproducibles).

**Umbrales configurables (no hardcodeados), `(a medir)` — su significado en `§6.3.1`:**

| Parámetro | Default propuesto | Nota |
|---|---|---|
| `dedup.simhash.enabled` | `false` | se habilita por configuración externa (RF-IA-24) |
| `dedup.simhash.maxHamming` | 3 (de 64 bits) | mayor ⇒ más agresivo |
| `dedup.simhash.normalizeAccents` | `true` | alineado a la normalización de español (`§10.6`) |

**Puerto (hexagonal, `domain/rag` — algoritmo puro, sin Spring/JDBC):**

```java
public interface NearDuplicateDetector {
  /** Devuelve solo los chunks que NO son casi-duplicados entre sí (intra-documento). */
  List<DocumentChunk> distinct(List<DocumentChunk> chunks);
}
```

**Punto de enganche:** en `RagMaterialIndexer`, entre `TextChunker` y `VectorStorePort.indexChunks(...)`.

**Observabilidad:** registrar por documento `chunksTotales`, `descartadosExactos`,
`descartadosCercanos` y el umbral usado, con `traceparent`/`X-Request-Id` (insumo del diagnóstico por
modo de fallo, `§10.3`).

**Criterios de aceptación (orientativos; la implementación nace como historia derivada, `§11`):**

- Texto idéntico ⇒ 1 solo chunk; diferencias de espacios/mayúsculas/acentos ⇒ duplicado; temas
  distintos ⇒ **no** duplicado.
- Igual entrada ⇒ misma salida (determinismo), verificado por prueba repetida.
- La ingesta sigue siendo idempotente (`content_hash`).
- Sin regresión de `recall@3 ≥ 85 %` ni cruces de cohorte `= 0` respecto del baseline sin dedup
  (`LLM-EP09-H08`).

#### 6.3.1. Umbrales y parámetros: qué significa cada uno

Conviene distinguir **umbrales** (comparan un número contra un corte) de **parámetros estructurales**
(definen *cómo* se calcula, no un corte). Los primeros se calibran con datos; los segundos, con el
método.

| Elemento | Tipo | Valor propuesto | Qué controla |
|---|---|---|---|
| `dedup.simhash.enabled` | Interruptor | `false` | Enciende/apaga la capa aproximada |
| `dedup.simhash.maxHamming` | **Umbral** | 3 (de 64 bits) | Distancia de Hamming máxima para considerar casi-duplicado |
| `dedup.simhash.normalizeAccents` | Estructural | `true` | Si "canción" ≡ "cancion" antes de hashear |
| `dedup.minhash.shingleSize` *(cross-corpus, diferido)* | Estructural | 3 palabras | Tamaño del n-grama (*shingle*) |
| `dedup.minhash.minJaccard` *(cross-corpus, diferido)* | **Umbral** | 0,80 | Jaccard mínimo para considerar casi-duplicado |
| `dedup.lsh.bands` / `rows` *(cross-corpus, diferido)* | Estructural | 32 × 4 | Sensibilidad de LSH (recall vs. falsos positivos) |

**`dedup.simhash.enabled`.** No es un umbral. En `false`, solo corre el dedup exacto por
`content_hash` (comportamiento actual, cero riesgo); en `true`, activa SimHash. Se expone por
configuración externa (RF-IA-24) para poder medir antes/después sin redeploy.

**`dedup.simhash.maxHamming` (el umbral central).** El SimHash comprime cada chunk en un entero de
64 bits; dos chunks son casi-iguales si sus firmas difieren en pocos bits, medido por la **distancia
de Hamming**:

```
d_H(a, b) = popcount(a XOR b)     // 0 = idénticos, 64 = opuestos
```

El corte es: si `d_H ≤ maxHamming`, el chunk se considera casi-duplicado y se descarta.

- **↓ (1–2):** dedup conservador; puede dejar pasar algunos casi-duplicados (falsos negativos).
- **↑ (6–8+):** dedup agresivo; riesgo de borrar chunks distintos pero parecidos (falsos positivos).

**Por qué 3 es un default sólido.** Para dos firmas **no relacionadas**, cada bit es casi una moneda
al aire y la distancia esperada es ~32 bits. La probabilidad de que dos textos sin relación caigan
casualmente a ≤3 bits es

```
P(d_H ≤ 3) = [C(64,0)+C(64,1)+C(64,2)+C(64,3)] / 2^64
           ≈ 43.745 / 1,84·10^19  ≈ 2,4·10^-15
```

prácticamente imposible. Con `maxHamming = 8` la tasa aleatoria sigue en ~2,8·10⁻¹⁰: el límite
práctico no lo pone el azar sino la similitud semántica real entre chunks legítimamente distintos.

> ⚠️ **El "3 de 64" depende del ancho de la firma.** Con una firma de 128 bits hay que recalibrar con
> la misma fórmula `P(≤t) = Σ C(n,i)/2ⁿ`; no es "6" con la misma tasa.

**`dedup.simhash.normalizeAccents`.** No es un corte: decide qué cuenta como "igual" antes de
hashear. `true` ⇒ "canción" ≡ "cancion" (alineado a `§10.6`, tildes y elisiones). El resto de la
normalización (minúsculas, puntuación, espacios colapsados) es **fija**, no configurable, por
reproducibilidad.

**`dedup.minhash.shingleSize` (cross-corpus, diferido).** Tamaño de la ventana con que se corta el
texto en *shingles* (n-gramas). `k=2` ⇒ más sensible a diferencias pequeñas; `k=4–5` ⇒ más robusto a
reordenamientos locales pero detecta menos paráfrasis. Es estructural.

**`dedup.minhash.minJaccard` (cross-corpus, diferido).** Umbral sobre el **índice de Jaccard** entre
conjuntos de shingles:

```
J(A,B) = |A ∩ B| / |A ∪ B|        ∈ [0,1]
```

Si `J ≥ minJaccard` ⇒ casi-duplicados. Se **estima** con la firma MinHash (fracción de posiciones
coincidentes), no se calcula exacto. `0,6` es agresivo; `0,95` es casi solo idénticos.

**`dedup.lsh.bands` / `rows` (cross-corpus, diferido).** LSH evita comparar todos contra todos: la
firma de `k = bands × rows` valores se parte en bandas de `rows` filas y **dos chunks son candidatos
si coinciden exactamente en al menos una banda**. Con `k = 32 × 4 = 128`; más bandas ⇒ más recall y
más falsos positivos. La probabilidad de ser candidato para un Jaccard `s` es
`P = 1 − (1 − s^rows)^bands`, que es la fórmula de calibración del par (bands, rows).

**Capa exacta (`content_hash`).** Sin umbral: `hash(a) == hash(b)` ⇒ idénticos ⇒ se descarta. Es O(1)
por comparación y no arriesga falsos positivos; por eso corre **primero**.

**Flujo de decisión:**

```
chunk → ¿content_hash ya visto?  --sí--> descartar (exacto)
                                --no-->  ¿SimHash Hamming ≤ maxHamming?  --sí--> descartar (aprox.)
                                                                        --no--> indexar
```

**Regla de calibración (evita elegir a ojo):**

1. Empezar conservador (`enabled=false` hasta medir; `maxHamming=3`).
2. Correr sobre el set de `LLM-EP09-H08` y verificar **no regresión**: `recall@3 ≥ 85 %` y cruces de
   cohorte `= 0`.
3. Subir `maxHamming` solo si hay evidencia de duplicados que se escapan, re-midiendo cada vez.
4. Todas las celdas cuantitativas son `(a medir)` hasta correr sobre corpus real de cátedra (`#4000`).

> **Fuera de esta versión (bloqueante de `AGENTS.md` §3 si se adopta):** tabla de firmas para
> deduplicación cross-corpus (**migración Flyway**) y cualquier **dependencia nueva** de hashing.
> El algoritmo se implementa en Java puro (FNV-1a 64 + aritmética), sin sumar librerías.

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

> **La conmutación es sobre recuperación/síntesis, no sobre la ingesta.** Ambos modos comparten el
> **mismo contrato de entrada de material con Tema 02** (§12.6): el cambio de modalidad no altera
> cómo llega ni cómo se indexa el material.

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
- El **proveedor de embeddings** (local vs. cloud) y su **runtime** siguen `(a medir)`: el protocolo
  de §10.7 los mide y el **modelo ganador se registra en el ADR de embeddings** (ADR-023, precisando
  el alcance del ADR-025).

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
>
> ⚠️ **Salvedad (2026-10-10).** El runner vigente busca la fuente esperada **solo en el top-3**
> (`RagBenchmarkService.RECALL_K = 3`), así que `rank_found` vale **0..3** y `recall@5`/`MRR` **no**
> se pueden derivar de la corrida. Mientras no se cambie el runner, esas métricas salen de la
> **Vía A** (§10.7.5, `EmbeddingModelComparisonIT`), que rankea in-memory sin tope.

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

### 10.6. Casos límite de español e idiomas anidados

Un buen score en un ranking multilingüe **no** garantiza el comportamiento sobre el corpus real. El
set de recuperación (§1.1, §10.1) y el barrido de selección de embeddings (§4.2.1) deben incluir
casos que separan a un recuperador bueno de uno mediocre en nuestro idioma:

| Caso límite | Ejemplo | Por qué importa |
|---|---|---|
| **Tildes y elisiones** | `información` vs. `informacion`; `l'entreprise` vs. `entreprise` | El léxico y el tokenizador deben normalizar; el denso puede no distinguirlos |
| **Vocabulario regional** | `celular` / `móvil`; `computador` / `ordenador` | Sinónimos que un modelo entrenado en otro registro no cubre |
| **Idiomas anidados** | pregunta en un idioma sobre documentos en otro; términos en inglés dentro de texto en español | Frecuente con material técnico (Docker, Spring) |
| **Identificadores y formatos numéricos** | `NIT`, `SIRET`; `1.000,50` vs. `1,000.50` | Términos exactos y separadores locales que el denso suele perder |

Estos casos alimentan el diagnóstico por modo de fallo (§10.3): si el fallo se concentra en tildes o
sinónimos regionales, la palanca es normalización/híbrido, no cambiar el modelo.

### 10.7. Protocolo de comparación de modelos de embeddings (registro vivo)

> **Qué es.** La metodología para medir y comparar modelos de embedding sobre el set de recuperación
> (§1.1), **sin** crear tablas, migraciones ni dependencias (regla del spike y `AGENTS.md` §3). Es un
> **registro vivo**: se completa a medida que se corren mediciones, y su resultado final se vuelca en
> el **ADR de embeddings** ([ADR-023](../../00-gobierno-y-evolucion/adr/ADR-023-proveedor-de-embeddings-rag.md),
> precisando el alcance del [ADR-025](../../00-gobierno-y-evolucion/adr/ADR-025-arquitectura-doble-implementacion-rag.md),
> `Pendientes` #3). Objetivo: cerrar con **evidencia propia** la celda `(a medir)` del proveedor de
> embeddings; el leaderboard MTEB no decide (§4.2.1).

**Estado del registro** (se actualiza en cada corrida). `Vía` = **A** · harness offline (§10.7.5,
`EmbeddingModelComparisonIT`) o **B** · pipeline real/benchmark (§10.7.6). Toda celda sin medición
propia queda `(a medir)` (§10.7.9 #6).

| Candidato | Dims | Runtime | Vía | recall@3 | recall@5 | MRR | Lat. P50/P95 (query) | RAM/CPU | Costo USD/1M | ¿Ganador? | Fecha |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `multilingual-e5-base` (baseline) | 768 | ONNX en proceso | A·B | **100 %** | **100 %** | **1.000** | **8 / 10 ms** | **serv. ~1,48 GiB (marg. ~0,62 GiB) · ~35 ms CPU/consulta** | 0 | — (baseline) | 2026-10-10 |
| `nomic-embed-text` (Ollama local) | 768 | servicio local OpenAI-compatible | A·B | **100 %** | **100 %** | **0.967** | **30 / 38 ms** | **~0,32 GiB (servicio aparte; no suma a `llm-service`)** | 0 | — | 2026-10-10 |
| `multilingual-e5-small` | 384 | ONNX en proceso | A | **96,7 %** | **100 %** | **0.983** | **3 / 4 ms** | **serv. ~1,07 GiB (marg. ~0,21 GiB) · ~14 ms CPU/consulta** | 0 | — | 2026-10-10 |
| `multilingual-e5-large` | 1024 | ONNX en proceso | A | `(a medir)` | | | | | 0 | — | — |
| `paraphrase-multilingual-mpnet-base-v2` | 768 | ONNX en proceso | A·B | **93,3 %** | **100 %** | **0.909** | **6 / 8 ms** | **serv. ~1,48 GiB (marg. ~0,62 GiB) · ~30 ms CPU/consulta** | 0 | — | 2026-10-10 |
| `bge-m3` | 1024 | ONNX / servicio | A | `(a medir)` | | | | | 0 | — | — |
| OpenAI `text-embedding-3-small` @768 | 1536→768 | cloud (M1) | A | `(a medir)` | | | | ~0 | 0.02 | — | — |
| OpenAI `text-embedding-3-large` @768 | 3072→768 | cloud (M1) | A | `(a medir)` | | | | ~0 | 0.13 | — | — |
| Gemini `gemini-embedding-001` | 3072 | cloud (API directa; producto @768 vía M1) | A | **100 %** | **100 %** | **1.000** | **621 / 763 ms** | ~0 local (cloud) | 0.15 | — | 2026-10-10 |
| Cohere `embed-v4.0` @768 | 1536→768 | cloud (M1) | A | `(a medir)` | | | | ~0 | 0.12 | — | — |
| Voyage `voyage-3` @768 | 1024→768 | cloud (M1) | A | `(a medir)` | | | | ~0 | 0.06 | — | — |
| Jina `jina-embeddings-v3` | 1024 | cloud (API OpenAI-compatible) | A | **100 %** | **100 %** | **0.983** | **326 / 449 ms** | ~0 local (cloud) | free tier / pago | — | 2026-10-10 |
| … | | | | | | | | | | | |

> **Corrida del baseline (2026-10-10).** Corpus sintético `rag-benchmark-corpus.json` (16 fragmentos,
> 40 consultas: 30 con respuesta y 10 de abstención), `top_k = 8`. `recall@3` sale de la corrida del
> pipeline real (`RagQualityCalibrationIT`,
> [`calibracion-umbral.md`](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/calibracion-umbral.md):
> 100 %); `recall@5`, `MRR` y latencia, del harness de la Vía A
> ([`comparacion-embeddings-multilingual-e5-base.md`](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/comparacion-embeddings-multilingual-e5-base.md)).
> La latencia es **in-process** (mide solo el embedding de la consulta, sin ANN ni generación) y
> la RAM/CPU se midieron en el host de desarrollo (RAM del contenedor `llm-service` con
> `docker stats`/`VmRSS`; CPU con el harness), **no** en el pod objetivo (`(a medir)` en el pod).

> **Hallazgo (2026-10-10):** el runtime ONNX local **en proceso** del baseline tiene un footprint de
> RAM **elevado**. En el **servicio** arriba (`llm-service`, modelo cargado): RSS ~1,48 GiB, contra
> ~0,86 GiB con el ONNX apagado → **~0,62 GiB marginales** por el modelo int8
> (`model_quantized.onnx`, 278 MB). En un JVM aislado con solo el modelo: ~845 MB marginales (pico
> ~904 MB) y carga de ~5,7 s. CPU: **~35 ms de CPU por consulta** (ONNX multihilo, ~4 núcleos
> ocupados), latencia de muro 8/10 ms y ~117 consultas/s in-process; CPU en reposo ~0,3–1,3 %. Por
> eso el protocolo mide **dos ejes** a la vez: el *modelo* y el *runtime* (§4.3: en proceso vs.
> servicio aparte); el runtime puede cambiar la decisión sin cambiar el modelo.

> **Soporte en el código (2026-10-10).** La Vía B hoy solo es viable si el adapter entrega 768 dims
> sin parámetro extra: `OnnxLocalProviderAdapter` (modelo local de 768) y
> `OpenAiCompatibleProviderAdapter` (`POST {baseUrl}/v1/embeddings` con `model`+`input`, **sin**
> `dimensions`). `GeminiProviderAdapter` **no implementa `embed()`** y `OpenAiEmbeddingsClient` **no
> envía `dimensions`**: por eso OpenAI `text-embedding-3-*`, Gemini y los cloud >768 quedan en la
> Vía A hasta que exista ese soporte o se apruebe un cambio de adapter (§3 de `AGENTS.md`).

**Cómo se completa cada columna:**

| Columna | Insumo / comando |
|---|---|
| recall@3, recall@5, MRR | Vía A: `EmbeddingModelComparisonIT` (rankeo in-memory, `top_k = 8`); Vía B: `rag_benchmark_runs` / `RagBenchmarkService` |
| Lat. P50/P95 (query) | Vía A: cronometraje del harness (solo embedding); Vía B: `RagMetrics` |
| RAM/CPU | §10.7.7: `docker stats <llm-service>` / `ps -o rss` con el modelo cargado (pod objetivo) |
| Costo USD/1M | tokens reales × precio verificado de §4.2 (cloud siempre por el AI Gateway M1) |
| ¿Ganador? | los 8 criterios del ADR-025 + KPIs EP-09 (§10.7.8) |
| Fecha | fecha de la corrida (`AAAA-MM-DD`) |

#### 10.7.1. Regla de la misma vara (congelar variables de confusión)

| Se congela | Cómo |
|---|---|
| Chunking | `LLM_RAG_CHUNKING_SIZE/OVERLAP/MIN_SIZE` (hoy 1000/200/100) |
| Corpus y set de queries | el mismo `rag-benchmark-corpus.json` para todos los candidatos |
| Política de soporte | mismo `min_score`, `top_k`, `min_chunks` |
| LLM de síntesis | no interviene si se mide **solo retrieval** |
| Timeout | `llm.rag.embedding-timeout-ms` igual para todos |

#### 10.7.2. Restricción de dimensión (768)

`EmbeddingInvocationService.EXPECTED_DIMENSIONS = 768` y `rag_chunks.embedding` es `vector(768)`: un
candidato que **no** dé 768 dims no se puede medir por el pipeline real sin **migración** (aprobación
§3). Para cloud, usar el parámetro de dimensiones del proveedor (`dimensions=768` en OpenAI
`text-embedding-3-*`, `outputDimensionality=768` en Gemini); para el ranking por coseno, renormalizar
tras truncar no cambia el orden. Los modelos de otra dimensión nativa (p. ej. `bge-m3` 1024,
`e5-small` 384) solo se miden por la Vía A.

#### 10.7.3. Set de evaluación

- **Hoy:** `app/src/test/resources/rag-benchmark-corpus.json` (40 casos, 4 documentos, sintético
  `DRAFT_PENDING_CATEDRA`). Sirve para comparar **relativamente** entre modelos.
- **Real:** el corpus de cátedra `#4000` (`LLM-EP09-H08`). La comparación **definitiva** se hace con
  ese; el sintético no decide.

#### 10.7.4. Candidatos y elegibilidad

| Candidato | Dims | Vía A (harness) | Vía B (pipeline real) | Notas |
|---|---|---|---|---|
| `multilingual-e5-base` (ONNX, actual) | 768 | ✅ | ✅ (entrega 768 sin parámetro) | baseline; mide además RAM/CPU |
| `paraphrase-multilingual-mpnet-base-v2` (ONNX/MPNet) | 768 | ✅ | ✅ (prefijos e5 vacíos vía config) | alternativa a e5-base (ADR-023); medida 2026-10-10 (§10.7.11) |
| `nomic-embed-text` (Ollama/local) | 768 | ✅ | ✅ si el endpoint devuelve 768 nativas | vía `openai-compatible`; medida 2026-10-10 (§10.7.11) |
| `multilingual-e5-small` (ONNX) | 384 | ✅ | ❌ | menos recursos; medida el 2026-10-10 (§10.7.11) |
| Gemini `gemini-embedding-001` | 768 (`outputDimensionality`) | ✅ | ❌ | el adapter Gemini **no implementa `embed()`** (2026-10-10) |
| OpenAI `text-embedding-3-small/large` | `dimensions=768` | ✅ | ❌ | el cliente OpenAI-compatible **no envía `dimensions`** (2026-10-10) |
| Jina `jina-embeddings-v3` | 1024 nativo (768 con param) | ✅ | ❌ (requiere `dimensions`; probado con cambio temporal) | medida el 2026-10-10 (§10.7.11) |
| Cohere / Voyage | configurable a 768 | ✅ | ❌ | idem: sin parámetro de dimensión del lado del adapter |
| `bge-m3` | 1024 | ✅ | ❌ | descartado en ADR-023 |

> **Vía A vs. Vía B (2026-10-10).** La **Vía A** (harness offline) mide cualquier dimensión y no
> depende del adapter. La **Vía B** (pipeline real) solo funciona hoy si el adapter devuelve 768
> dims sin parámetro extra; ver la nota de soporte en el registro (arriba).

#### 10.7.5. Vía A — harness offline (recomendada para comparar)

Compara modelos **sin** tocar `rag_chunks`, **sin** migración y **sin** la restricción de 768 dims;
traduce el §4.2.1 ("congelar variables, cambiar solo el codificador"). **Harness usado durante el
spike (2026-10-10; no versionado):** `EmbeddingModelComparisonIT` (módulo `app`, `@EnabledIf` → salteado en CI si no hay
modelo/API key) que, por modelo:
1. lee `documents[].chunks[].text` del corpus **como viene** (sin re-chunkear);
2. calcula embeddings de chunks y queries con el modelo elegido, según la **familia**
   `LLM_EMBEDDING_FAMILY`: `onnx` local (`OnnxEmbeddingModel`) o cloud `openai`/`gemini`
   (`OpenAiEmbeddingModel` / `GoogleAiEmbeddingModel`), sin pasar por `EmbeddingInvocationService`;
3. rankea in-memory por coseno (`top_k = 8`) y calcula `recall@1/@3/@5` y `MRR`;
4. cronometra la latencia por consulta (P50/P95); RAM/CPU se miden aparte (§10.7.7);
5. escribe un **reporte markdown por modelo** (`comparacion-embeddings-<modelo>.md`).

Comandos:
```bash
# ONNX local
LLM_ONNX_LOCAL_MODEL_PATH=~/models/multilingual-e5-base/model_quantized.onnx \
LLM_ONNX_LOCAL_TOKENIZER_PATH=~/models/multilingual-e5-base/tokenizer.json \
./mvnw -pl app -am verify -Dtest=NoUnit -Dsurefire.failIfNoSpecifiedTests=false \
  -Dit.test=EmbeddingModelComparisonIT -Djacoco.skip=true

# Cloud (la API key va por entorno; NUNCA al repo ni a .env)
LLM_EMBEDDING_FAMILY=gemini LLM_EMBEDDING_MODEL=gemini-embedding-001 GEMINI_API_KEY=... \
./mvnw -pl app -am verify -Dtest=NoUnit -Dsurefire.failIfNoSpecifiedTests=false \
  -Dit.test=EmbeddingModelComparisonIT -Djacoco.skip=true
```

> La **familia e5** usa prefijos `query:`/`passage:`; **Gemini** usa `taskType`
> (`RETRIEVAL_QUERY`/`RETRIEVAL_DOCUMENT`); OpenAI/Gemini **no** llevan prefijos. Cloud se llama por
> **API directa** (fuera del M1; ver *caveat* en §10.7.11).

No crea tablas, migraciones ni dependencias.

#### 10.7.6. Vía B — validación in-place con el benchmark

Confirma el **finalista** en el pipeline real (pgvector HNSW + `SupportPolicy` + citas). Pasos:
1. registrar credencial y `model_deployment` del candidato (cloud: `baseUrl`+`apiKey`; local:
   `LLM_ONNX_LOCAL_*`);
2. asignar la función `embedding` de `function_model_config` a ese deployment;
3. **reindexar** (`RagReindexWorker`: reembebe los chunks con otro `embedding_model`) y esperar;
4. correr el benchmark y leer KPIs;
5. repetir por candidato, **uno por vez** (regla §4.2: nunca dos modelos activos a la vez);
6. reasignar al baseline al terminar.

**Harness usado durante el spike (2026-10-10; no versionado):** `RagEmbeddingViaBComparisonIT` (módulo `app`) automatiza el
circuito: registra el deployment del modelo elegido (`LLM_EMBEDDING_FAMILY` = `onnx` u `openai`),
carga el corpus, corre el benchmark real y escribe `via-b-<modelo>.md`. No crea tablas, migraciones ni
dependencias.

```bash
# Local ONNX
LLM_ONNX_LOCAL_MODEL_PATH=~/models/multilingual-e5-base/model_quantized.onnx \
LLM_ONNX_LOCAL_TOKENIZER_PATH=~/models/multilingual-e5-base/tokenizer.json \
./mvnw -pl app -am verify -Dtest=NoUnit -Dsurefire.failIfNoSpecifiedTests=false \
  -Dit.test=RagQualityCalibrationIT -Djacoco.skip=true
```

O con el servicio arriba (rol ADMIN): `POST ${app.api.private-path}/admin/rag/benchmark/runs` con
`{"course_cohort_id":"<uuid>","min_score":0.82,"top_k":8,"min_chunks":1}`.

#### 10.7.7. Medición de recursos

| Escenario | Cómo medir |
|---|---|
| ONNX en proceso | `docker stats <llm-service>` en reposo y en ingesta; `ps -o rss` del PID; `-XX:NativeMemoryTracking=summary` (memoria off-heap de ONNX) |
| Modelo en servicio aparte (TEI/pod) | `docker stats` del contenedor de embeddings |
| Cloud | RAM/CPU local ≈ 0; medir latencia de red |

Capturar **dos fotos**: (a) en reposo con el modelo cargado, (b) pico de ingesta. _Baseline medido
el 2026-10-10: ver §10.7.11._

#### 10.7.8. Criterio de decisión

El ganador se elige contra los **ocho criterios del ADR-025** y los **KPIs de EP-09**
(`recall@3 ≥ 85 %`, cita-o-abstención 100 %, 0 cruces). Como no se optimizan juntos, hay que
**declarar la prioridad** (p. ej. "soberanía no negociable" ⇒ solo locales; "footprint manda" ⇒
cloud con fallback SIN IA). El resultado completa la celda `(a medir)` de ADR-023/ADR-025.

#### 10.7.9. Salvaguardas

1. No crear migraciones ni tablas para medir (Vía A o harness efímero).
2. No agregar dependencias a `pom.xml` sin aprobación (§3 de `AGENTS.md`).
3. No mezclar modelos en un índice.
4. Todo cloud por el AI Gateway (M1); registrar costo con tokens reales.
5. No usar el **Golden Set** (evaluador pedagógico): esto es el set de recuperación del RAG.
6. Sin medición propia, la celda sigue `(a medir)`.

#### 10.7.10. Destino del resultado

1. IT de comparación (Vía A) + reporte markdown en `docs/06-…/ep-09/`.
2. Corrida del finalista (Vía B) sobre corpus de cátedra.
3. **El modelo ganador se registra en el ADR de embeddings** (ADR-023, precisando el alcance del
   ADR-025): proveedor y runtime adoptados, con la evidencia de §10.7 y su fecha.

#### 10.7.11. Resultados iniciales: e5 (base/small), mpnet, nomic, Jina y Gemini (2026-10-10)

Primeras corridas del protocolo. Corpus sintético `rag-benchmark-corpus.json` (16 fragmentos, 40
consultas: 30 con respuesta y 10 de abstención), `top_k = 8`. Tres modelos locales ONNX int8, uno
local como servicio aparte (Ollama) y uno cloud. Números **relativos** (§10.7.3).

**Recuperación** (harness Vía A, `EmbeddingModelComparisonIT`):

| Modelo | dims | recall@1 | recall@3 | recall@5 | MRR | Lat. P50 | Lat. P95 |
|---|---:|---:|---:|---:|---:|---:|---:|
| `multilingual-e5-base` (ONNX, baseline) | 768 | 100,0 % | 100,0 % | 100,0 % | 1.000 | 7 ms | 8 ms |
| `multilingual-e5-small` (ONNX) | 384 | 96,7 % | 100,0 % | 100,0 % | 0.983 | 3 ms | 4 ms |
| `paraphrase-multilingual-mpnet-base-v2` (ONNX) | 768 | 86,7 % | 93,3 % | 100,0 % | 0.909 | 6 ms | 8 ms |
| `nomic-embed-text` (Ollama local) | 768 | 93,3 % | 100,0 % | 100,0 % | 0.967 | 30 ms | 38 ms |
| `jina-embeddings-v3` (cloud) | 1024 | 96,7 % | 100,0 % | 100,0 % | 0.983 | 326 ms | 449 ms |
| `gemini-embedding-001` (cloud) | 3072 | 100,0 % | 100,0 % | 100,0 % | 1.000 | 621 ms | 763 ms |

Sobre este corpus sintético **la calidad separa**: e5-base, `nomic-embed-text`, Jina y Gemini llegan a
`recall@3` = 100 %; **mpnet queda en 93,3 %** (falla 4 casos en rank 1 y 2 en el top-3, con similitudes
de 0,27–0,58 en punteros / merge sort / memoria). En `recall@1`: e5-base/Gemini 100 %, e5-small y Jina
96,7 %, nomic 93,3 %, mpnet 86,7 %. Todos ≥ el KPI (85 %). El `recall@3` del baseline coincide con el de
la corrida del pipeline real (`RagQualityCalibrationIT` → 100 %). Detalle por caso de cada modelo
(rank y similitud coseno) en
[`…-multilingual-e5-base.md`](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/comparacion-embeddings-multilingual-e5-base.md),
[`…-multilingual-e5-small.md`](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/comparacion-embeddings-multilingual-e5-small.md),
[`…-paraphrase-multilingual-mpnet-base-v2.md`](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/comparacion-embeddings-paraphrase-multilingual-mpnet-base-v2.md),
[`…-nomic-embed-text.md`](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/comparacion-embeddings-nomic-embed-text.md),
[`…-jina-embeddings-v3.md`](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/comparacion-embeddings-jina-embeddings-v3.md)
y [`…-gemini-embedding-001.md`](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/comparacion-embeddings-gemini-embedding-001.md).

**Recursos** (host de desarrollo):

| Modelo | Carga | RSS servicio (reposo) | Marginal servicio | RSS probe (marginal/pico) | CPU/consulta | Throughput |
|---|---:|---:|---:|---:|---:|---:|
| `multilingual-e5-base` (ONNX) | ~5,7 s | ~1,48 GiB | ~0,62 GiB | +845 / 904 MB | ~35 ms | ~117 q/s |
| `multilingual-e5-small` (ONNX) | ~5,4 s | ~1,07 GiB | ~0,21 GiB | +623 / 680 MB | ~14 ms | ~302 q/s |
| `paraphrase-multilingual-mpnet-base-v2` (ONNX) | ~5,6 s | ~1,48 GiB | ~0,62 GiB | +847 / 905 MB | ~30 ms | ~138 q/s |
| `nomic-embed-text` (Ollama, servicio aparte) | ~1–2 s | — | — | ~327 MiB (`llama-server` + `ollama`) | n/d | n/d |
| `multilingual-e5-base` (**TEI**, servicio aparte) | ~1–2 min (descarga) | — | — | ~3,2 GiB (fp32) | n/d | n/d |
| `jina-embeddings-v3` (cloud) | — | ~0 local | ~0 local | — | ≈ 0 (offloaded) | limitado por red |
| `gemini-embedding-001` (cloud) | — | ~0 local | ~0 local | — | ≈ 0 (offloaded) | limitado por red |

**Vía B — pipeline real** (`RagEmbeddingViaBComparisonIT`): mismo corpus, indexado en `pgvector` HNSW y corrido por el benchmark real (`SupportPolicy` + citas):

| Modelo | recall@3 | cita | abstención | cruces entre cohortes | KPI |
|---|---:|---:|---:|---:|:---:|
| `multilingual-e5-base` (baseline) | 100,0 % | 100,0 % | 0,0 % | 0 | ✓ |
| `intfloat/multilingual-e5-base` (vía **TEI**, servicio aparte) | 100,0 % | 100,0 % | 0,0 % | 0 | ✓ |
| `paraphrase-multilingual-mpnet-base-v2` | 93,3 % | 100,0 % | 0,0 % | 0 | ✓ |
| `nomic-embed-text` | 100,0 % | 100,0 % | 0,0 % | 0 | ✓ |
| `jina-embeddings-v3` * | 100,0 % | 100,0 % | 0,0 % | 0 | ✓ |

\* **Jina** por Vía B requirió un cambio **temporal** en el adapter OpenAI-compatible (enviar
`dimensions=768`), **revertido** al terminar: la prueba quedó registrada, pero el cambio **no** se
conserva. En el estado actual del código, Jina solo entra por Vía A (ver §10.7.4).

> **`e5-base` como servicio (TEI).** Se probó el patrón "sacar el modelo del proceso": **TEI**
> (`ghcr.io/huggingface/text-embeddings-inference`) sirviendo `intfloat/multilingual-e5-base` y
> expuesto por `/v1/embeddings` OpenAI-compatible. `llm-service` lo consume con el provider
> `openai-compatible` (**sin cambios de código de ruteo**) y da `recall@3` = 100 %. Detalle: los
> prefijos e5 (`query:`/`passage:`) **no** se aplican por defecto (acá igual dio 100 %; se pueden
> agregar por config del adapter o del lado de TEI si el corpus real lo pide). **Recursos:** TEI con
> el modelo **fp32** ocupa ~3,2 GiB en **su** contenedor (aislado de `llm-service`).

> La Vía B **coincide** con la Vía A en `recall@3` (e5-base 100 %, mpnet 93,3 %, nomic 100 %): confirma que
> el pipeline real recupera igual que el harness offline. Los modelos que **no** entran por Vía B hoy
> necesitan cambio de adapter (OpenAI/Jina: parámetro `dimensions`; Gemini: implementar `embed()`) o
> migración (e5-small, 384 dims). La Vía B **exige reindexar** (operación de datos, no DDL).

> **Lectura (preliminar):** la calidad **separa**: e5-base, `nomic`, Jina y Gemini tocan el techo
> (`recall@3` 100 %); mpnet baja a 93,3 %. La otra mitad del trade-off es
> **latencia/costo/soberanía** (§8) vs. **footprint**: **in-process** (ONNX, ~0,2–0,6 GiB que **suman**
> al servicio) · **servicio aparte** (Ollama ~0,32 GiB; TEI con e5 fp32 ~3,2 GiB, que **no** suman a
> `llm-service` pero sí a la máquina) · **cloud** (~0 local pero ~326–763 ms por consulta y el material
> sale). Sobre corpus sintético **todavía no alcanza para decidir** (§10.7.3): falta el corpus de
> cátedra y casos difíciles (§10.6, §10.7.4). RSS del servicio sin ONNX (referencia del marginal):
> ~0,86 GiB.

> **Caveat de método (cloud).** La corrida de Gemini se hizo por **API directa con langchain4j** (fuera
> del AI Gateway M1), porque el adapter Gemini del servicio **no implementa `embed()`**: es una
> medición de **calidad del modelo**, no del camino productivo. En producto, cloud va **por M1**
> (§10.7.9 #4) y con `outputDimensionality=768` para entrar en `vector(768)`; acá se midió a **3072
> dims nativas**. Registrar el costo real con tokens sigue `(a medir)`. El candidato **OpenAI
> `text-embedding-3-small`** también se intentó el 2026-10-10, pero la cuenta respondió
> `insufficient_quota` (sin crédito): queda `(a medir)`.

<!--
  Nota operativa (no se renderiza) — qué hubo que tocar para que funcione cada proveedor y poder
  medir. NADA de código de producción; solo entorno + un harness de test.

  ONNX local (el proveedor `onnx-local` viene APAGADO por defecto y sin modelo distribuido):
  - Variables de entorno (solo para la corrida):
      LLM_ONNX_LOCAL_ENABLED=true
      LLM_ONNX_LOCAL_MODEL_ID=multilingual-e5-base
      LLM_ONNX_LOCAL_MODEL_PATH=/models/model_quantized.onnx
      LLM_ONNX_LOCAL_TOKENIZER_PATH=/models/tokenizer.json
  - Montaje de solo lectura del modelo dentro del contenedor:
      ~/models/multilingual-e5-base:/models:ro
  - Se aplicó con un overlay de Compose efímero FUERA del repo
    (compose.yaml + compose.debug.yaml + compose.onnx-probe.yaml temporal), recreando `llm-service`.
    Al terminar, el servicio se restauró a su estado original (LLM_ONNX_LOCAL_ENABLED=false) y se
    limpió el overlay. No se tocaron `compose.yaml`, `compose.debug.yaml` ni `.env`.
  - Los archivos del modelo (278 MB int8 + 17 MB tokenizer) NO se versionan (ADR-023): se descargan
    de https://huggingface.co/Xenova/multilingual-e5-base y se montan como volumen.
  - Para `multilingual-e5-small` (384 dims) se repitió el MISMO procedimiento apuntando el env y el
    overlay a ~/models/multilingual-e5-small (int8, 113 MB).
  - Para `paraphrase-multilingual-mpnet-base-v2` (MPNet, 768 dims, ~278 MB) se repitió igual, con un
    detalle: es de OTRA familia, así que NO lleva los prefijos e5 "query:"/"passage:". El harness los
    aplica SOLO si el model-id contiene "e5"; y para el pipeline (Vía B) los prefijos del provider se
    vacían por config (LLM_PROVIDER_ONNX_LOCAL_QUERY_PREFIX="" y _DOCUMENT_PREFIX="").

  OpenAI-compatible local (Ollama, Vía A):
  - Se corrió un contenedor `ollama/ollama` con `-p 11434:11434` y `ollama pull nomic-embed-text`
    (768 dims, gguf, 274 MB). El harness lo usó con LLM_EMBEDDING_FAMILY=openai,
    LLM_EMBEDDING_MODEL=nomic-embed-text, OPENAI_BASE_URL=http://localhost:11434/v1 y una api key
    dummy (OPENAI_API_KEY=ollama). Al ser servicio aparte, su RAM/CPU NO se suman a `llm-service`.
  - Es el camino más simple para probar cualquier endpoint OpenAI-compatible gratis (Ollama / Jina /
    Mistral) sin tocar producción. Jina (`jina-embeddings-v3`, 1024 dims) se midió con su free key
    (https://api.jina.ai/v1) pasada solo por entorno; NUNCA al repo.
  - TEI (Text Embeddings Inference): se levantó `ghcr.io/huggingface/text-embeddings-inference:cpu-latest`
    con `--model-id intfloat/multilingual-e5-base` en el puerto 8080 y se apuntó el provider
    `openai-compatible` a http://localhost:8080/v1 (sin cambios de código de ruteo). recall@3 = 100 %.
    RAM del contenedor TEI con fp32 ~3,2 GiB (aislada de llm-service). Es el patrón "modelo como
    servicio" para e5-base. Los prefijos e5 no se aplicaron (no hizo falta en el corpus sintético).

  Cloud (Gemini, Vía A):
  - El harness soporta LLM_EMBEDDING_FAMILY=onnx|openai|gemini. Para cloud se pasó la API key por
    entorno (GEMINI_API_KEY / OPENAI_API_KEY), NUNCA al repo ni a .env. Se usó la capa gratuita de
    Google AI Studio. OpenAI quedó bloqueado por falta de crédito (insufficient_quota) y NO se midió.
  - Gemini usa taskType distinto para query (RETRIEVAL_QUERY) y documento (RETRIEVAL_DOCUMENT);
    para cloud NO se aplican los prefijos e5 "query:"/"passage:" (solo la familia ONNX local los usa).
  - La llamada cloud fue DIRECTA con langchain4j (HttpClient del propio test), sin pasar por el AI
    Gateway M1, porque el adapter Gemini del servicio todavía no implementa embed(). Desviación
    consciente y acotada a la medición (ver Caveat de método arriba).
  - Harness usado en el spike (NO versionado): app/src/test/java/.../it/EmbeddingModelComparisonIT.java.

  Vía B (pipeline real):
  - Harness de Vía B usado en el spike (NO versionado): app/src/test/java/.../it/RagEmbeddingViaBComparisonIT.java. Registra el
    deployment (onnx-local u openai-compatible), indexa el corpus con el modelo y corre el benchmark
    real; escribe via-b-<modelo>.md. Se corrió con mpnet (93,3 % recall@3) y nomic/Ollama (100 %),
    coincidiendo con la Vía A. No crea tablas, migraciones ni dependencias.
  - Los modelos que no entran por Vía B hoy requieren cambio de adapter (OpenAI/Jina: dimensions;
    Gemini: embed()) o migración (e5-small 384). Nada de eso se hizo: son §3.
-->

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
- **Entrada:** el material entra por el **contrato con Tema 02** (ingesta por referencia autorizada,
  §12.6), implementado por **`LLM-EP09-H05`** (T13–T33). Este spike no duplica ese contrato: lo toma
  como la puerta de la FASE 1. La modalidad (SIN IA / CON IA) no cambia cómo llega el material.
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

## 12. Proceso operativo del RAG SIN IA

> **Qué es esta sección.** Aterriza en método operativo lo que el §3 comparó y el §9.1 dictaminó, y
> lo ancla al **código vigente** del servicio. No crea tablas, migraciones ni dependencias: cada paso
> que las exigiría queda marcado como **bloqueante de `AGENTS.md` §3** en §12.3. La doble
> implementación (SIN IA / CON IA) y su contrato común se congelan en
> [ADR-025](../../00-gobierno-y-evolucion/adr/ADR-025-arquitectura-doble-implementacion-rag.md).

### 12.1. Ficha de proceso

| Elemento | Definición |
|---|---|
| **Alcance** | Modo SIN IA (léxico/determinístico): sin red neuronal ni red; síntesis extractiva con cita o abstención |
| **Entrada** | `courseCohortId` (partición), `documentIds` autorizados, `pregunta`, `conversacionId`, `idempotencyKey`, identidad del alumno |
| **Salida** | Contrato `RagChatResponse` (respuesta + estado + fuentes + tokens) **+ modalidad usada** |
| **Parámetros configurables** | `SupportPolicy(minScore, topK, minChunks)` y `excludeSuspectChunks`, vía `RagSupportSettingsPort` (editables por ADMIN sin redeploy) |
| **Garantía** | Cero alucinación por construcción; determinismo total; costo marginal $0; no depende de cuota ni red |
| **Estados** | `OK`, `ABSTAINED_INSUFFICIENT_SUPPORT`, `ABSTAINED_INVALID_CITATION`, `BLOCKED_NO_SOURCE`, `UNAVAILABLE` |

**FASE 1 · INGESTA** (reutiliza la extracción vigente: `TikaDocumentExtractionAdapter`,
`PdfBoxTableExtractionAdapter`, `TesseractOcrAdapter`, `TextChunker`):

1. Extraer texto por página.
2. Chunking estructural determinístico: encabezados + párrafos; ventana de 300–500 palabras con
   solape de un párrafo; bloques atómicos (tablas/código) sin partir.
3. Metadatos por chunk: `document_id`, `course_cohort_id`, `page_number`, `section_title`,
   `content_hash`, idioma, visibilidad.
4. Dedup MinHash/SimHash antes de indexar (método en `§6.3`).
5. Indexar en Postgres: columna generada `tsvector` (`setweight` título 'A' + contenido 'B'), índice
   **GIN** e índice por `scope_id`.

**Punto de enganche en el código:** `RagIngestionService` y `RagMaterialIndexer` hoy llaman
`VectorStorePort.indexChunks(...)`; el modo SIN IA agrega, en el mismo paso, la escritura del índice
léxico (§12.2).

**FASE 2 · CONSULTA** (hoy en `RagChatService.doRespond`):

1. Filtro duro por documentos activos de la cohorte (`RagDocumentRepository.findActiveByCourse`).
2. Guardarraíl de entrada (`RagQueryGuardrail`); si falla → `BLOCKED_*` sin retrieval.
3. Tokenizar + stemming español (tildes/elisiones, vocabulario regional, idiomas anidados — §10.6).
4. Buscar por `ts_rank_cd` con `ORDER BY score DESC LIMIT :topK`.
5. **Compuerta** (`SupportPolicy`): sin `minChunks` fragmentos sobre `minScore` →
   `ABSTAINED_INSUFFICIENT_SUPPORT` (0 tokens).
6. **Síntesis extractiva** por plantilla, con citas verbatim `documento · página · sección`.
7. Observabilidad: latencia de retrieval, mejor score, motivo de abstención.

**Criterios de aceptación** (§3.4.6, ahora operativos): ingesta idempotente por `content_hash`;
aislamiento estricto por `course_cohort_id` (test que lo demuestra); funciona con la red caída;
siempre cita o abstención, nunca texto inventado.

### 12.2. Diseño de puertos y contrato (contra el código vigente)

**Estado actual.** El único camino es vectorial:

```
RagChatService → EmbeddingInvocationService.embed
              → RagRetrievalService.retrieve → VectorStorePort (PgVectorStoreAdapter)
              → SupportPolicy.evaluate → RagChatResponse
```

El contrato HTTP (`RagChatService.Response` → `RagChatResponse`) y la fuente de la política
(`RagSupportSettingsPort` / `SupportPolicyPort`) ya existen y se **reutilizan**.

**Puertos nuevos** (mismo principio que `VectorStorePort`: el motor concreto es un detalle de
infraestructura reemplazable):

```java
// domain/rag
public interface LexicalIndexPort {
  void indexChunks(UUID documentId, List<DocumentChunk> chunks);
  void deleteChunks(UUID documentId);
  List<DocumentChunk> getChunks(UUID documentId);
}

public interface LexicalSearchPort {
  List<DocumentChunk> searchTopK(
      UUID courseCohortId, List<UUID> documentIds, String query, int topK);
}
```

Se **reutiliza `DocumentChunk`**; el adaptador normaliza el score léxico a `[0,1]` y lo deja en
`similarityScore`, para que `RagCitationFactory` y la compuerta sigan operando sin cambiar de forma.

**Puerto de recuperación unificado y selector de modalidad** (HU-B T1/T2):

```java
public enum RagModality { CON_IA, SIN_IA }

public record RetrievalQuery(String text, float[] vector, int topK) { }

public interface MaterialRetrievalPort {
  RetrievalResult retrieve(UUID courseCohortId, List<UUID> documentIds, RetrievalQuery query);
  record RetrievalResult(List<DocumentChunk> chunks, RagModality modality) { }
}

public interface RagModalitySelector {   // configuración externa, no hardcodeada
  RagModality selected();
}
```

`RagRetrievalService` pasa a implementar `MaterialRetrievalPort` y despacha a `VectorStorePort` o a
`LexicalSearchPort` según el selector.

**Fallback automático CON IA → SIN IA** (ADR-025 decisión #4). Hoy, ante
`EmbeddingTimeoutException | InvalidEmbeddingException | ProviderUnavailableException |
BudgetExceededException`, `RagChatService` devuelve `UNAVAILABLE`; con el fallback reintenta por el
camino léxico y devuelve el mismo contrato, registrando modalidad y motivo con
`traceparent`/`X-Request-Id`.

**Contrato.** Agregar la **modalidad usada** a `RagChatResponse` (y al `Response` interno) es un
**cambio de contrato OpenAPI v1** → `AGENTS.md` §3 ("Consultar primero", §12.3).

### 12.3. Decisiones abiertas y bloqueantes

| # | Punto | Naturaleza | Resolución propuesta |
|---|---|---|---|
| 1 | `SupportPolicy.minScore ∈ [-1,1]` (coseno) vs. rango de `ts_rank_cd` | Regla de dominio | Normalizar el score léxico a `[0,1]` en el adaptador, o una política consciente de la modalidad; la regla vive en `domain`, no en el adapter |
| 2 | Agregar "modalidad usada" al contrato | Cambio OpenAPI v1 | Aprobación explícita (`AGENTS.md` §3) |
| 3 | Migración Flyway `rag_chunks_lexical` (+ GIN, + `scope_id`) | DDL | Aprobación explícita (`AGENTS.md` §3) |
| 4 | BM25 real (`pg_search`/`pg_fts`) o Lucene | Dependencia nueva | Solo si la calidad léxica medida no alcanza; aprobación explícita |
| 5 | Payload de `COURSE_ARCHIVED` (retiro por cohorte archivada) | Acuerdo con Tema 02 | Bloqueado hasta que Cursos fije el payload (adenda §6.1; §12.6) |
| 6 | Columnas `unit` / `topic` del material | DDL | Migración Flyway con aprobación explícita (`AGENTS.md` §3.1; H05 T33) |
| 7 | `visibility` del material (teoría vs. soluciones) | **Interno de Tema 07** (no del contrato) | Decisión 2026-10-15: `visibility` lo marca Tema 07 internamente; **fuera** del contrato con Cursos y sin filtro de tutor por ahora; su origen aún está sin definir (§12.7.5) |

### 12.4. Notas de diseño (insumos de la revisión de referencia)

Insumos de la revisión de método de `Baigency` (refs 30/31; **artículo de proveedor: se cita como
referencia, no como medición propia**, y sus cifras no se heredan como dato del proyecto):

- **Fundamento del motor léxico.** El modo SIN IA no es solo el *fallback* barato: el ranking
  léxico es **estructuralmente superior** en términos exactos, acrónimos y números de modelo que el
  denso diluye en el espacio semántico. Refuerza §10.6 (identificadores y formatos numéricos) y
  justifica mantener el índice léxico **aun con el modo CON IA disponible**.
- **En la síntesis extractiva pesa la *precision*.** En el modo generativo el LLM filtra ruido y el
  *recall* domina; en la síntesis extractiva no hay filtro: un fragmento irrelevante sobre el umbral
  se **cita textualmente** y contamina la respuesta. Por eso la calibración de `minScore`/`minChunks`
  del modo léxico debe priorizar *precision*, no solo `recall@3`.
- **Chunking y calidad de ingesta.** El rango de la revisión (300–700 tokens, 10–20 % de solape)
  coincide con el baseline del §6.1 (recursive ~512 + 10 %); y la advertencia de que un chunking que
  pierde estructura (títulos, tablas, listas) o incluye artefactos de OCR degradado **contamina el
  corpus** ya está cubierta por `IngestionQualityEvaluator` / `QualityThresholds` y por los
  adaptadores de extracción estructurada.

### 12.5. Mapa a las historias derivadas (HU-A / HU-B)

**HU-A `LLM-EP09-H10` — Indexado con y sin IA**

| Tarea | Qué falta | Dónde | Bloqueo |
|---|---|---|---|
| T1 índice léxico `tsvector`+GIN | Migración `rag_chunks_lexical` | `db/migration/V…` | §12.3 #3 |
| T2 puerto + selector de motor | `LexicalIndexPort` + adaptador + configuración | `domain/rag`, `adapter/out` | — |
| T3 enrutado por config | `llm.rag.index.mode` | configuración | — |
| T4 fallo de embeddings no aborta | **Ya cubierto** (un chunk sin vector no aborta) | `RagIngestionService` | — |
| T5 idempotencia + `scope_id` | **Ya cubierto** (`content_hash`, `scope_id`) | `rag_chunks` | — |
| T6 observabilidad | métricas de artefactos/motor/latencia | `RagMetrics` | — |

Lo genuinamente nuevo: **índice léxico + selector de motor**.

**HU-B `LLM-EP09-H11` — Consulta con contrato único y conmutación**

| Tarea | Qué falta | Dónde | Bloqueo |
|---|---|---|---|
| T1 puerto/contrato unificado | `MaterialRetrievalPort`; desacoplar `RagChatService` de `VectorStorePort` | `application/service` | — |
| T2 selector de modalidad por config | `RagModalitySelector` (+ configuración administrable) | config / `RagSupportSettingsPort` | — |
| T3 fallback + trazabilidad | reintento léxico ante fallo del camino IA | `RagChatService.doRespond` | — |
| T4 paridad de tests en CI | extender el benchmark a ambos modos | `RagBenchmarkService`, ITs | — |
| T5 métricas de modalidad | extender `RagMetrics` | `RagMetrics` | — |

**KPI de cierre:** los mismos del benchmark (§1.1, §10.1) — `recall@3 ≥ 85 %` y
`cross_cohort_violations = 0` — corridos sobre corpus real de cátedra (`#4000`).

### 12.6. Contrato de entrada con Tema 02 (material por referencia autorizada)

> **Qué es esta sección.** Ancla la **FASE 1 (ingesta)** de §3.4/§12.1 a su **puerta de entrada
> real**: el contrato con **Tema 02 (Cursos y Matrícula)**, dueño del material. El material **no se
> sube** a Tema 07: entra por **referencia autorizada**. **Este contrato es común a ambos modos**
> (SIN IA y CON IA): la modalidad elige *cómo se recupera*, no *cómo llega el material*. El contrato
> ejecutable es el AsyncAPI
> [`llm-service-courses-service-material-ingestion.asyncapi.yaml`](../../contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml);
> su implementación son las tareas **T13–T33 de `LLM-EP09-H05`**. Esta sección **no crea tablas,
> migraciones ni dependencias**.

**Mensajes (Kafka, envelope de plataforma de seis campos, `eventVersion: 1`):**

| Dirección | Tópico | `eventType` | Key | Efecto en Tema 07 |
|---|---|---|---|---|
| Entrada | `courses.events` | `COURSE_MATERIAL_PUBLISHED` | `courseCohortId` | Encola la ingesta de esa versión del material |
| Entrada | `courses.events` | `COURSE_MATERIAL_RETIRED` | `courseCohortId` | Retiro lógico (fuera de búsqueda; conserva filas y chunks) |
| Salida | `llm.events` | `MATERIAL_INDEXED` | `materialId` | Resultado: indexado, con `chunkCount` |
| Salida | `llm.events` | `MATERIAL_INDEXING_FAILED` | `materialId` | Resultado: fallo permanente, con `failureReason` |

> **Garantía *exactly-one-result*.** Por cada material y versión, Tema 07 publica **exactamente uno**
> de los dos resultados. Un material retirado no emite resultado. Los reintentos reutilizan el mismo
> `eventId`; Tema 07 deduplica por `eventId` **y** por `materialId + version + contentHash`.

**Descriptor del material (`COURSE_MATERIAL_PUBLISHED.payload`) y su uso:**

| Campo | Uso en Tema 07 |
|---|---|
| `materialId` | Identidad estable del material en Cursos; base de la idempotencia junto con `version` |
| `version` | Una versión mayor reemplaza el índice de la anterior; una menor o igual se ignora |
| `object.bucket` + `object.key` | Referencia persistida (`object_ref = bucket/key`); el nombre final es solo para mostrar |
| `object.uri` | URL **prefirmada de solo lectura** (30 min) para descargar el objeto; es un secreto, nunca se registra ni se devuelve |
| `contentHash` (`SHA-256`) | Se recalcula sobre los bytes descargados; si no coincide → `HASH_MISMATCH` y no se indexa |
| `sizeBytes` / `mediaType` / `sourceType` | Rechazo temprano por tope y tipo. `mediaType` pasa de `application/pdf` a un **enum de 12 MIME**; `sourceType` (`FILE`/`LINK`/`VIDEO`, default `FILE`) discrimina el tipo de material (§12.7) |
| `fileName` | Se muestra en las citas ("Fuente: … Pág. …") |
| `courseCohortId` | Clave de partición obligatoria y de auditoría; **es el `scope_id` del aislamiento** |
| `unit` / `topic` | Habilita el retrieval por cobertura del generador (dependen de columnas nuevas; ver puntos abiertos) |
| `language` | Idioma del material (ISO 639-1; default `es`) |
| `ownership` / `publishedAt` | Auditoría (docente que publicó, servicio dueño, instante) |

**Reglas que fija el contrato:**

1. **El archivo es de Tema 02.** Tema 07 lee por URL prefirmada y persiste **referencia + hash**;
   **no guarda copia** (`pdf_bytes = NULL`, `object_ref` + `content_hash` poblados).
2. **Aislamiento por `courseCohortId`** en cada chunk (misma clave que el `scope_id` de §3.4/§12.2):
   el filtro se aplica en el servidor, nunca en el prompt.
3. **Idempotencia y deduplicación:** `eventId` (tabla de consumidos) + `materialId + version + contentHash`.
4. **Códigos de fallo canónicos** (= `failureReason` de `MATERIAL_INDEXING_FAILED`):
   `OBJECT_NOT_FOUND`, `OBJECT_ACCESS_DENIED`, `HASH_MISMATCH`, `SIZE_LIMIT_EXCEEDED`,
   `UNSUPPORTED_MEDIA_TYPE`, `INVALID_FILE`, `EMBEDDING_UNAVAILABLE`, `QUALITY_CHECK_FAILED`.
   Objeto inexistente (`404`/`NoSuchKey`) es **temporal** (reintento con backoff 30 s/2 min/5 min);
   URL vencida o firma inválida (`400`/`403`) es **permanente** (`OBJECT_ACCESS_DENIED`).
5. **Correlación:** `traceparent` y `X-Request-Id` viajan como **headers Kafka**, nunca dentro del payload.

**Puntos abiertos del contrato (no bloquean el diseño del modo, sí la implementación puntual):**

| Punto | Estado |
|---|---|
| Payload de `COURSE_ARCHIVED` | **Bloqueado** con Tema 02 (adenda §6.1); el caso de uso `RagMaterialRetirementService` ya existe |
| Columnas `unit` / `topic` | Campo del contrato **sin columna**; requiere **migración** (aprobación `AGENTS.md` §3.1; H05 T33) |
| `visibility` (`STUDENT` / `TEACHER`) | **Ya no es del contrato**: lo marca Tema 07 internamente, sin filtro de tutor por ahora (§12.7.5) |
| Tope de tamaño | **20 MB** confirmado para todos los formatos (2026-10-15); el `max-upload-bytes` de 25 MB es interno y no aplica a este flujo (§12.7) |
| `media_type` multiformato | Ampliado a un **enum de 12 MIME** (ofimáticos, texto e imágenes); antes `const: application/pdf` (§12.7) |
| `source_type` (`FILE`/`LINK`/`VIDEO`) | `LINK` y `VIDEO` **propuestos** (Cursos los implementará); campos `url` / `transcript_url` a confirmar (§12.7) |
| B-7 (template vs. cohorte) | El AsyncAPI ya fija `courseCohortId` como partición, pero la pregunta template/cohorte sigue abierta con Tema 02 |

**Flujo de ingesta (una vez / al cambiar el corpus), anclado al contrato:**

```mermaid
flowchart LR
    C["Tema 02 · Cursos<br/>publica COURSE_MATERIAL_PUBLISHED"] --> L["CourseMaterialListener<br/>filtra eventType + dedup eventId"]
    L --> J["Encola job<br/>(rag_ingestion_jobs · QUEUED)"]
    J --> D["Descarga object.uri<br/>(URL prefirmada, sin Bearer)"]
    D --> H{"SHA-256 ==<br/>contentHash.value?"}
    H -- "No" --> F["FAILED · HASH_MISMATCH<br/>→ MATERIAL_INDEXING_FAILED"]
    H -- "Sí" --> X["Extracción + chunking<br/>(FASE 1 de §12.1)"]
    X --> I["Indexar (vectores y/o léxico)<br/>persiste object_ref + content_hash"]
    I --> OK["MATERIAL_INDEXED<br/>(chunkCount)"]
```

---

### 12.7. Ampliación del contrato: multiformato, `source_type` y `visibility`

> **Qué es esta sección.** Continúa §12.6 y documenta la **ampliación del contrato de ingesta** para
> cubrir los formatos que Cursos ya maneja, el campo `source_type` (`FILE`/`LINK`/`VIDEO`) y el
> tratamiento de `visibility`. Es insumo para la issue con Tema 02 y para las tareas de código de
> `LLM-EP09-H05`. **Este spike no crea tablas, migraciones ni dependencias**: registra el diseño, las
> decisiones y las tareas; cada cambio de código/DDL se aprueba y ejecuta aparte (`AGENTS.md` §3).
>
> **Origen de la discusión:** 2026-10-15 (EP-09, H05). Cursos confirmó que maneja y publica, por el
> **mismo flujo de transporte**, **PDF, Word, Excel, PowerPoint, CSV, TXT, PNG, JPG y WEBP** (máx
> **20 MB**), y que implementará **LINK** y **VIDEO**. El contrato vigente solo admitía
> `application/pdf` (`const`), así que cualquier otro material terminaba en la dead-letter de Tema 07.

#### 12.7.1. Formatos y allowlist MIME

| Formato | MIME |
|---|---|
| PDF | `application/pdf` |
| Word | `application/msword`, `application/vnd.openxmlformats-officedocument.wordprocessingml.document` |
| Excel | `application/vnd.ms-excel`, `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet` |
| PowerPoint | `application/vnd.ms-powerpoint`, `application/vnd.openxmlformats-officedocument.presentationml.presentation` |
| CSV | `text/csv` |
| TXT | `text/plain` |
| PNG | `image/png` |
| JPG | `image/jpeg` |
| WEBP | `image/webp` |

**OpenDocument y RTF quedan fuera**: el motor (Tika) los sabe leer, pero Cursos no los emite; el
contrato se alinea a lo que Cursos envía, no a la capacidad máxima del motor.

#### 12.7.2. Cómo viaja el material (evento ≠ transporte)

Conviene separar dos cosas que suelen confundirse:

1. **El evento `COURSE_MATERIAL_PUBLISHED`** es la **notificación**: Cursos publica un sobre Kafka con
   el *descriptor* (`material_id`, `source_type`, `object.uri`, `content_hash`, `media_type`, …).
   **El evento no lleva el archivo**, solo la referencia.
2. **El transporte del archivo** son los bytes en el **bucket compartido**: Tema 07 los descarga con la
   **URL prefirmada** (`object.uri`) y valida el **SHA-256** contra `content_hash`.

El flujo (evento + descarga por URL prefirmada) **no cambia** para el material de tipo archivo: lo
único que cambia es el **valor** de `media_type`. Todos los formatos viajan igual.

#### 12.7.3. Cambio de contrato propuesto (v1.2.0 → v1.3.0)

- **`media_type`**: `const: application/pdf` → **`enum`** de 12 MIME (§12.7.1).
- **`source_type`** (nuevo, **opcional**, `default: FILE`): `FILE | LINK | VIDEO`.
  - `FILE`: usa `object` + `content_hash` + `size_bytes` + `media_type` + `file_name`.
  - `LINK` *(propuesto)*: usa `url` (página web externa).
  - `VIDEO` *(propuesto)*: usa `url` (video) y, opcional, `transcript_url` (transcripción de Cursos).
- **Requisitos condicionales** (JSON Schema `allOf` con `if/then`): `FILE` exige los campos de archivo;
  `LINK`/`VIDEO` exigen `url`.
- **Sin cambios**: envelope, headers, `object`, `content_hash`, `size_bytes` (máx 20 971 520),
  `file_name`, `course_cohort_id`, `unit`, `topic`, `language`, `ownership`, `published_at`, y los
  eventos de resultado (`MATERIAL_INDEXED` / `MATERIAL_INDEXING_FAILED`).
- El contrato está en **dos** archivos y ambos deben quedar consistentes: el bilateral
  [`llm-service-courses-service-material-ingestion.asyncapi.yaml`](../../contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml)
  (el que lee el test de conformidad) y el principal
  [`llm-service.asyncapi.yaml`](../../contracts/llm-service.asyncapi.yaml).
- El contrato completo propuesto está en §12.7.11.

#### 12.7.4. Qué falta en código (hueco real)

El transporte (`ObjectDownloadPort` + `validateContentHash`) ya sirve a todos los formatos; **casi todo
el trabajo está después de la descarga**:

| Capa | Falta |
|---|---|
| `DocumentUploadValidator` | Allowlist de MIME (hoy `validatePdfMediaType` solo acepta PDF); firmas de imagen (PNG/JPEG/WEBP); regla explícita "texto: sin firma" |
| `TikaDocumentExtractionAdapter` | Aceptar `text/csv` y `text/plain` |
| Imágenes | No hay camino: `OcrPort` es PDF-page-based; falta `recognizeImage(byte[])` + branch por media type (imagen → OCR; OCR vacío → no se procesa) |
| `RagIngestionJobWorker` | `extractFile` exige firma `%PDF-`; enriquecimiento de diagramas debe condicionarse a `isPdf` |
| `CourseMaterialListener` | `rejectMetadata` exige `application/pdf`; **no parsea `source_type`** (hoy hardcodea `SourceType.FILE`) ni produce jobs LINK/VIDEO |
| Conformidad | `MaterialIngestionContractConformanceTest` afirma `media_type.const == application/pdf`; hay que reescribirlo contra el enum |

El motor interno **ya soporta LINK/VIDEO** (`SourceType`, migración V59, ramas `extract()` del worker,
`UrlExtractionPort`, `VideoTranscriptPort`): la implementación es de **cableado**, no de motor nuevo.

#### 12.7.5. `visibility` (interno de Tema 07 — diferido)

Decisión 2026-10-15: `visibility` (`STUDENT` / `TEACHER`) **no va al contrato con Cursos**. Lo marca
**Tema 07 internamente**, para otro proceso interno; su origen **aún está sin definir** y **no** se
filtra el tutor por ahora. Por lo tanto:

- No se agrega `visibility` al AsyncAPI (ni al bilateral ni al principal).
- No se incluye en la issue con Cursos.
- La migración `V100` (columna `visibility` en `rag_documents`/`rag_ingestion_jobs`) queda **reservada
  para esa tarea interna**, fuera de este cambio. El cambio de `media_type` **no requiere migración**:
  `media_type` ya existe como columna (`V89`, `VARCHAR(64)`), igual que `unit`/`topic` (`V97`).

#### 12.7.6. Librerías nuevas y OCR de imágenes

- **PNG/JPEG**: `ImageIO` los lee de fábrica → sin dependencia.
- **WEBP**: Java 21 no lo lee con `ImageIO`. Dependencia autorizada:
  `com.twelvemonkeys.imageio:imageio-webp` (en `app/pom.xml`), que se auto-registra por SPI y habilita
  `ImageIO.read(...)`. Verificar con `./mvnw -pl app dependency:tree -Dincludes=com.twelvemonkeys`.
- **OCR de imágenes**: extender `OcrPort` con `recognizeImage(byte[], Duration)` e implementarlo en
  `Tess4jOcrAdapter` (decodificar con `ImageIO` → `BufferedImage` → `Tesseract`), reusando pool y
  presupuesto.
- **Despliegue**: el OCR está apagado por defecto (`llm.rag.ocr.enabled=false`) y depende del binario
  Tesseract. Para indexar imágenes hay que **habilitar OCR** (`LLM_RAG_OCR_ENABLED=true`), tener
  `tessdata`, y respetar `llm.rag.max-processing-ms` / `llm.rag.ocr.max-pixels`.

#### 12.7.7. Casos de testeo

- **`DocumentUploadValidatorTest`**: acepta cada MIME de la allowlist; rechaza tipos ajenos con
  `UNSUPPORTED_MEDIA_TYPE`; acepta firmas PNG/JPEG/WEBP; texto sin firma no se rechaza por firma.
- **`TikaDocumentExtractionAdapterTest`**: extrae CSV y TXT.
- **`CourseMaterialListenerTest`**: cada `media_type` de la lista se encola; tipo fuera de la allowlist
  → dead-letter; parseo de `source_type`.
- **`RagIngestionJobWorkerTest`**: DOCX/PPTX se procesan; imagen → OCR → indexado; imagen sin texto →
  no se procesa; no-PDF no dispara diagramas.
- **`MaterialIngestionContractConformanceTest`**: `media_type` es enum y coincide con la allowlist.
- **IT (Testcontainers)**: E2E PPTX y PNG por evento; `FlywaySchemaTest` (V100 cuando aplique).
- **E2E**: casos de éxito y errores (`UNSUPPORTED_MEDIA_TYPE`, `HASH_MISMATCH`, `SIZE_LIMIT_EXCEEDED`,
  dead-letter).

#### 12.7.8. Guía de testeo de la documentación

El contrato es **documentación ejecutable**:

1. `./mvnw -pl app test -Dtest=MaterialIngestionContractConformanceTest` lee el YAML bilateral y lo
   compara con el código (si divergen, el CI falla).
2. Si se incorpora `@asyncapi/cli`: `npx @asyncapi/cli validate <archivo>` para ambos contratos.
3. **Coherencia entre las dos copias** del contrato (bilateral y principal): mismo `enum` de
   `media_type`, mismo `source_type`, mismo tope, misma `event_type` y required.
4. Verificador de enlaces de
   [`09-deteccion-de-repeticiones.md`](../../00-gobierno-y-evolucion/09-deteccion-de-repeticiones.md).
5. Revisión narrativa: `03-operacion-y-contrato-de-ingesta.md`, `05-.../ep-09/ingesta.md` y `README.md`,
   la adenda borrador y las menciones a "solo PDF".

#### 12.7.9. Issue para Cursos (resumen)

Se redacta una issue bilateral con: contexto, distinción evento/transporte, ampliación de `media_type`,
`source_type` (LINK/VIDEO propuesto), qué necesitamos de Cursos, criterios de aceptación, ejemplos y el
**contrato completo**. `LINK`/`VIDEO` quedan marcados **PROPUESTO** (no acordados aún con Tema 02).

#### 12.7.10. Gate de calidad

`git diff --check` → `./mvnw clean compile` → `./mvnw verify` → `./mvnw jacoco:report` (≥ 90 %), más la
prueba focalizada de validator/listener/worker/OCR y el test de conformidad del contrato.

#### 12.7.11. Contrato completo propuesto (v1.3.0)

`llm-service-courses-service-material-ingestion.asyncapi.yaml` — versión `1.3.0`:

```yaml
asyncapi: 3.0.0
info:
  title: LLM Service and Courses Service — Material Ingestion
  version: 1.3.0
  description: >
    Contrato de ingesta de material del curso entre courses-service (Tema 02, dueño del material)
    y llm-service (Tema 07, dueño del índice RAG).

    Canales: `courses.events` (COURSE_MATERIAL_PUBLISHED / COURSE_MATERIAL_RETIRED, publicados por
    Tema 02 y consumidos por Tema 07) y `llm.events` (MATERIAL_INDEXED / MATERIAL_INDEXING_FAILED,
    publicados por Tema 07 y consumidos por Tema 02).

    Envelope de plataforma de seis campos con event_version = 1, JSON plano, event_type en
    MAYÚSCULAS_CON_GUION_BAJO; los payloads de RAG usan snake_case. traceparent y X-Request-Id viajan
    como headers Kafka, nunca dentro del payload. Message key: `course_cohort_id` al publicar material
    y `material_id` al devolver el resultado.

    El archivo es de Tema 02 y se lee por URL prefirmada de solo lectura; llm-service no guarda copia:
    persiste referencia, hash SHA-256 declarado y chunks. La comparación del hash declarado contra los
    bytes descargados está implementada (T7606): si difiere, el material queda fallido con HASH_MISMATCH.

    El material puede llegar como archivo (source_type=FILE: documento ofimático PDF/Word/Excel/
    PowerPoint, texto plano CSV/TXT o imagen PNG/JPG/WEBP, por object.uri prefirmada + content_hash +
    size_bytes), como enlace (source_type=LINK: una URL externa) o como video (source_type=VIDEO: una
    URL de video, con transcript_url opcional). La extracción depende del tipo: Tika para documentos y
    texto, OCR para imágenes.

    LINK y VIDEO están PROPUESTOS: se definen en este contrato para cuando Cursos los implemente; su
    emisión y campos finales quedan a confirmar con Tema 02.

    ESTADO: los cuatro eventos están implementados en llm-service. COURSE_MATERIAL_PUBLISHED y
    COURSE_MATERIAL_RETIRED se consumen de `courses.events`; MATERIAL_INDEXED y MATERIAL_INDEXING_FAILED
    se publican por el outbox en `llm.events`, con resultado terminal, clasificación de errores y key
    `material_id`.
defaultContentType: application/json
servers:
  eventBus:
    host: event-bus:29092
    protocol: kafka
    description: >
      Bus de la plataforma, dentro de su red de Docker. Variable KAFKA_BOOTSTRAP. group-id de
      llm-service = tema-07-llm-service-group.
  mesh:
    host: tpi-plataforma.tail767776.ts.net:9092
    protocol: kafka
    description: El mismo bus visto desde la mesh (Tailscale).
channels:
  courses.events:
    address: courses.events
    x-topic-status: available
    description: >
      Dominio Cursos (Tema 02). courses-service publica; llm-service consume filtrando por event_type.
      Message key = course_cohort_id.
    messages:
      courseMaterialPublished: { $ref: '#/components/messages/CourseMaterialPublished' }
      courseMaterialRetired: { $ref: '#/components/messages/CourseMaterialRetired' }
  llm.events:
    address: llm.events
    x-topic-status: available
    description: >
      Dominio Evaluación LLM (Tema 07). llm-service publica el resultado de la ingesta;
      courses-service consume filtrando por event_type. Message key = material_id.
    messages:
      materialIndexed: { $ref: '#/components/messages/MaterialIndexed' }
      materialIndexingFailed: { $ref: '#/components/messages/MaterialIndexingFailed' }
operations:
  consumeCourseMaterialPublished:
    action: receive
    channel: { $ref: '#/channels/courses.events' }
    x-implementation-status: implemented
    x-producer: tema-02-courses-service
    x-message-key: course_cohort_id
  consumeCourseMaterialRetired:
    action: receive
    channel: { $ref: '#/channels/courses.events' }
    x-implementation-status: implemented
    x-producer: tema-02-courses-service
    x-message-key: course_cohort_id
  publishMaterialIndexed:
    action: send
    channel: { $ref: '#/channels/llm.events' }
    x-implementation-status: implemented
    x-producer: tema-07-llm-service
    x-message-key: material_id
  publishMaterialIndexingFailed:
    action: send
    channel: { $ref: '#/channels/llm.events' }
    x-implementation-status: implemented
    x-producer: tema-07-llm-service
    x-message-key: material_id
components:
  messages:
    CourseMaterialPublished:
      headers: { $ref: '#/components/schemas/MessageHeaders' }
      payload: { $ref: '#/components/schemas/CourseMaterialPublishedEvent' }
    CourseMaterialRetired:
      headers: { $ref: '#/components/schemas/MessageHeaders' }
      payload: { $ref: '#/components/schemas/CourseMaterialRetiredEvent' }
    MaterialIndexed:
      headers: { $ref: '#/components/schemas/MessageHeaders' }
      payload: { $ref: '#/components/schemas/MaterialIndexedEvent' }
    MaterialIndexingFailed:
      headers: { $ref: '#/components/schemas/MessageHeaders' }
      payload: { $ref: '#/components/schemas/MaterialIndexingFailedEvent' }
  schemas:
    MessageHeaders:
      type: object
      description: >
        Headers del mensaje Kafka (no forman parte del envelope JSON). event_version va solo en el
        envelope, no como header. La correlación nunca viaja en el payload.
      required: [eventId, eventType, traceparent, X-Request-Id]
      properties:
        eventId: { type: string, format: uuid, description: "Repite envelope.event_id." }
        eventType: { type: string, description: "Repite envelope.event_type." }
        traceparent: { type: string, description: "W3C trace context válido: 00-<32 hex>-<16 hex>-<2 hex>." }
        X-Request-Id: { type: string, minLength: 1, maxLength: 200, description: "Id de correlación obligatorio." }
    Envelope:
      type: object
      description: >
        Envelope común de plataforma: exactamente estos seis campos, todos obligatorios.
      required: [event_id, event_type, event_version, timestamp, producer, payload]
      additionalProperties: false
      properties:
        event_id: { type: string, format: uuid, description: "UUID único de esta instancia del evento." }
        event_type:
          type: string
          pattern: '^[A-Z0-9_]+$'
          description: "Hecho ya ocurrido, MAYÚSCULAS_CON_GUION_BAJO."
        event_version: { type: integer, const: 1, description: "La plataforma acepta solo 1." }
        timestamp: { type: string, format: date-time, pattern: 'Z$', description: "ISO-8601 UTC terminado en Z." }
        producer:
          type: string
          pattern: '^tema-\d{2}-[a-z0-9-]+$'
          description: "Microservicio emisor, formato tema-XX-service-name."
        payload: { type: object }
    MaterialObject:
      type: object
      description: >
        Referencia al objeto en el almacenamiento compartido. `uri` es una URL prefirmada de solo
        lectura, válida 30 minutos, y es un secreto: nunca se registra ni se devuelve al alumno.
      required: [bucket, key, uri]
      properties:
        bucket: { type: string, default: course-materials, description: "Bucket de Tema 02." }
        key:
          type: string
          pattern: '^cohorts/[^/]+/.+'
          description: "cohorts/{course_cohort_id}/...; el nombre final es solo para mostrar, no forma parte de la identidad."
        uri: { type: string, format: uri, description: "URL prefirmada de lectura, 30 minutos." }
    ContentHash:
      type: object
      description: "Huella declarada del objeto; se compara contra los bytes descargados (HASH_MISMATCH si difiere)."
      required: [algorithm, value]
      properties:
        algorithm: { type: string, const: SHA-256 }
        value: { type: string, pattern: '^[a-fA-F0-9]{64}$' }
    Ownership:
      type: object
      required: [uploaded_by, owner_service]
      properties:
        uploaded_by: { type: string, format: uuid, description: "Docente que publicó el material (auditoría)." }
        owner_service: { type: string, const: courses-service }
    CourseMaterialPublishedEvent:
      description: >
        Un material del curso pasó a READY. Key `course_cohort_id`. Tema 07 valida la forma del hash
        declarado y lee el archivo por `object.uri`, sea documento ofimático, texto plano o imagen.
        La extracción de texto depende del formato (Tika para documentos/texto, OCR para imágenes).
      allOf:
        - $ref: '#/components/schemas/Envelope'
        - type: object
          properties:
            event_type: { const: COURSE_MATERIAL_PUBLISHED }
            payload:
              type: object
              required:
                - material_id
                - version
                - course_cohort_id
                - ownership
                - published_at
              properties:
                material_id: { type: string, format: uuid, description: "Id estable del contenido en Cursos." }
                version: { type: integer, minimum: 1, description: "En esta etapa siempre 1." }
                source_type:
                  type: string
                  description: >
                    Tipo de origen del material. FILE: archivo en el storage compartido (usa object,
                    content_hash, size_bytes, media_type, file_name). LINK: página web externa (usa
                    url). VIDEO: video con transcripción (usa url y transcript_url opcional). Si se
                    omite, se asume FILE. LINK y VIDEO están PROPUESTOS (a confirmar con Cursos).
                  enum: [FILE, LINK, VIDEO]
                  default: FILE
                object: { $ref: '#/components/schemas/MaterialObject' }
                content_hash: { $ref: '#/components/schemas/ContentHash' }
                size_bytes: { type: integer, minimum: 1, maximum: 20971520, description: "Tope efectivo 20 MB." }
                media_type:
                  type: string
                  description: >
                    Tipo declarado del material. Debe corresponder al formato real del objeto.
                    Un tipo fuera de esta lista se rechaza con UNSUPPORTED_MEDIA_TYPE.
                  enum:
                    - application/pdf
                    - application/msword
                    - application/vnd.openxmlformats-officedocument.wordprocessingml.document
                    - application/vnd.ms-excel
                    - application/vnd.openxmlformats-officedocument.spreadsheetml.sheet
                    - application/vnd.ms-powerpoint
                    - application/vnd.openxmlformats-officedocument.presentationml.presentation
                    - text/csv
                    - text/plain
                    - image/png
                    - image/jpeg
                    - image/webp
                file_name:
                  type: string
                  pattern: '^[^/\\]+$'
                  description: "Nombre para mostrar; sin separadores de ruta."
                url:
                  type: string
                  format: uri
                  description: >
                    LINK: URL de la página web a extraer. VIDEO: URL del video. PROPUESTO (a confirmar
                    con Cursos).
                transcript_url:
                  type: string
                  format: uri
                  description: >
                    VIDEO: URL del endpoint de transcripción de Cursos (opcional; si falta, Tema 07
                    obtiene la transcripción de los subtítulos del proveedor). PROPUESTO.
                course_cohort_id: { type: string, format: uuid, description: "Clave de partición y de auditoría." }
                unit: { type: string, description: "Título de la sección; se omite si cuelga directo de la cohorte." }
                topic: { type: string, description: "Título del contenido." }
                language: { type: string, pattern: '^[a-z]{2}$', default: es, description: "ISO 639-1; por defecto es." }
                ownership: { $ref: '#/components/schemas/Ownership' }
                published_at: { type: string, format: date-time, pattern: 'Z$' }
              # Requisitos condicionales por source_type. En JSON Schema, `properties` no obliga a que
              # la propiedad exista: el `if` se cumple cuando source_type es FILE o está ausente (default).
              allOf:
                - if: { properties: { source_type: { const: FILE } } }
                  then: { required: [object, content_hash, size_bytes, media_type, file_name] }
                - if: { properties: { source_type: { const: LINK } } }
                  then: { required: [url] }
                - if: { properties: { source_type: { const: VIDEO } } }
                  then: { required: [url] }
    CourseMaterialRetiredEvent:
      description: "Baja lógica de un material publicado. Key `course_cohort_id`. Tema 02 no borra el objeto sin haber emitido antes este evento."
      allOf:
        - $ref: '#/components/schemas/Envelope'
        - type: object
          properties:
            event_type: { const: COURSE_MATERIAL_RETIRED }
            payload:
              type: object
              required: [material_id, version, course_cohort_id, retired_by, retired_at]
              properties:
                material_id: { type: string, format: uuid }
                version: { type: integer, minimum: 1 }
                course_cohort_id: { type: string, format: uuid, description: "Clave de partición y de auditoría." }
                retired_by: { type: string, format: uuid }
                retired_at: { type: string, format: date-time, pattern: 'Z$' }
    MaterialIndexedEvent:
      description: "Resultado terminal exitoso de la ingesta, publicado por el outbox. Key `material_id`."
      allOf:
        - $ref: '#/components/schemas/Envelope'
        - type: object
          properties:
            event_type: { const: MATERIAL_INDEXED }
            payload:
              type: object
              required: [material_id, version, course_cohort_id, chunk_count]
              properties:
                material_id: { type: string, format: uuid }
                version: { type: integer, minimum: 1 }
                course_cohort_id: { type: string, format: uuid }
                chunk_count: { type: integer, minimum: 0 }
    MaterialIndexingFailedEvent:
      description: >
        Fallo terminal de la ingesta, publicado por el outbox. Key `material_id`. El registro
        guarda el motivo, nunca el contenido.
      allOf:
        - $ref: '#/components/schemas/Envelope'
        - type: object
          properties:
            event_type: { const: MATERIAL_INDEXING_FAILED }
            payload:
              type: object
              required: [material_id, version, course_cohort_id, failure_reason]
              properties:
                material_id: { type: string, format: uuid }
                version: { type: integer, minimum: 1 }
                course_cohort_id: { type: string, format: uuid }
                failure_reason:
                  type: string
                  enum:
                    - OBJECT_NOT_FOUND
                    - OBJECT_ACCESS_DENIED
                    - HASH_MISMATCH
                    - SIZE_LIMIT_EXCEEDED
                    - UNSUPPORTED_MEDIA_TYPE
                    - INVALID_FILE
                    - EMBEDDING_UNAVAILABLE
                    - QUALITY_CHECK_FAILED
```

---

## 13. Referencias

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
28. Contrato con Tema 02 (Cursos) — ingesta por referencia autorizada: AsyncAPI [`llm-service-courses-service-material-ingestion.asyncapi.yaml`](../../contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml) (implementación H05, T13–T33) y adenda borrador [`tema-02-adenda-ingesta-rag-borrador.md`](../../contracts/equipos/tema-02-adenda-ingesta-rag-borrador.md). Insumo de §12.6.

**Selección, evaluación y calidad de recuperación**
29. Bhavsar, P. (Splunk) — *Cómo elegir un modelo de incrustación para RAG: por qué tus evaluaciones personalizadas superan a la clasificación pública*, 2026-09-14. (Artículo de proveedor: se cita como referencia, no como medición propia.)
30. Open-RAG — *Retrieval-Augmented Generation with In-Context Relevance* (ICML), Universidad de Ciencia y Tecnología de Hong Kong: fine-tuning del recuperador de extremo a extremo para la relevancia en contexto del RAG.

**Chunking y optimización de producción**
31. Baigency (Diego Parada) — *Retrieval-Augmented Generation (RAG): guía técnica 2026*, 2026-06-14. Insumo de §4.5 (MMR, multi-query), §4.6 (reranking) y §6.2 (caching semántico, compresión de contexto, latencia). (Artículo de proveedor: se cita como referencia, no como medición propia.)
32. Baigency (Diego Parada) — *Chunking en RAG: estrategias de fragmentación que funcionan*, 2026-06-21. Insumo de §6.1. (Artículo de proveedor.)

**Contexto largo, recuperación avanzada y multimodal**
33. Liu, N. F. et al. — *Lost in the Middle: How Language Models Use Long Contexts*, 2023 (arXiv:2307.03172). Insumo de §1.2 y §4.9.
34. Hsieh, C.-P. et al. — *RULER: What's the Real Context Size of Your Long-Context Language Models?*, 2024. Insumo de §1.2 y §4.9.
35. Modarressi, A. et al. — *NoLiMa: Long-Context Evaluation Beyond Literal Matching*, 2025. Insumo de §1.2 y §4.9.
36. Chroma — *Context Rot: How Increasing Input Tokens Impacts LLM Performance*, 2025. Insumo de §1.2 y §4.9. (Informe de proveedor.)
37. Microsoft Research — *GraphRAG: Unlocking LLM discovery on narrative private data*, 2024, y *LazyGraphRAG*. Insumo de §4.5.
38. Faysse, M. et al. — *ColPali: Efficient Document Retrieval with Vision Language Models*, ICLR 2025. Insumo de §4.5, con cross-ref al [spike RAG multifuente](02-spike-rag-multifuente.md).

> Todas las cifras de precios y benchmarks son **fotos con fecha**; se verifican en la página oficial
> del proveedor antes de fijarlas. Las celdas `(a medir)` se completan con el plan de la §10.
