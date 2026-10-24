# Aislamiento de la suite E2E respecto del entorno compartido

Fecha: 2026-10-24. Rama: `fix/entorno-polling-calibracion-e2e`.
Origen: hallazgo T23 de `informes/extraccion-tareas-15-22-23.md`.

## Estado

**Requiere coordinación con otro equipo.** El arnés que genera el tráfico no vive en `tpi-llm` ni
en `2026-PIV-TPI-FE`: la cadena `e2e-agente` no aparece en ninguno de los dos repositorios. Se
origina en el equipo dueño del chat / comunidad, que publica eventos `CHAT_MENTIONED` contra el bus
de la plataforma.

Este documento deja el pedido formal, la evidencia y los criterios con los que se verificará que
quedó resuelto.

## Evidencia (entorno compartido, 2026-10-23)

### `llm.agent_mentions`

| Hora UTC | Curso | `source` | Rol | `request_id` | Texto | Resultado |
|---|---|---|---|---|---|---|
| 19:13:35 | `0776184b-80eb-4727-b626-ad50de2c057b` | `chat_event` | student | `e2e-agente-ef009292-…` | `@agente ¿Qué es una historia de usuario y qué partes tiene?` | `moderation_blocked` |
| 19:14:44 | `0776184b-80eb-4727-b626-ad50de2c057b` | `chat_event` | student | `e2e-agente-b192b288-…` | `@agente ¿Cuál es la capital de Mongolia?` | `abstained` |

### Consumo asociado (`llm.ai_call_log`)

| Hora | Dominio | Modelo | `course_ai_enabled` |
|---|---|---|---|
| 19:13:38 | agent | `openai/gpt-oss-120b` | `f` |
| 19:13:36 | agent | `multilingual-e5-base` | `f` |
| 19:14:44 | agent | `multilingual-e5-base` | `f` |

### Log del servicio

```
19:13:38.575 INFO  CompositeModerationDetector: Mensaje 'agent-ef009292-…' bloqueado por detector 'spam' con reason_code='SPAM' en 4 ms
19:13:38.698 WARN  AgentMentionService: Respuesta generada por el agente BLOQUEADA por moderación
19:13:38.710 INFO  AgentMentionListener: Mención resuelta [status=BLOCKED]
19:13:39.466 INFO  EventOutboxRelay: Evento publicado [topic=llm.events, eventType=AGENT_MENTION_RESOLVED]
```

## Por qué importa

- **Costo real:** el curso tenía `ai_enabled=false`, pero el override de demo
  (`LLM_DEMO_FORCE_AI_COHORTS=*`, ver T01) permitió la llamada al modelo. La suite genera consumo
  de proveedores que nadie presupuestó.
- **Datos contaminados:** `agent_mentions`, `moderation_decisions` y `llm.events` del entorno
  compartido reciben filas sintéticas.
- **QA inválida:** los paneles de consumo mezclan tráfico de prueba con uso real.

## Opciones

| Opción | Descripción | Ventaja | Costo |
|---|---|---|---|
| **A (recomendada)** | Entorno propio para la suite (stack/namespace separado) | Aísla datos y costo por completo | Infra adicional |
| **B** | Cursos de prueba dedicados con `ai_enabled=true` y presupuesto acotado | Bajo costo, reusa el entorno | Requiere disciplina y límites |
| **C** | Cabecera `X-Test-Run: <id>` en el evento y que `llm-service` no publique outbox ni registre costo | Trazabilidad explícita | Cambio de contrato en el bus |
| **D** | Excluir los cursos de prueba de los paneles de consumo | No cambia nada en ejecución | No evita el gasto |

## Pedido al equipo dueño del arnés

1. Identificar los cursos que usa la suite y documentarlos.
2. Optar por A o B (recomendadas).
3. Si eligen C, coordinar el campo `test_run` en el envelope con T07 antes de implementarlo.
4. Confirmar la fecha del cambio para verificar en `llm-service`.

## Criterios de aceptación

- [ ] No aparecen `request_id` con prefijo `e2e-` en `llm.agent_mentions` del entorno compartido.
- [ ] `llm.ai_call_log` no registra consumo de los cursos de prueba.
- [ ] `llm.events` no recibe `AGENT_MENTION_RESOLVED` originados por la suite.
- [ ] La suite sigue pasando en su entorno.

## Verificación (a ejecutar después del cambio)

```sql
-- 1. Sin menciones sintéticas nuevas
select count(*) as menciones_e2e
from llm.agent_mentions
where request_id like 'e2e-%'
  and created_at > now() - interval '1 hour';

-- 2. Sin consumo de modelos en los cursos de prueba
select course_cohort_id, domain, count(*) as llamadas
from llm.ai_call_log
where occurred_at > now() - interval '1 hour'
  and course_cohort_id in (
    '0776184b-80eb-4727-b626-ad50de2c057b'  -- reemplazar por la lista acordada
  )
group by 1, 2;
```

```bash
# 3. En el log del servicio
docker logs --since 1h llm-service 2>&1 | grep -i "e2e-\|ef009292" || echo "sin tráfico E2E"
```

Las tres comprobaciones están automatizadas en `scripts/verificar-aislamiento-e2e.sh`, que puede
correr en cron o CI:

```bash
scripts/verificar-aislamiento-e2e.sh 60 --strict   # sale con 1 si detecta contaminación
```

## Estado al 2026-10-24

La suite **sigue activa** contra el entorno compartido y usa cursos reales. Verificación con
`scripts/verificar-aislamiento-e2e.sh 180`:

| Comprobación | Resultado |
|---|---|
| Menciones e2e en 3 h | 3 (`e2e-men-`, `e2e-modo-`, `e2e-rag-`, `e2e-tutor-`) |
| Llamadas a modelos con `request_id` e2e | **17** |
| Desglose | `rag · multilingual-e5-base · 7` · `generator · gpt-oss-120b · 3` · `tutor · gpt-oss-120b · 2` · `practical_grader · qwen3.8-27b · 1` · `rag · gpt-oss-120b · 1` |
| Cursos usados | `dafa123c`, `4f253c6c`, `0776184b`, `6184b` — **compartidos con alumnos reales** |

El `request_id` se propaga hasta `llm.ai_call_log`, así que el consumo de pruebas se aísla por
prefijo sin ambigüedad. Ese es el criterio que usa el script: no infiere por curso, porque la
suite y los alumnos comparten los mismos cursos.

## Nota sobre T01

Mientras `LLM_DEMO_FORCE_AI_COHORTS=*` siga activo, el aislamiento de la suite **no evita el gasto**
en cursos con `ai_enabled=false`: el override sigue habilitando el modelo. T23 depende de T01.
