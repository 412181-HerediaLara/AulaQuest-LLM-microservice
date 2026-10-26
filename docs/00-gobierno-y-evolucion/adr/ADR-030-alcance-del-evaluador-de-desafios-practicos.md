# ADR-030 — Alcance de `llm-service` en el evaluador de desafíos prácticos

- **Estado:** Propuesto (2026-10-25). El reparto técnico ya está acordado con Desafíos Prácticos (Tema 05)
  en el contrato de inferencia 0.2.0 del 2026-10-22; falta la conformidad escrita del profesor.
- **Fecha:** 2026-10-25.
- **Origen:** US #12694 de la épica «#345 · G03 Evaluador». Responsable: Lucas Quevedo Jaime.
- **Relación con otros registros:** formaliza lo implementado en
  [2026-10-22 inferencia para Desafíos Prácticos](../../registro/2026-10-22-g03-inferencia-practical-grader.md) y
  [2026-10-23 breaker propio](../../registro/2026-10-23-g03-evaluador-practicos-breaker-propio.md).
- **Migraciones:** ninguna (V176 y V177 ya existen). Sin dependencias nuevas.
- **Contrato:** sin cambios; describe el estado de los contratos vigentes.
- **Numeración:** ID local de la carpeta `adr/`; se toma 030 por continuidad con ADR-029.

## Contexto

El PRD calibra al evaluador del **uso de IA** en el tutor y deja afuera un corrector académico basado en LLM
(P-01, 2026-09-06). Desafíos Prácticos (Tema 05) necesita un modelo para corregir entregas de código y pidió
usar la infraestructura de `llm-service` en lugar de integrar un proveedor por su cuenta.

Había dos lecturas del reparto:

- la nota de la US #12694, que hacía a `llm-service` dueño del perfil de rúbrica y de su calibración;
- el contrato de inferencia 0.2.0 acordado con Practical, que deja a Practical como dueño del evaluador.

El código en `develop` implementa el segundo. Este ADR cierra la tensión a favor del contrato.

## Decisión

1. **`llm-service` presta inferencia, no un evaluador remoto.** La línea del práctico usa
   `POST /api/llm/v1/courses/{course_cohort_id}/inferences` (más `GET .../{inference_id}` y
   `POST .../{inference_id}/cancellation`). Solo la llama `practical-challenge-service`, con el scope
   `llm.inference.invoke` y `purpose: PRACTICAL_GRADER`, a través del API Gateway.
2. **Reparto de responsabilidades.**

   | Desafíos Prácticos (Tema 05) | `llm-service` (Tema 07, G03) |
   |---|---|
   | Implementa el evaluador del práctico | Ejecuta la inferencia por el AI Gateway (M1) |
   | Rúbrica, criterios, pesos y plantillas de instrucciones | Resuelve el modelo asignado a `PRACTICAL_GRADER` (global o por curso) |
   | Versiona la configuración de corrección por intento | Gestiona las credenciales del proveedor |
   | Arma los mensajes con el código y la evidencia del sandbox | Aplica el modo IA del curso, la bolsa propia y los límites de ejecución |
   | Define el esquema de salida esperado | Valida la salida contra el subconjunto de JSON Schema soportado |
   | Interpreta la salida y calcula la nota ponderada | Devuelve la salida exacta con modelo, uso y `finish_reason` |
   | Publica la nota, la XP y respeta la corrección del docente | Registra el consumo en el dominio `practical_grader` de `ai_call_log` |
   | Reintentos de negocio y notificación | Guarda el estado de la operación y la respuesta para reenvío idempotente |

3. **`llm-service` no hace, en esta línea:**
   - **No publica la nota práctica** ni emite eventos de nota: el resultado académico es de Practical.
   - **No guarda rúbricas prácticas** ni perfiles de corrección: llegan dentro de los mensajes de cada pedido.
   - **No ejecuta el repositorio del alumno** ni corre tests: la evidencia del sandbox la produce Practical.
   - **No guarda código de alumnos más allá de la operación:** el pedido (que puede traer código) vive en
     `inference_operations` solo hasta que la operación termina y ahí se borra. Se conserva la salida del
     modelo durante la retención acordada, para el reenvío idempotente.
   - **No interpreta ni repara la salida:** devuelve `output.raw_text` tal cual, aun con `schema_valid: false`
     u `OUTPUT_TRUNCATED`.
   - **No calibra `PRACTICAL_GRADER`:** la función rige apenas se asigna. La calibración PAR-14 sigue siendo
     solo del evaluador del tutor (`EVALUATOR`).
4. **El prompt detallado y el golden set asistido son del evaluador del tutor.** El doble prompt
   (prompt del docente y prompt aprobado por versión de rúbrica) aplica a `EVALUATOR`. No se extiende a la
   línea del práctico salvo un acuerdo nuevo con Practical.
5. **Datos sensibles.** La solución de referencia del práctico, el código del alumno y los mensajes no se
   loguean ni se devuelven a un alumno. El servicio solo registra identificadores, estado y consumo.
6. **Apagado por defecto.** Todo depende de `llm.inference.practical.enabled` (apagado responde 404 y no hay
   beans). Encenderlo en un servidor es una decisión operativa, no de este ADR.

## Contratos afectados y responsables

| Contrato | Qué cubre | Responsable | Estado |
|---|---|---|---|
| `docs/contracts/llm-service.openapi.yaml` (rutas `inferences`, desde 4.7.0) | Las tres operaciones y los esquemas `Inference*` | `llm-service` (G03) | Publicado, aditivo |
| Borrador `llm-service-v1-inferencias.openapi.yaml` 0.2.0 | Contrato detallado de la inferencia | `llm-service` y Desafíos Prácticos | Acordado con Practical el 2026-10-22 |
| Documento de Practical «Practical Evaluator Model Inference Contract» v0.2 | Reparto de responsabilidades y flujo | Desafíos Prácticos | Figura como propuesta en su versión; el reparto coincide con este ADR |
| Ruta y scope `llm.inference.invoke` en el API Gateway | Exposición de las rutas al servicio llamador | Equipo del API Gateway | A confirmar por escrito |
| `llm-service.asyncapi.yaml` y `ATTEMPT_CLOSED` | Eventos de nota y de intento | `llm-service` y Tema 05 | Sin cambios por esta línea |

## Fuera de alcance

- La evaluación del uso de IA en el tutor, que sigue igual (`EVALUATOR`, PAR-14, `SCORE_*`).
- El aviso de costo antes de encender el evaluador (US #12701).
- La retención exacta de la salida, que hoy es `P0D` más 30 días hasta que Practical informe su plazo de
  corrección.

## Consecuencias

- El principio «`llm-service` no corrige exámenes ni aprueba desafíos» sigue valiendo: el servicio ejecuta un
  modelo por pedido de Practical, pero no decide ni publica una nota práctica.
- Un cambio en criterios, pesos o en cómo se calcula la nota no toca `llm-service`.
- Si Practical quisiera que `llm-service` guarde o calibre su rúbrica, hace falta un ADR nuevo, con migración
  y contrato propios.
- **Qué tendría que pasar para revisarla:** que el profesor rechace el reparto, que Practical pida que el
  servicio guarde o calibre su perfil de corrección, o que la cátedra decida que la nota práctica la publique
  `llm-service`.
