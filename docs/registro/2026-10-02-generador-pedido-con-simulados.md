# Pedido de generación (EP-11 · H01): se prueba con piezas simuladas — 2026-10-02

## Decisión

Para probar la funcionalidad del pedido, el estado y el trabajo sin esperar a otros equipos ni a otras
historias, la primera entrega usa **simulados** en lugar de lo real. Queda escrito para que nadie los tome
por la implementación definitiva.

## Qué es simulado

- **Generador del contenido:** `SimulatedDraftProducer`. No llama a ningún modelo ni guarda preguntas.
  Un pedido en `READY` no tiene preguntas todavía.
- **Material del curso:** `InMemoryGeneratorMaterialAdapter`, cargado a mano con documentos de ejemplo.
  No lee `rag_documents` ni `rag_chunks`.
- **Servicio de cursos:** stub HTTP en las pruebas y `courses-mock` en el laboratorio.
- **Identidad:** headers inyectados por nginx en el laboratorio; el Gateway real tiene que enviar el scope
  `llm.generator.manage`.
- **Cupo diario:** 3 pedidos por docente y curso-cohorte por día UTC, valor estándar de prueba (se sube
  con `LLM_GENERATOR_JOBS_DAILY_QUOTA`); luego dependerá del plan del docente.

## Qué es real

La validación del pedido, la idempotencia, la tabla `generation_requests` (migración V50), la cola con
`FOR UPDATE SKIP LOCKED`, los reintentos, el reclamo de un intento vencido, el cupo y la autorización
sobre el curso-cohorte. Todo probado contra PostgreSQL real.

## Cómo se evita la confusión

- Todo el pedido y el trabajo están apagados por defecto (`llm.generator.jobs.enabled=false`): en
  producción no hay endpoint ni worker hasta que lo real esté cableado.
- Encendido exige un bean `GeneratorMaterialPort`: sin él la aplicación no arranca.
- El detalle y la tabla de "cuándo pasa a lo real" están en
  [`05-pedido-de-generacion.md`](../03-capacidades-de-ia/05-pedido-de-generacion.md).

## Pendiente para pasar a lo real

1. Adaptador del RAG real (historia ref 5362).
2. Productor real y migración de borradores (H03, tarea ref 4631, con aprobación).
3. Scope `llm.generator.manage` en el Gateway.
4. Cupo según el plan del docente.
5. Actualizar la entrada `llm-service-http-contract` de skillhub con `propose_revision`, después del merge.
