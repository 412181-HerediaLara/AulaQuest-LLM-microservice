# 2026-10-15 · Revisión de la integración de moderación con chat/notificaciones

| | |
|---|---|
| **Fecha** | 2026-10-15 (análisis del 2026-10-14 y 2026-10-15) |
| **Responsable** | Julieta Disca (G03) |
| **Alcance** | Integración `llm-service` ↔ chat/notificaciones (EP-08), API Gateway, bus Kafka, frontend y backoffice |
| **Tipo** | Revisión por lectura de código y prueba cruzada del diccionario. **No cambia código de `llm-service`** |

## Decisión anterior

El espejo del Skill Hub (`.skill-hub/chat-service-moderation-contract.md`) seguía en la v2, con el circuito humano
(apelaciones, incidentes, retención) dentro de `llm-service`, un pedido con `message_id`/`text`/`context_flags` y
una respuesta con `reason_code`/`incident_id`. Esa versión ya no describía ni el contrato en español ni el código.

## Qué se hizo y regla vigente

1. **El espejo del Skill Hub pasa a la versión 3**, en inglés, alineado con
   `docs/contracts/CONTRATO-MODERACION-LLM-CHAT.md` (incluye D-8 y D-9, tiempos de §4.2, token con
   `llm.moderation.decide` y retención de 25 h). Si difieren, **manda el contrato en español**. Las secciones
   marcadas *implementation note* (aviso HIGH con `MODERATION_INCIDENT_CREATED`, grupos de consumidores y checklist
   de despliegue) salen de esta revisión y todavía no están en el contrato en español.
2. **Prueba cruzada con el código real de chat**: `scripts/moderacion/prueba-cruzada-java/`. Da el mismo resultado
   que `scripts/moderacion/medir_diccionario.py`, así que confirma que la réplica en Python es fiel.
3. **Huecos pendientes** en `2026-10-15-moderacion-integracion/huecos-pendientes-moderacion.md`.
4. Las **propuestas** que salieron de la revisión van en `docs/02-arquitectura-y-plataforma/`, marcadas como
   propuesta porque tienen decisiones abiertas y el equipo todavía no las revisó:
   [`17`](../02-arquitectura-y-plataforma/17-moderacion-backoffice-configurable.md) moderador configurable en el
   backoffice (con maqueta), [`18`](../02-arquitectura-y-plataforma/18-moderacion-capacidad-y-volumen.md)
   capacidad con mucho volumen y [`19`](../02-arquitectura-y-plataforma/19-moderacion-orden-de-proveedores.md)
   orden de los proveedores.

## Hallazgos principales

- **Diccionario (D-8/D-9):** con el diccionario desplegado, `llm-service` recibe 3 de 160 casos. Con la `V39` de la
  PR [2026-P4-BE/tpi-notifications#176](https://github.com/2026-P4-BE/tpi-notifications/pull/176) recibe 80, pero
  quedan 17 escapes y 11 bloqueos indebidos (`mierda`, `puta`, `concha` siguen `EXPLICIT`).
- **Token:** la PR #176 y `develop` de `llm-service` coinciden (`llm.moderation.decide`, `aud=llm-service`). El
  cliente es `notifications-service`; `llm.moderation.trusted-service` dice `chat-service`, pero el endpoint
  autoriza por scope, así que no rompe.
- **PR #176:** corrige del lado de chat el PENDING real, el aviso HIGH (también desde `RESOLVED`), la retención de
  25 h, el `decision_id` y REVERSED, el grupo por instancia del diccionario y el token. Falta la traza
  (`traceparent`).
- **Pendiente de otros equipos:** `llm-service` en la allowlist del Gateway; cliente de notificaciones con el scope
  en users-service; `LLM_KAFKA_ENABLED=true` en el despliegue.
- **Volumen:** con el diccionario corregido, la IA principal gratuita (~2 consultas por minuto) no alcanza en un
  pico de examen. El limitador `resilience4j.ratelimiter.contextualModeration` está configurado pero no se usa.

## Documentos

| Documento | Para qué |
|---|---|
| [`huecos-pendientes-moderacion.md`](2026-10-15-moderacion-integracion/huecos-pendientes-moderacion.md) | Todos los huecos con dueño y prioridad, y el orden sugerido |
| [`scripts/moderacion/prueba-cruzada-java/`](../../scripts/moderacion/prueba-cruzada-java/README.md) | La prueba cruzada con el código real de chat |
| [`docs/contracts/moderacion-corpus/README.md`](../contracts/moderacion-corpus/README.md) | Cómo mide chat su diccionario (D-9), escrito por el equipo |

El problema del diccionario y su solución ya están en el contrato (§2, reglas 7 y 8; D-8 y D-9) y en
`docs/contracts/moderacion-corpus/README.md`, así que no se duplican acá. Los resultados caso por caso no se
guardan: se regeneran con `correr.sh`.

## Evidencia de prueba

- `scripts/moderacion/prueba-cruzada-java/correr.sh` contra `main` de `tpi-notifications`: 3 llegan, 28 escapes,
  45 bloqueos indebidos, 4 HIGH bloqueados localmente.
- El mismo script contra la PR #176 (`V39`): 80 llegan, 17 escapes, 11 bloqueos indebidos, 4 HIGH bloqueados
  localmente.
- Las dos corridas coinciden con la línea de base de `docs/contracts/moderacion-corpus/README.md`.
- No se corrieron pruebas de `llm-service`: este registro no cambia su código.
