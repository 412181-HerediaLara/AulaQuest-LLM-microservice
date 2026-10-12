# Generador — productor `demo` para que Tema 04 pruebe la conexión

Fecha: 2026-10-12. Estado: implementado en `feature/generador-productor-demo`; evidencia al final.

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

## Montaje del material en el server

El compose del server está editado a mano y monta `./generator-material.json` directamente en
`/etc/llm/generator-material.json`. El `compose.server.yaml` del repo usa `${LLM_GENERATOR_DEMO_MATERIAL_FILE:-/dev/null}`
en la misma ruta: si algún día se reemplaza el compose del server por el del repo, hay que sumar
`LLM_GENERATOR_DEMO_MATERIAL_FILE=./generator-material.json` al `.env`; sin eso `demo` arranca con `/dev/null` y
falla con «el material de la demo no existe».

## Riesgo de despliegue (revisado contra el server)

El proveedor fake solo existe con el perfil `dev`/`test`, y ese perfil también habilita `FakeEmbeddingAdapter`,
apaga `EmbeddingPortProductionGuard` y activa `RagSupportLabDefaultsSeed`. El server de integración ya corre con
`dev` y fake (lectura del 2026-10-12), así que `demo` no agrega ese riesgo: solo asigna `fake-generator` a la
función `generator`, que hoy no tiene fila, y no toca las filas de `tutor` ni `evaluator`. El umbral del RAG ya
estaba en -1. Aparte de este cambio, `embedding` no tiene asignación en el server: conviene vigilarlo.

## Evidencia

Sobre `develop` al 2026-10-12 (merge incluido), desde la raíz:

| Comando | Resultado |
|---|---|
| `git diff --check origin/develop...HEAD` | sin hallazgos |
| `./mvnw clean compile` | OK |
| `./mvnw verify` | OK: 4177 tests y 783 ITs sin fallos; Checkstyle 0; PMD limpio; cobertura cumplida |
| `./mvnw jacoco:report` | OK |
| `GenerationDemoProducerIT` | 5 tests: cableado solo-fake, recorrido completo, 400, 401 y 403 |

Recorrido local con `docker compose` y `producer=demo`: documentos 200 (3), pedido 202, `READY`, borrador de
10 preguntas sin fallidas, edición 200, regeneración 200, aprobación 200, sin documentos 400, sin
`Idempotency-Key` 400, sin identidad 401, STUDENT 403.
