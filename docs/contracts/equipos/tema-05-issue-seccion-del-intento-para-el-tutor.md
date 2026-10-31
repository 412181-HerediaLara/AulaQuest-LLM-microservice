# Borrador de issue para Tema 05 — sección de Cursos del intento en las preguntas al tutor

> **Estado: BORRADOR, NO ABIERTA (2026-10-31).** Revisado contra `develop` de Desafíos Prácticos (`tpi-practical-challenge`).
> Hace falta junto con los pedidos a Tema 03 y a Roadmap. Ver la
> [nota de capacidad](../../03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md) §8.

---

## Contexto

`llm-service` puede acotar el material que usa el tutor a la unidad del desafío y a las anteriores,
para no adelantar contenidos de unidades posteriores. Para eso necesita saber **en qué sección de
Cursos se está resolviendo el intento**, y hoy ese dato no llega:

- En `HttpTutorMessageClient` de `tpi-practical-challenge`, la URL se resuelve mediante
  `CohortOrganizationResolver.withOrganization`, y ni `InteractionRequest` (`attempt_id`,
  `challenge_id`, `course_cohort_id`, `learner_id`, `message`, `risk_level`, `conversacion_id`,
  `expected_solution`) ni `ConversationRequest` (`course_cohort_id`, `learner_id`, `challenge_id`,
  `titulo`) reciben ni envían sección.
- En `AttemptCreateRequest` (lo que envía el Motor al crear el intento), `course_cohort_id` es ahora
  opcional si `course_id` es un UUID válido, pero no se recibe ninguna sección ni se persiste en el
  intento.

La funcionalidad está **apagada** en `llm-service` (`llm.rag.unit-scope.enabled=false`). Sin el
campo, el tutor sigue buscando en todo el curso como hoy, así que no se rompe nada si no se implementa.

## De dónde sale la sección

El intento no lo crea el front contra este servicio. El roadmap llama al Motor
(`POST /engine-challenge/challenges/{id}/intentos` con `courseId`, `nodeId` y `attemptType`), y el
Motor crea el intento acá. El `sectionId` que usa el front es **el id de la sección del Roadmap**, no
el de Cursos. La sección de Roadmap tiene `courseSectionId` solo cuando refleja una sección de Cursos
(sincronizada desde General). Las secciones propias del roadmap no lo tienen.

Por eso el dato tiene que bajar por el Motor, que recibe el `nodeId` (pedido aparte al Motor). Lo que
se pide acá es recibirlo, guardarlo y reenviarlo.

## Qué se pide

1. **Aceptar `course_section_id` (uuid, opcional) en `AttemptCreateRequest`** y guardarlo **por
   intento, no por desafío**: el mismo desafío puede estar en varias secciones o cursos (challenge
   pool). Se fija en el momento de crear el intento.
2. **Reenviarlo al tutor** en `POST /api/llm/v1/tutor/interactions`:

```json
{
  "attempt_id": "…",
  "challenge_id": "…",
  "course_cohort_id": "…",
  "learner_id": "…",
  "course_section_id": "6ba7b810-9dad-41d1-80b4-00c04fd430c8",
  "message": "…",
  "risk_level": "medium",
  "conversacion_id": "…",
  "expected_solution": "…"
}
```

- Contrato: OpenAPI de `llm-service` **4.37.0** (el campo existe desde la 4.27.0), esquema
  `TutorInteractionInput`.
- `course_section_id` es el **UUID de la sección de Cursos** (Tema 02). Puede ser una unidad o una
  sub-unidad: se manda tal cual, sin buscar su unidad.
- Opcional: si el intento no tiene sección (sección propia del roadmap, intento fuera del roadmap,
  intentos viejos), se omite.
- Un valor que no es UUID responde **400** `ProblemDetail`.
- Entra en la huella de idempotencia solo cuando está presente: los reintentos con el mismo
  `Idempotency-Key` tienen que mandar el mismo valor.
3. **Reenviarlo también en `ConversationRequest`** al abrir la conversación en `POST /api/llm/v1/tutor/conversations`:
   desde la versión **4.37.0** de OpenAPI, el esquema `CreateConversationRequest` acepta opcionalmente `course_section_id` (uuid) para que el mensaje de bienvenida (`welcome_message`) acote el material a esa unidad y anteriores. Enviar también `course_section_id` en cada `POST /tutor/interactions`: la sección de creación no se conserva para las interacciones, y sin ella cada interacción usa todo el curso.

> **Bienvenida (disponible desde OpenAPI 4.37.0).** El mensaje de bienvenida se genera al crear la conversación y ahora respeta la unidad: se manda también en `POST /api/llm/v1/tutor/conversations` desde la 4.37.0. Si el intento tiene sección de Cursos, enviarlo allí para que la lista de material de referencia no incluya unidades posteriores.

## Preguntas para Tema 05

- **P1.** ¿Hay intentos que se crean sin pasar por el Motor (escritorio, reintentos, demo)? Esos
  quedarían sin sección.
- **P2.** ¿Prefieren recibir la sección del Motor al crear el intento, o resolverla ustedes desde el
  nodo? Nosotros proponemos la primera opción, porque así no suman una dependencia con Roadmap.

## Verificación sugerida

- Intento creado con `course_section_id` → la pregunta al tutor lo lleva → 2xx.
- Con un valor que no es UUID → 400.
- Intento sin sección → la pregunta va sin el campo → 2xx, con el comportamiento actual.
