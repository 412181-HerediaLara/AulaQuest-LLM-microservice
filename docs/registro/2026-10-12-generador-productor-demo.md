# Generador — productor `demo` para que Tema 04 pruebe la conexión

Fecha: 2026-10-12. Estado: implementado en `feature/generador-productor-demo`, gate local en la sección
«Evidencia»; sin desplegar.

## Decisión y motivo

Tema 04 avisó que contra el server no ve preguntas: el RAG está vacío (el pedido da 400) y el productor es el
simulado (`READY` sin preguntas). Un mock en su propio nginx no prueba la conexión con nosotros. Se decide que
el modo prueba viva en nuestro `llm-service`: Tema 04 entra por el Gateway real y recibe material de ejemplo y
preguntas de un modelo falso.

## Qué cambia

- Tercer productor `llm.generator.jobs.producer=demo`: mismo flujo que `real` (`QuestionDraftProducer`,
  `QuestionGenerationService`, AI Gateway), con la condición compartida `@ModelBackedProducer`.
- `FakeOnlyQuestionModel` rechaza cualquier proveedor que no sea `fake` en la función `generator`, antes de
  llamar al Gateway: por diseño `demo` no gasta tokens.
- `FakeGeneratorDemoSeed` siembra `fake-generator` en `generator` si no hay asignación; nunca pisa.
- Arranque defensivo de `demo`: exige un único material en memoria, perfil `dev`/`test` y fake habilitado.
- `RealProducerMembershipGuardConfiguration` y el comportamiento de `real` y `simulated` no cambian: `real`
  con `require-membership=false` sigue sin arrancar.
- `compose.server.yaml`, `.env.example` y `application.yml`: variables y comentarios del modo prueba.
- Sin migraciones, sin cambios de OpenAPI/AsyncAPI, sin dependencias nuevas.

## Riesgo de despliegue (pendiente de decisión)

El proveedor fake solo existe con el perfil `dev`/`test`. Ese perfil también habilita `FakeEmbeddingAdapter`,
apaga `EmbeddingPortProductionGuard` (que impide arrancar con embeddings falsos) y activa
`RagSupportLabDefaultsSeed` (baja el umbral del RAG a -1 si nadie lo editó). Antes de desplegar `demo` hay que
confirmar que el server ya corre con `dev` y que la función `embedding` tiene un proveedor real asignado, o
decidir habilitar el proveedor fake sin exigir `dev`. No se desplegó nada.
