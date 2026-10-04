# EP-10 · Personalización y agente (F3) — estado

> **2026-10-04 — HU #4053 (LLM-S18-H02, "El agente no responde a bots").** Este archivo arranca con
> la protección anti-bucle del @agente. La mención con citas (LLM-S18-H01) y la generación de
> desafíos (LLM-S17-H01/H02) se suman cuando se audite cada una.

## Protección anti-bucle (LLM-S18-H02)

| Tarea | Código | Estado | Nota |
|---|---|---|---|
| #4054 Solo personas | `MentionSenderValidator`, `AgentMentionRequest` | 🟢 | Bot, system, rol desconocido **o ausente** → 204 sin llamar al modelo (el rol ausente daba 400 por `@NotBlank`). |
| #4055 Sin automenciones | `AgentSelfMentionSanitizer` | 🟢 | También neutraliza arroba Unicode (U+FF20, U+FE6B) y caracteres invisibles; falta confirmar con chat-service qué parsea como mención (adenda, M-1). |
| #4056 Disyuntor por hilo | `MentionLoopCircuitBreaker` | 🟡 | Más de 3 menciones en 10 s → 429 `LOOP_SUSPECTED`. Se cierra solo tras 10 min sin menciones y libera hilos inactivos. **En memoria por instancia** (ver riesgo abajo). |
| #4057 Suite | `MentionLoopProtectionTest` | 🟢 | Incluye casos por HTTP real: roles disfrazados, atributos faltantes, JSON malformado, ráfagas. |
| #4058 Métrica y alerta | `AgentMentionMetrics` | 🟡 | Métricas construidas; la alerta es una propuesta (abajo), sin regla desplegada. |
| #4059 Multi-instancia | — | ⚪ | **No construido, a propósito**: hoy hay una sola réplica (ver riesgo). |
| #4060 Identidad del Gateway | `AgentGatewayAuthorization` | 🟡 | Construido en **modo observación** (`LLM_AGENT_ENFORCE_GATEWAY_IDENTITY=false`): solo loguea. Encenderlo requiere la [adenda con chat-service](../../../contracts/equipos/tema-11-adenda-agente-borrador.md) (#4048). |

## Métricas y alerta propuesta (#4058)

En `/actuator/prometheus`, etiquetadas por curso (`course_cohort_id`), nunca por hilo, alumno ni texto:

| Métrica | Qué cuenta |
|---|---|
| `llm_agent_mentions_received_total` | Menciones con cuerpo válido (#4051). |
| `llm_agent_mentions_total{outcome}` | Resultado de cada mención: `answered`, `abstained`, `moderation_blocked`, `moderation_held`, `quota_exceeded`, `guardrail_blocked`, `dropped_role` (#4051). |
| `llm_agent_loop_suspected_total` | Hilos que abrieron el circuito por posible bucle. |
| `llm_agent_loop_rejected_total` | Menciones rechazadas porque el hilo ya estaba pausado. |

**Alerta propuesta (sin desplegar; no hay reglas de Prometheus en el repo):**

```yaml
- alert: AgenteEnBucle
  expr: sum by (course_cohort_id) (increase(llm_agent_loop_suspected_total[15m])) >= 3
  labels: { severity: warning }
  annotations:
    summary: "Varios hilos del curso {{ $labels.course_cohort_id }} entraron en bucle con el @agente"
- alert: AgenteBucleInsistente
  expr: sum by (course_cohort_id) (increase(llm_agent_loop_rejected_total[30m])) >= 50
  labels: { severity: warning }
  annotations:
    summary: "Un bot sigue mencionando al @agente con el hilo pausado en {{ $labels.course_cohort_id }}"
```

Un `LOOP_SUSPECTED` aislado es esperable (un alumno impaciente). Lo que vale la pena mirar es que
varios hilos del mismo curso entren en bucle, o que un hilo pausado siga recibiendo menciones.
Umbrales **(a calibrar con tráfico real)**.

**Riesgo de cardinalidad:** `course_cohort_id` viene en el cuerpo de la mención. Solo se cuenta
después de validar el rol, pero mientras #4060 esté en modo observación un llamador podría inflar
la etiqueta con cursos inventados. Se resuelve al encender #4060.

## Riesgo: el disyuntor no funciona con más de una réplica (#4059)

El estado del disyuntor vive en la memoria de cada instancia. Con dos réplicas detrás del
balanceador, un bucle podría repartir sus menciones y tardar el doble en cortar, y un hilo
pausado en una réplica seguiría activo en la otra.

**Hoy no aplica:** se despliega **una sola réplica**, y `compose.server.yaml` / `compose.mesh.yaml`
fijan `container_name: llm-service`, así que no se puede escalar sin tocar el despliegue (y avisan
que dos instancias chocan en Eureka). La arquitectura planea 1–2 réplicas "por disponibilidad, no
por carga" ([01 — Arquitectura y stack §10](../../../02-arquitectura-y-plataforma/01-arquitectura-y-stack.md)).

**Cuándo hacerlo:** en el mismo cambio que habilite la segunda réplica. La propuesta es mover la
ventana y el estado del circuito a una tabla en Postgres (base propia; necesita migración
aprobada) con bloqueo por fila del hilo, y probarlo con dos instancias simuladas sobre la misma base.
