# Moderación: golden set coherente con el corpus (diseño de MOD-H12 · H12-T01)

> **Estado: reglas aprobadas por Juli el 2026-10-11.** Este documento fija las reglas; la persistencia del
> golden versionado (H12-T03, H12-T05) y el alta de casos al golden (H12-T07) esperan su OK a la migración
> Flyway y al contrato OpenAPI. No hay SQL ni endpoint nuevo en este documento.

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
