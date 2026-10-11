# Moderación: golden set coherente con el corpus (diseño de MOD-H12 · H12-T01)

> **Estado: reglas aprobadas por Juli el 2026-10-11; migración `V86` y contrato `3.5.0` aprobados el
> mismo día.** La sección 7 describe la persistencia y la API (H12-T03, H12-T05, H12-T07).

## 1. Qué resuelve

El moderador se mide con dos listas: el **calibration set** (práctica, lo edita el ADMIN desde H09) y el
**golden set** (examen, solo lectura). La **política** es la tabla `categoría → severidad` que sale de
mirar la práctica. H12 evita que el examen diga una cosa y la política otra, sin que nadie pueda acomodar
el examen para aprobar.

## 2. Hallazgo del repo que ajusta lo planeado

H09 ya está en `develop`: el corpus vive en la base (`CorpusCase`, `ModerationCorpusPort`) y el golden se
lee con `golden()`. Hoy el mapa categoría → severidad es una constante del código (`CorpusCategories`) y
`CorpusCaseRules.validate` rechaza un caso cuya severidad no sea la de su categoría. Por eso, **con las
reglas de H09 todas las categorías son unánimes por construcción**. La unanimidad sigue siendo una red de
seguridad (datos sembrados o tocados a mano) y pasa a ser la regla real cuando MOD-H10 deje cambiar el mapa.
La política se deriva leyendo la base, no el `.jsonl`.

## 3. Reglas

| N.º | Regla | CA |
|---|---|---|
| R1 | La política se **deriva** del calibration set: para cada categoría, la severidad de sus casos. Solo entran casos del set `CALIBRATION`; un caso del golden rompe la derivación. | CA1, CA4 |
| R2 | Una categoría es **unánime** si todos sus casos no dudosos tienen la misma severidad. Si no lo es, se informa con los casos en conflicto y **no se activa**. | CA1 |
| R3 | Los casos `doubtful` **no cuentan** para la unanimidad, pero se listan en el informe. Una categoría con solo casos dudosos no queda en la política. | CA8 |
| R4 | Solo un cambio del **mapa** categoría → severidad crea un golden nuevo. Cambiar umbrales no. El golden se identifica por el hash de sus etiquetas; varias políticas pueden compartirlo. | CA9 |
| R5 | El golden nuevo es una versión **inmutable** con los mismos textos y las etiquetas reasignadas por categoría, con el diff contra la anterior y pareada con la versión de política. (H12-T03) | CA2 |
| R6 | Invariante (a): cada caso del golden tiene la severidad que la política asigna a su categoría. Si no, **bloquea**. | CA3 |
| R7 | Invariante (b): ningún mensaje está en ambos sets, ni como copia ni con una palabra cambiada (`CorpusOverlap`, D-8). Si lo hay, **bloquea** y nombra los dos casos. | CA3 |
| R8 | Invariante (c): una categoría de la política sin casos en el golden es una **advertencia** "sin cobertura". Un caso del golden cuya categoría ya no está en la política **sale del examen** y se lista como advertencia. | CA3, CA6 |
| R9 | Mínimo de las categorías **protegidas** (`threat`, `threat_insult`, `coercion`, `hate`): **3 casos en el corpus y 3 en el golden**. Por debajo del mínimo (incluido cero casos en el golden) **bloquea**. | CA6, CA7 |
| R10 | Regla de transición: la **primera política** se activa igual con advertencia aunque una protegida esté bajo el mínimo (hoy `hate`, `coercion` y `threat_insult`). El mínimo bloquea solo los cambios posteriores. | CA7 |
| R11 | Los informes nombran reglas, casos (`c-001`, `g-001`) y categorías; **nunca el texto de un mensaje**. | Seguridad |

El mínimo cuenta todos los casos de la categoría, también los dudosos. Los casos que faltan los carga una
persona; el sistema no inventa casos.

## 4. Ejemplo

El ADMIN quiere pasar `insult` de MEDIA a ALTA y cambia sus 7 casos de práctica.

1. R1 y R2: los 7 dicen ALTA, `insult` es unánime y la política dice `insult → ALTA`. Si uno quedara en
   MEDIA, el informe lo nombra y no se activa.
2. R4 y R5: cambió el mapa, así que nace el golden v2 con los 13 casos `insult` en ALTA y los textos intactos.
3. R6 a R10: el chequeo repasa el golden v2. `hate` (1 caso de práctica y 2 de examen) está bajo el mínimo;
   como es la primera política solo avisa.

## 5. Estado del corpus sembrado (2026-10-11)

| Categoría protegida | Práctica | Golden | Resultado |
|---|---|---|---|
| `threat` | 5 | 9 | cumple |
| `threat_insult` | 1 | 2 | advertencia (primera política) |
| `coercion` | 2 | 2 | advertencia (primera política) |
| `hate` | 1 | 2 | advertencia (primera política) |

Un test (`CorpusCoherenceCheckTest`) verifica estas cifras contra los `.jsonl`, y falla si cambian sin que
este documento cambie.

## 6. Dónde vive en el código

- `moderation/domain/CorpusPolicy`: deriva la política y detecta conflictos (R1 a R3).
- `moderation/domain/CorpusCoherenceCheck`: chequeos R6 a R10 y el informe `CorpusCoherence` (R11).
- `ModerationGoldenNeverCalibratedTest`: la calibración no depende del golden (R1).

## 7. Persistencia y API (H12-T03, H12-T05, H12-T07)

### 7.1 Tablas (migración `V86`, append-only con `prevent_mutation`)

| Tabla | Qué guarda |
|---|---|
| `moderation_golden_versions` | una fila por versión: hash de etiquetas, versión padre, motivo, autor, cantidad de casos y diff. La v1 es la semilla (sin padre ni autor) |
| `moderation_golden_version_cases` | la foto completa del golden en cada versión (los textos no cambian entre versiones) |
| `moderation_exam_results` | un examen por proveedor atado a `(policy_hash, golden_version)`; guarda cuántos casos, bloqueos, aciertos y los casos que fallaron, sin texto |

`moderation_corpus_cases` (dataset `GOLDEN`) sigue siendo el estado vigente que usan H09 (solape, exportación);
cada versión del golden es su foto inmutable. Un cambio de golden escribe las dos cosas en una transacción, bajo el
mismo candado y la misma auditoría (`moderation_corpus_audit`) que el corpus.

**Severidad en la base: `BAJA/MEDIA/ALTA`, no `LOW/MEDIUM/HIGH`.** La decisión 4a decía `LOW/MEDIUM/HIGH`, pero
`moderation_corpus_cases` (V84) y `moderation_decisions` ya guardan `BAJA/MEDIA/ALTA` y el cable traduce con
`ModerationSeverity.wire()`. Las tablas nuevas siguen esa convención para no mezclar dos vocabularios en el mismo
esquema; la API sí responde `LOW/MEDIUM/HIGH`. Cambiarlo es una migración chica antes de integrar.

### 7.2 Identidad de la política y del golden

- `CorpusPolicy.hash()`: SHA-256 del mapa categoría → severidad. Cambia solo si cambia el mapa (R4).
- `GoldenLabels.hash`: SHA-256 de `(referencia, categoría, severidad)` de cada caso, sin textos. Una política
  nueva con el mismo mapa no genera golden nuevo; dos políticas pueden compartir golden.

### 7.3 Servicio y API

- `ModerationGoldenService.seedIfEmpty()`: crea la v1 con el golden vigente al arrancar (idempotente, bajo el candado).
- `addCase`: valida como H09, rechaza un mensaje que está (o es casi idéntico) en el calibration set
  (`overlaps_calibration`, 422), guarda el caso, lo audita y crea la versión nueva con su diff (R5, CA11).
- `deriveVersion(policy, change)`: reetiqueta el golden según el mapa; si no cambió nada no crea versión. La invoca
  H10 al activar una política; una política no unánime se rechaza (`policy_not_unanimous`, R2).
- `saveExam` / `exams`: guarda y consulta exámenes por `(policy_hash, golden_version)`. Quien rinde el examen es H10.
- `GET /admin/moderation/golden/versions` y `POST /admin/moderation/golden/cases` (contrato `3.5.0`), con el mismo
  scope que el corpus: `llm.moderation-corpus.manage`.

### 7.4 Pruebas

`ModerationGoldenIT` (base real): semilla, alta con versión y diff, versión anterior intacta, 422 por solape y por reglas,
400 sin motivo, 401/403, inmutabilidad, reetiquetado por cambio de mapa (y que el mismo mapa no hace nada),
política con conflictos y exámenes por pareja. `GoldenLabelsTest` y `CorpusPolicyTest` cubren el dominio.
