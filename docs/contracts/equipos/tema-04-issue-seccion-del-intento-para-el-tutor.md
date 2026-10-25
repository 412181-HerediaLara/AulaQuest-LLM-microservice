# Borrador de issue para Tema 04 — sección del intento en las preguntas al tutor

> **Estado: BORRADOR, NO ABIERTA (2026-10-25).** Se revisa de nuevo cuando `feature/tutor-rag-unit-scope`
> esté mergeada en `develop` y se decida de dónde sale la unidad (ver
> [nota de capacidad](../../03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md) §8).
> Este pedido hace falta con cualquiera de las dos opciones.

---

## Contexto

`llm-service` puede acotar el material que usa el tutor a la unidad del desafío y a las anteriores
(HU 11990), para no adelantar contenidos de unidades posteriores. Para eso necesita saber **en qué
sección del curso se está resolviendo el intento**. Hoy no llega: el pedido al tutor trae
`attempt_id`, `challenge_id`, `course_cohort_id`, `learner_id`, `message`, `risk_level` y
`expected_solution`, y `practical-challenge-service` no guarda la sección en ningún lado.

La funcionalidad está **apagada** (`llm.rag.unit-scope.enabled=false`). Sin el campo, el tutor sigue
buscando en todo el curso como hoy: nada se rompe si no se implementa.

## Qué se pide

1. **Guardar la sección por intento, no por desafío.** El mismo desafío puede estar en varias
   secciones o cursos (challenge pool), así que la sección es la del nodo del roadmap desde el que se
   lanzó el intento.
   - El front ya la tiene: `attempt-launch-page` recibe `sectionId` (y `courseId`) por query param al
     venir de `/roadmap/play/{courseId}/{sectionId}`. Hay que enviarla al crear el intento.
2. **Enviarla al tutor** en `POST /api/llm/v1/tutor/interactions` como campo opcional:

```json
{
  "attempt_id": "…",
  "challenge_id": "…",
  "course_cohort_id": "…",
  "learner_id": "…",
  "course_section_id": "6ba7b810-9dad-41d1-80b4-00c04fd430c8",
  "message": "…",
  "risk_level": "medium",
  "expected_solution": "…"
}
```

- Contrato: OpenAPI de `llm-service` **4.27.0**, esquema `TutorInteractionInput`.
- `course_section_id` es el **UUID de la sección de Cursos** (Tema 02) donde está el nodo del
  desafío. Puede ser una unidad o una sub-unidad.
- Opcional: si no hay sección (intento lanzado fuera del roadmap), se omite.
- Un valor que no es UUID responde **400** `ProblemDetail`.
- Entra en la huella de idempotencia solo cuando está presente: los reintentos con el mismo
  `Idempotency-Key` deben mandar el mismo valor.

## Preguntas para Tema 04

- **P1.** ¿El intento puede lanzarse desde más de una sección (por ejemplo, el mismo nodo enlazado en
  dos lugares)? Si es así, ¿cuál queda fijada?
- **P2.** ¿Hay intentos que se crean sin pasar por `attempt-launch-page` (escritorio, reintentos)? ¿De
  dónde sacarían la sección?
- **P3.** ¿La sección puede cambiar durante el intento (el docente mueve el nodo)? Proponemos fijar la
  del momento del lanzamiento.

## Verificación sugerida

- Pregunta al tutor con `course_section_id` válido → 2xx.
- Con un valor no UUID → 400.
- Sin el campo → 2xx, comportamiento actual.
