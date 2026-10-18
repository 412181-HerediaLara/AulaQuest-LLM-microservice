# Inventario de contratos y brechas de integración

> Estado relevado contra los schemas canónicos y la implementación actual de
> `llm-service`. Este documento es un inventario de trabajo: no reemplaza a OpenAPI ni AsyncAPI.

## Resumen ejecutivo

La superficie principal ya está definida, pero el conjunto no está cerrado para una integración
productiva. Hay contratos ejecutables, contratos propuestos en la documentación narrativa y
dependencias que todavía no tienen schema.

Los estados significan:

- **Definido:** existe en OpenAPI/AsyncAPI canónico.
- **Parcialmente implementado:** existe el schema, pero el código todavía no cubre todo el flujo.
- **Propuesto:** está documentado, pero requiere aprobación del dueño productor/consumidor.
- **Faltante:** no existe todavía un contrato técnico acordado.

## Contratos definidos

### HTTP — `llm-service.openapi.yaml`

El contrato expone, bajo el server `/api/llm`:

- tutor síncrono para `practice-service`:
  `POST /tutor/interactions`;
- plantillas y versiones de rúbricas institucionales;
- rúbricas por curso, versionado y publicación;
- Golden Sets, casos, importaciones y propuestas de actualización;
- interacciones elegibles, anonimización y casos sintéticos;
- corridas de calibración, grupos de estabilidad, preview y activación;
- calibración activa, asignaciones por desafío y evaluaciones pendientes;
- despliegues de modelos por curso;
- proveedores, credenciales, modelos evaluadores y asignaciones de modelos;
- operaciones de administración consumidas por `admin-service` y el Workbench.

Consumidores principales: `practice-service`, `courses-service` y `admin-service`.

### Eventos Kafka — `llm-service.asyncapi.yaml`

El schema (v5.0.1) usa el envelope de plataforma vigente de `contratos-kafka` (`event_id`, `event_type` en
`MAYÚSCULAS_CON_GUION_BAJO`, `event_version` = 1, `timestamp`, `producer`, `payload`; ver
`KAFKA_EVENT_STANDARD.md`). Un dominio = un tópico: lo del dominio LLM va por `llm.events`.

Publicados por `llm-service`:

- `SCORE_CALCULATED` / `SCORE_DEFERRED` (topic `llm.events`, key `attempt_id`) para `practice-service`;
- `CALIBRATION_APPROVED` / `CALIBRATION_OUT_OF_TOLERANCE` (topic `llm.events`, key `course_id`,
  implementados) para `courses-service` y `admin-service`;
- `MESSAGE_UNBLOCKED` (topic `llm.events`, key `message_id`) para chat, y `JAILBREAK_INCIDENT_DETECTED`
  (propuesto) para `admin-service` y seguridad.

Consumidos por `llm-service`:

- `ATTEMPT_CLOSED` (topic `llm.events`, key `attempt_id`) desde `practice-service`;
- `COURSE_ARCHIVED` (topic `courses.events`, propuesto) desde `courses-service`;
- `MODEL_CHANGED` (topic `administration.events`, propuesto) desde backoffice.

`llm.events` está asignado en `contratos-kafka` pero **todavía no existe en el broker compartido**
(`x-topic-status: assigned`); `courses.events` y `administration.events` ya existen. Todos usan envelope
común, correlación en headers Kafka, entrega al menos una vez, outbox y deduplicación por `event_id`.

## Contratos parciales o pendientes de aprobación

### Entrada desde `practice-service`

`llm-service` necesita recibir:

- `PRACTICE_PUBLISHED` para asignar la calibración vigente;
- `ATTEMPT_STARTED` para inmovilizar esa calibración;
- `ATTEMPT_CLOSED` para encolar la evaluación del tutor.

`ATTEMPT_CLOSED` ya forma parte del AsyncAPI canónico (topic `llm.events`) y el código ya
tiene listener. `PRACTICE_PUBLISHED` y `ATTEMPT_STARTED` están descriptos en
`requisitos-a-otros-micros.md`, pero todavía no forman parte del AsyncAPI canónico ni están
implementados.

### Resultado del evaluador

`SCORE_CALCULATED` y `SCORE_DEFERRED` están definidos en AsyncAPI (topic `llm.events`) e
implementados en `AttemptEvaluationService`. El camino `ATTEMPT_CLOSED` → `SCORE_CALCULATED` está probado
con el bot contra un broker embebido (`EventOutboxKafkaFlowIT`) y contra el compose local
(`scripts/probar-bot-evaluador.sh`, 2026-09-27). `SCORE_DEFERRED` no se prueba de punta a punta: el bot no
falla solo.

### Integración con `courses-service`

Falta formalizar el contrato que `llm-service` consume para validar pertenencia docente:

```http
GET /api/courses/{courseCohortId}/members/{userId}
```

Debe acordarse su scope, respuesta, rol, estado de matrícula y semántica `403`/`404`.

El evento de cierre o archivo de cohorte ya existe como `COURSE_ARCHIVED` en el AsyncAPI (topic
`courses.events`); falta implementar y probar el consumidor.

### Notificaciones

No existe todavía un contrato técnico con `notification-service`. La documentación sólo establece
que ciertos incidentes o resultados deben notificarse.

Hay que definir el canal, evento o endpoint, destinatario, severidad, payload, reintentos y DLQ.
`JAILBREAK_INCIDENT_DETECTED` informa a administración/seguridad, pero no es todavía un contrato de
envío de notificaciones a docentes o alumnos. `notification-service` debería suscribirse
directamente a los eventos de dominio relevantes (no se publica un evento separado "de
notificación" por consumidor para el mismo hecho — `KAFKA_EVENT_STANDARD.md` §7).

## Límites de responsabilidad

- No hay comunicación directa `llm-service` ↔ `challenges-service`.
- `practice-service` recibe el score y lo reenvía al motor de desafíos.
- `llm-service` no otorga XP ni nota académica.
- El antiguo `POST /ai/ingesta` está retirado y no es contrato vigente.
- Las rutas `/ai/**` de documentos históricos no deben publicarse como contratos nuevos.

## Orden recomendado para cerrar las brechas

1. Completar y probar el consumidor de `ATTEMPT_CLOSED`.
2. Formalizar `PRACTICE_PUBLISHED` y `ATTEMPT_STARTED` en AsyncAPI.
3. Completar y probar `SCORE_CALCULATED`.
4. Acordar con `courses-service` la consulta de membresía docente.
5. Implementar el consumidor de `COURSE_ARCHIVED` y su tratamiento de pendientes.
6. Relevar con `notification-service` el contrato de avisos e incidentes.
7. Revalidar OpenAPI/AsyncAPI y recién entonces publicarlos en SkillHub.
