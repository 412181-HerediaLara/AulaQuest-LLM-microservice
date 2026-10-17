# Sprint 3 — Regresión, cobertura y hardening

> **Estado:** Por planificar — el registro se crea en la Planning de S3.
> **Referencia:** [`38`](../../../05-plan-de-cinco-sprints.md) · Parte 3 · Sprint 3
> **Recalibrado el 2026-09-13 (noche, 2ª vuelta):** EP-07 completa y la extensión de EP-09
> (S15/S16) **se adelantaron a S1+S2** — repartidas en las mitades que ese hueco ya tenía
> disponible ([`sprint-1/README.md`](../sprint-1/README.md) · Hilos F/G, [`sprint-2/README.md`](../sprint-2/README.md))
> en vez de esperar a este sprint. S3 vuelve a ser lo que era antes de la primera recalibración:
> regresión y cobertura de lo ya construido, sin funcionalidad nueva.

## Objetivo

Regresión completa de todo lo construido en S1 y S2, cobertura de integración al 95% que exige `AGENTS.md` en cada pieza nueva, y colchón real para lo que `courses-service` haya tardado en responder.

## HU / Tareas comprometidas

> Sprint 3 no agrega funcionalidad nueva — consolida y verifica lo ya construido, incluyendo EP-07 y la extensión de EP-09 que ahora cierran en S1/S2. El contenido exacto se define en la Planning de S3 según qué quedó pendiente de S2.

### Regresión y cobertura (todas las parejas)

| Tarea | Descripción |
|---|---|
| Regresión EP-01 a EP-06 | Correr todas las suites contra el proveedor real, no solo el fake |
| Regresión EP-07 y extensión de EP-09 | Verificar lo que S1/S2 cerraron de operación/cuotas e ingesta visual/versionado documental |
| Cobertura EP-05 | `ConversationRepository` y `MessageRepository` — integración con Testcontainers/Postgres real (bloqueada por Docker en sesiones anteriores) |
| Cobertura EP-09 | 4 clases con 0% de cobertura de integración real (RAG) |
| Cobertura EP-06 | Tests de integración de evaluación, apelación y override |
| Bloqueo `courses-service` | Si no cerró en S2, es la última oportunidad antes del ensamble |

### Deuda técnica identificada

| Área | Qué falta |
|---|---|
| EP-02 | Probar `LLM-S03-H11` contra Groq real en CI (no solo WireMock) |
| EP-04 | UI docente/admin de calibración si no entró en S1 |
| EP-07 | Si `LLM-S10-H03` (prueba de carga) se recortó en S1/S2 por falta de ventana/presupuesto, es la última oportunidad antes de S4 |
| EP-09 | pgvector + ONNX local si la extensión no terminó de reemplazar el fake en S1/S2 |

## Resumen

| Bloque | h estimadas |
|---|---|
| Regresión + cobertura | ~30–45 |
| Deuda técnica pendiente | ~10–20 |
| Colchón `courses-service` | variable |
| **Total** | **~40–65 h** |

> **Techo de referencia del sprint: 581,6 h.** Este total queda muy por debajo — a diferencia de S1 y S2 (recalibrados para absorber EP-07 y la extensión de EP-09), S3 no tiene backlog nuevo con ficha vigente pendiente de asignar. Si aparece algo que no cerró en S1/S2, se recorta hacia acá antes que inventar trabajo nuevo.

## Demo de S3

Todas las suites de todas las épicas (EP-01 a EP-07 + EP-09 completa) en verde contra el proveedor real. Cobertura ≥ 95% en todos los módulos nuevos.


## Bloque AI Gateway autorizado el 15/10/2026

El responsable del Gateway autorizó un incremento técnico aislado de economía durable sobre
develop, con cobros apagados y sin modificar módulos de otros equipos. Esta incorporación no
replanifica sus tareas ni convierte los hallazgos de una auditoría en compromisos del equipo.

La [guía de ejecución e invariantes](../../../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/economia-durable.md)
y la [matriz de pruebas](../../../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/economia-durable-pruebas.md)
registran las fases F0–F4 del núcleo y sus límites. Se recuperan selectivamente conceptos de
#7903, sin tocar el worktree original ni importar su contrato HTTP o migración V97.

Pendientes de coordinación: G177/F5 (una sola autoridad presupuestaria por función/día),
F7 con Picco, pagadores/tarifas/corte histórico y alcance de conexión funcional.
No se modifica Taiga desde este incremento ni se presume que una historia esté cerrada.
La trazabilidad de gestión se completará con las tareas existentes después de la aprobación
correspondiente; no se crean identificadores de historias o ADRs ficticios.

El gate aplicable es el vigente en AGENTS.md: Checkstyle, PMD y cobertura mínima de 90%, junto
con pruebas económicas específicas. El porcentaje no sustituye la evidencia PostgreSQL de
concurrencia, fencing, recuperación y migraciones.

Baseline de este bloque: develop 84fc83682, integrado mediante el
workflow vigente, preservando los commits propios y worktrees ajenos. V138/V139 pertenecen a
Picco y V140 a Moderación; V141/V142/V145 ya están integradas. Las migraciones económicas propias
son V146–V148. Se conecta la observación física al Gateway con identidad por intento, sin
duplicar ai_call_log ni decidir pagadores o débitos F7. La matriz separa la evidencia de cada
baseline y registra los gates pendientes; no se presume una activación económica.
La integración de Calibración y del streaming administrativo requiere coordinación expresa.


### Cierre del incremento para revisión Draft

Se cierra el alcance técnico ya construido: no se agregan F5/G177, políticas monetarias,
débitos reales, F7 completo ni integraciones funcionales ajenas. Ambos flags económicos
permanecen apagados. La [entrada arquitectónica](../../../../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md)
aporta once diagramas, mapa de clases y ownership para la revisión del equipo.

La repetición final del 16/10 terminó **BUILD SUCCESS** con clean verify e integration=true:
1.062 IT de app (dos omitidos ONNX), 50 económicos y 16 de compatibilidad incluidos.
Cinco pruebas de esquema aprobaron. Checkstyle, PMD y cobertura de instrucciones
93,6231 % pasaron. RagAlertsPromtoolTest quedó omitido por herramientas del Bash hijo;
la ejecución directa del script con Git Bash aprobó, sin modificar ni excluir pruebas.
La matriz enlazada arriba conserva comandos y evidencia. Se prepara la salida de Draft
tras publicar manualmente y solicitar review; no se autoriza despliegue ni se modifica Taiga.

V141/V142/V145 ya están integradas en develop. Las propias son V146–V148 por prioridad
de coordinación sobre #205. El estado de bases persistentes con migraciones económicas
anteriores sigue pendiente de verificar antes de desplegar; no se usa repair/out-of-order.
La base persistente de Picco con sus V146–V149 no es compatible para desplegar este incremento.
