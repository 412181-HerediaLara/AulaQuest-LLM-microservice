# Contrato de integración — `llm-service` (Tema 07) ↔ Backoffice / ADMIN (Tema 12)

> Contrato consolidado con Tema 12. Los schemas ejecutables del repositorio —
> [OpenAPI](../llm-service.openapi.yaml) y [AsyncAPI](../llm-service.asyncapi.yaml) — prevalecen
> ante cualquier diferencia de detalle. Tema 12 confirma los puntos marcados 🔴.

## 0. Quién es dueño de qué

- **Tema 12** opera la pantalla de configuración del proveedor LLM y, propuesto, la de límites de
  uso de IA por alumno.
- **Tema 07** es dueño de rúbricas, Golden Sets, corridas de calibración, activaciones,
  evaluaciones diferidas, credenciales de proveedores y moderación.
- A diferencia de Tema 02 (que solo **consulta** el estado de calibración), **Tema 12 es quien
  crea, corre y activa** las calibraciones — es el operador administrativo de todo el ciclo.
- Tema 12 no entrega ni recibe claves de proveedores LLM en texto plano: solo invoca la API de
  Tema 07; las credenciales se envían una vez como `writeOnly` y se devuelven enmascaradas.

## 1. Reglas generales

**Aclaración de consumo (#215, preservada):** el frontend llama directamente al Gateway con
sesión humana ADMIN; consumo, fondos por key y PUT de bolsa usan requireConsumptionAdmin.
No se exigen simultáneamente principal humano y servicio. El camino M2M histórico conserva
sus requisitos. GET /admin/gateway/usage y calls aún son M2M mediante require(): el acceso
humano S1 fue descartado de la integración de consumos y no se publica. Esto no cambia otras rutas de esta
tabla. Ver [matriz operativa por endpoint](tema-12-consumo-ia-pantallas.md#9-matriz-operativa-verificada--base-e66a29a57-2026-10-18)
y [guía E2E segura con Franco y Lucho](tema-12-consumo-ia-pantallas.md#10-guía-e2e-con-franco-y-lucho).
El slice de consumo es de Back Office, no una entrega frontend pendiente de LLM. La validación
local de permisos no acredita validación JWT ni sanitización de headers del Gateway real.

| Elemento | Regla |
|---|---|
| Transporte HTTP | Todo bajo `/api/llm/**`, exclusivamente por el API Gateway. |
| Autenticación | Back Office llama por el API Gateway con token M2M y el Gateway lo marca como servicio **`backoffice-service`** (`X-Service-Id`); agrega `X-Delegated-User` (UUID del administrador) y **no** inyecta `X-User-Roles` en tokens de servicio. Nunca se envían ni se confían los headers `X-*`. Scope estándar `llm.golden-set.manage` para rúbricas de curso, Golden Sets, calibración, evidencia, credenciales, despliegues y observabilidad del AI Gateway (`GET /admin/gateway/usage` y `/admin/gateway/calls`); `llm.rubric-template.manage` para plantillas institucionales; `llm.institutional-calibration.manage` para la calibración institucional; `llm.model-assignment.manage` para las asignaciones de modelo. `traceparent` y `X-Request-Id` obligatorios. Ver §1.1 para el rol ADMIN. |
| Idempotencia | Toda escritura que el OpenAPI declara con `Idempotency-Key` (UUID) la exige: misma clave + mismo payload → mismo resultado; misma clave + payload distinto → `409`. Las asignaciones de modelo exigen el header por compatibilidad administrativa, pero todavía no implementan replay ni deduplicación persistente. |
| Errores | RFC 7807. `404` recurso inexistente, `409` conflicto de estado/idempotencia (p. ej. preview vencido), `422` entrada inválida. |
| Secretos | Credenciales de proveedor son `writeOnly` en el request y vienen enmascaradas en toda respuesta; nunca se filtran en eventos ni en logs. |
| Mensajería asíncrona | Envelope de plataforma `{event_id, event_type, event_version, timestamp, producer, payload}` con `event_version: 1` obligatorio, JSON plano, `event_type` en `MAYÚSCULAS_CON_GUION_BAJO` (skill `contratos-kafka` de Notificaciones). Un dominio = un tópico. |

### 1.1 Rol ADMIN delegado (acotado) y responsabilidad de Back Office

- Solo la **calibración institucional** (`/admin/institutional-calibration/**`) y la **asignación de
  modelos** (`/model-assignments/**`) exigen ADMIN. Como el Gateway no puede llevar un rol en un
  token de servicio, `llm-service` acepta como ADMIN delegado a un servicio de la lista
  `llm.gateway.admin-delegating-services` (hoy solo `backoffice-service`) cuando se cumplen **las tres
  condiciones juntas**: el `X-Service-Id` está en la lista, el request trae el scope del grupo y
  `X-Delegated-User` es un UUID válido. Si falta alguna: `401` sin identidad de servicio; `403` sin scope, sin delegado, con
  delegado inválido o con un servicio fuera de la lista.
- La excepción **no** abre otros endpoints ADMIN (por ejemplo el benchmark de RAG). Credenciales,
  `evaluator-models`, `test-model`, `discover-models` y `deployments` no exigen ADMIN: piden servicio
  confiable, scope y `X-Delegated-User`.
- **Responsabilidad de Back Office:** solo usa `backoffice-service` + `X-Delegated-User` para
  acciones de un ADMIN verificado en su frontera (`@PreAuthorize("hasRole('ADMIN')")`). `llm-service`
  confía en esa verificación y registra al usuario delegado como actor de la acción.
- El servicio confiable de la API administrativa cambió de `admin-service` a `backoffice-service`
  (`llm.gateway.trusted-service`). El generador, el tutor, RAG y el resto de los dominios mantienen
  su propio servicio confiable.
- **Credenciales (payload vigente):** `provider_key`, `display_name`, `configuration` y
  `secrets.apiKey` (`writeOnly`). El servicio guarda el secreto en Vault y administra su referencia
  internamente; el frontend no debe enviar una ruta secret_ref siguiendo un borrador anterior.

## 2. Qué nos llama Tema 12 (operando la API de Tema 07)

### 2.1 Rúbricas y Golden Sets

| Grupo | Endpoints |
|---|---|
| Plantillas institucionales | `GET/POST /admin/rubric-templates`; `GET/PATCH .../{rubricVersionId}`; `POST .../publish`; `POST .../next-version`. |
| Rúbricas de curso | `GET/POST/PATCH /courses/{courseId}/rubrics`; `POST .../{rubricVersionId}/publish`; `POST .../next-version`. |
| Golden Sets | `GET/POST /courses/{courseId}/golden-sets`; `POST .../copy-from-base/{baseVersionId}`; `GET/POST/PATCH/DELETE .../cases`; `POST .../publish`; `POST .../next-version`. |
| Importaciones | `POST .../golden-set-imports`; `POST .../{batchId}/validate`; `GET .../{batchId}/rows/{rowNumber}`; `POST .../{batchId}/commit`. |
| Evidencia | `GET .../eligible-interactions`; `POST .../{interactionId}/anonymize-preview`; `POST .../synthetic-golden-set-cases`. |

**Ejemplo — crear una rúbrica de curso** (`POST /courses/{courseId}/rubrics`, requestBody
`RubricInput`, exactamente 5 dimensiones):

```json
{
  "name": "Rúbrica Programación IV — 2026",
  "dimensions": [
    {
      "key": "AUTONOMY",
      "criterion": "Resuelve sin pedir la solución completa al tutor",
      "weight": 25,
      "anchors": {
        "low": { "behavior": "Copia la solución sugerida", "referenceScore": 20, "example": "..." },
        "medium": { "behavior": "Pide pistas puntuales", "referenceScore": 60, "example": "..." },
        "high": { "behavior": "Resuelve solo, consulta para validar", "referenceScore": 95, "example": "..." }
      }
    }
  ]
}
```

Respuesta: `RubricVersion` (agrega `id`, `familyId`, `version`, `state`: `DRAFT|PUBLISHED|SUPERSEDED`, `revision`).

### 2.2 Crear y activar una calibración

| Operación | Request mínimo | Response |
|---|---|---|
| `POST /courses/{courseId}/calibrations` | `rubric_version_id`, `golden_set_version_id`. | `202 CalibrationRun`. |
| `GET /courses/{courseId}/calibrations/{runId}` | Path. | `CalibrationRun` con estado y métricas. |
| `GET /courses/{courseId}/calibrations/stability-groups` | Path. | Grupos de estabilidad. |
| `POST /courses/{courseId}/calibrations/{runId}/activate-preview` | Path, `Idempotency-Key`. | `200 ActivationPreview` o `409`. |
| `POST /courses/{courseId}/calibrations/{runId}/activate` | Path, `Idempotency-Key`, `previewToken` + `challengeIds`. | `200 ActiveCalibration` o `409`. |
| `GET /courses/{courseId}/active-calibration` | Path. | `ActiveCalibration` o `404`. |
| `GET /courses/{courseId}/challenge-calibration-assignments` | Path. | `AssignmentPage`. |
| `GET /courses/{courseId}/pending-evaluations` | Path. | `PendingEvaluationPage`. |

**Ejemplo — crear una corrida:**

```json
{ "rubric_version_id": "9b1e2c3a-0000-4000-8000-000000000010", "golden_set_version_id": "9b1e2c3a-0000-4000-8000-000000000020" }
```

Respuesta `202`: `CalibrationRun` con `state: QUEUED`, `progress: 0`.

**Ejemplo — activar tras el preview:**

```json
{ "previewToken": "prev-8a21", "challengeIds": ["9b1e2c3a-0000-4000-8000-000000000100"] }
```

**Una corrida `PASSED` no pasa a `ACTIVE` automáticamente**: la activación es una operación
separada y explícita, `activate-preview` → `activate`. Un preview vencido, obsoleto o
incompatible con el estado actual devuelve `409`.

### 2.3 Proveedores y modelos

| Grupo | Endpoints |
|---|---|
| Adapters | `GET/POST /admin/model-adapters`. |
| Credenciales | `POST /admin/provider-credentials/{credentialId}/test-model` y `/deployments`. |
| Calibración institucional | `GET/POST /admin/institutional-calibration/profile`; `GET/POST /admin/institutional-calibration/runs`. |
| Evaluadores | `GET /admin/evaluator-models`; `GET .../active`; `GET .../calibration-target`; `GET .../events`. |
| Candidato | `POST .../{deploymentId}/chat`; `POST .../chat/stream`; `POST .../activate`; `POST .../select-for-calibration`; `GET .../usage`; `GET/DELETE .../{deploymentId}`. |
| Asignación | `GET/PUT /model-assignments/{function}`. El `PUT` legacy reemplaza el principal, habilita la función y elimina los respaldos TUTOR existentes. Para TUTOR, `GET/PUT /model-assignments/TUTOR/candidates` administra principal y hasta dos respaldos ordenados. La configuración A/B/C no activa failover productivo hasta #4932. |

Desde OpenAPI 4.16.0, `GET /model-assignments/{function}` responde `200` con
`{"model_deployment_id": null}` cuando la función no tiene modelo asignado; el `503` queda solo
para una falla real de persistencia. El consumidor (`backoffice-service`) tiene que tolerar `null`
y no asumir que el campo siempre trae un UUID. `GET /model-assignments/{function}/candidates`
responde `404` con `error: model_not_assigned` en ese caso.

**Ejemplo — registrar una credencial** (`secrets` es `writeOnly`, nunca vuelve en la respuesta):

```json
{ "provider_key": "groq", "display_name": "Groq producción", "configuration": { "baseUrl": "https://api.groq.com/openai/v1" }, "secrets": { "apiKey": "gsk_..." } }
```

Las respuestas administrativas están tipadas en OpenAPI 3.13.0: `/admin/providers` devuelve
`ProviderPage` con descriptores, campos de credencial y capacidades; los endpoints de
`provider-credentials` usan `CredentialPage`, `CredentialSummary`, `ModelPage` o `Deployment`
según la operación. Los despliegues incluyen `candidate_slot`, `chat_verified_at`, los datos de
credencial y `capabilities`. El uso devuelve `input_tokens`, `output_tokens`, `admin_tests` y
`evaluations`. El perfil institucional y sus corridas usan `InstitutionalProfile`, `CalibrationPage`
y `InstitutionalRunDetail`; `CalibrationRun` documenta también motivo, detalle de fallo y
`expiration_reason`. Los grupos de estabilidad se describen por `StabilityPage` y sus corridas.

### 2.4 Observabilidad del AI Gateway

El servicio Back Office consulta `GET /admin/gateway/usage` para el resumen por función y el estado de cuotas, y `GET /admin/gateway/calls?limit=50` para llamadas recientes. Ambas operaciones requieren principal de servicio con el scope estándar `llm.golden-set.manage`; `limit` acepta de 1 a 200. La configuración versionada de políticas (`GET /admin/gateway/budget-policies` y `PUT /admin/gateway/budget-policies/{functionKey}`) sigue siendo humana ADMIN.

### Reproceso administrativo de incidentes de skills

`POST /api/llm/admin/skill-incidents/{incidentId}/reprocess` es una operación manual exclusiva de una sesión humana con rol ADMIN. Requiere `Idempotency-Key`, `X-Request-Id` y `traceparent`, y recibe `origin_skill_version_id`, `target_attempt_id`, `reason` y `target_skill_version_id` opcional. Responde `202` con `reprocessing_run_id` y `status`; un intento `RETRY_EXHAUSTED` queda `AWAITING_ORIGIN_RESEND`, porque solo el servicio de origen puede reenviar la transcripción descartada. Errores: `400`, `401`, `403`, `404` y `409` si el incidente no está resuelto o ya tiene una corrida abierta.

### 2.5 Skills y calibración jerárquica — propuesto, no ejecutable todavía

Las rutas de Skills, borradores de calibración jerárquica y verificación/reanudación
administrativa están **propuestas**, no en el OpenAPI vigente. Detalle completo en
`docs/contracts/02-contratos-skills-y-calibracion.md` del repo de Tema 07 — no se duplica acá para
no desincronizarlo.

## 3. Qué le pedimos a Tema 12 (eventos que Tema 07 consume)

Canal `administration.events` (el tópico del dominio Administración de Tema 12 en `contratos-kafka`; ya
existe en el broker). Tema 07 filtra por `event_type`.

| `event_type` | Efecto en Tema 07 |
|---|---|
| `MODEL_CHANGED` | Dispara recalibración automática (RF-IA-32). |

🔴 **El schema ejecutable (`ModelChangedEvent`) hoy es `Envelope` + `event_type` únicamente, sin
`payload` definido.** Si el cambio de modelo dispara recalibración a nivel plataforma o por curso
es una decisión pendiente de Tema 12, no una suposición que ya esté en el schema.

## 4. Qué le damos a Tema 12 (eventos que Tema 07 publica)

Todo sale por `llm.events` (tópico del dominio LLM en `contratos-kafka`; asignado, todavía no creado en el
broker compartido). Filtren por `event_type`. Message key de los `CALIBRATION_*`: `rubric_version_id`.

| `event_type` | Canal | Efecto en Tema 12 |
|---|---|---|
| `CALIBRATION_APPROVED` | `llm.events` | Proyectar una corrida aprobada. |
| `CALIBRATION_OUT_OF_TOLERANCE` | `llm.events` | Proyectar que esa corrida no habilita la cohorte. |
| `JAILBREAK_INCIDENT_DETECTED` | `llm.events` | Abrir incidente administrativo (consumidores: Tema 12 + equipo de seguridad). |

🔴 **`CalibrationResultEvent` y `JailbreakIncidentEvent` hoy son `Envelope` + `event_type`
únicamente — ninguno de los dos tiene `payload` definido todavía.** Cuando se defina, ese payload
no debe contener soluciones esperadas, transcripciones, Markdown ni secretos. **Sin estos
endpoints/eventos, Tema 12 no tiene forma de demostrar una calibración de punta a punta.**

### 4.1 Auditoría de proveedores de IA para el historial — propuesto (issue 511)

🟡 **Propuesto, sin acuerdo escrito de Tema 12.** Implementado en `llm-service` detrás de
`llm.credentials.audit-events.enabled` (apagado por defecto): hasta acordar el contrato no sale ningún evento.
El contrato exacto es `ProviderCredentialAuditEvent` del AsyncAPI 9.26.0 (operación
`publishProviderCredentialAudit`, `x-implementation-status: proposed`).

| `event_type` | Operación | Datos propios |
|---|---|---|
| `PROVIDER_CREDENTIAL_CREATED` | Alta de un proveedor | — |
| `PROVIDER_CREDENTIAL_UPDATED` | Edición con cambios | `changes`: nombre anterior y nuevo; de la configuración solo los nombres de las claves que cambiaron |
| `PROVIDER_CREDENTIAL_SECRET_ROTATED` | Rotación de la clave | — (solo quién, cuándo y sobre qué credencial) |
| `PROVIDER_CREDENTIAL_DISABLED` | Quitar un proveedor (deshabilitación, no borrado físico) | — |
| `PROVIDER_CREDENTIAL_FUNDS_TOPPED_UP` | Agregar saldo | `funds` y `reason` |
| `PROVIDER_CREDENTIAL_FUNDS_SET` | Corregir saldo | `funds` y `reason` |

- **Canal y clave:** `llm.events`, Message Key `credential_id`. `organization_id` del sobre es la organización
  dueña de la credencial: desde el aislamiento por organización toda key `GLOBAL` tiene una, así que no hay
  eventos de plataforma sin organización.
- **Idempotencia:** `event_id` determinista por hecho; una reentrega lo repite. La repetición de un pedido con
  la misma `Idempotency-Key` no genera otro evento; una corrección con el mismo importe pedida dos veces, sí.
- **Qué no genera evento:** una edición sin cambios, un rechazo (404, 409, clave que el proveedor no acepta) y
  las keys personales de un docente ("Mis keys"), que quedan solo en la auditoría de `llm-service`.
- **Datos seguros:** nunca viajan el secreto, su máscara, la referencia al Vault, su versión ni un hash; tampoco
  los valores de la configuración, que pueden traer una URL con credenciales.
- **Actor:** `user_id` y `kind = PERSON` (más `via_service` si actuó por un servicio). Nombre y rol los resuelve
  Back Office.
- **Auditoría en origen:** con el flag apagado o encendido, cada operación confirmada deja su fila en
  `llm.audit_events` en la misma transacción que el cambio.

## 5. Bloqueos críticos (no son pendientes de diseño, son dependencias externas)

- El **Golden Set** — sin las muestras del docente para calibrar la rúbrica, ningún curso puede
  activarse. Es la dependencia de mayor plazo del proyecto y no es trabajo de desarrollo de ningún
  equipo.
- **Manejo de fallas del proveedor:** una corrida llama al proveedor una vez por caso del Golden
  Set, con Circuit Breaker por proveedor y backoff con tope; el job queda `fallido` si se agota el
  margen — nunca "degradación funcional" (una calibración con modelo local o degradado no sirve
  para aprobar RF-IA-36). Hoy no hay un evento específico de "no se pudo correr" — solo
  `CALIBRATION_OUT_OF_TOLERANCE`, que es un resultado, no un error de infraestructura (ver punto 3
  de la tabla de abajo).

## 6. Resumen de puntos abiertos (a confirmar con Tema 12)

| # | Punto | Estado |
|---|---|---|
| 1 | Payload de `MODEL_CHANGED` (alcance plataforma vs. curso). | 🟡 Payload entrante definido (AsyncAPI 9.9.0); sin consumidor ni emisor |
| 2 | Payload de `CALIBRATION_APPROVED` / `CALIBRATION_OUT_OF_TOLERANCE`. | 🟢 Acordado e implementado (AsyncAPI 9.9.0) |
| 3 | Evento distinto para "corrida no pudo ejecutarse" vs. "corrida no pasó PAR-14". | 🟢 Implementado: `CALIBRATION_RUN_FAILED` (AsyncAPI 9.9.0); `reason` lleva el código estable de la falla |
| 4 | Endpoints de Skills y calibración jerárquica. | 🟡 Propuestos, no en OpenAPI |
| 5 | Quién es dueño de la pantalla de límites de uso de IA por alumno (tensión con la privacidad del panel agregado de costos). | 🟡 Propuesto, sin resolver |
| 6 | Tópicos: `administration.events` (entrada, ya existe) y `llm.events` (salida, asignado en `contratos-kafka`, falta que Notificaciones lo cree). | 🔴 Pendiente de Notificaciones, no de Tema 12 |
| 7 | Auditoría de proveedores (§4.1, issue 511): Back Office ya registra `LLM_CREDENTIAL_CREATED` y `LLM_CREDENTIAL_DELETED` desde su fachada; hay que decidir qué fuente queda para alta y baja, para no contar dos veces. | 🟡 Propuesto, espera respuesta de Tema 12 |
| 8 | Auditoría de proveedores: nombres de los seis `event_type`, y si `DISABLED` (deshabilitación) les sirve como "eliminado". | 🟡 Propuesto, espera respuesta de Tema 12 |
| 9 | Auditoría de proveedores: alcance (se emiten keys de organización y de curso; las personales no) y actor sin nombre ni rol. | 🟡 Propuesto, espera respuesta de Tema 12 |
| 10 | Auditoría de proveedores: historia previa. Los movimientos de saldo anteriores se pueden reemitir; altas, ediciones, rotaciones y bajas anteriores no tienen registro y no se reconstruyen. | 🟡 Propuesto, espera respuesta de Tema 12 |

## 7. Alineación de auditoría Kafka (2026-09-26)

`MODEL_CHANGED`, `LLM_BUDGET_ALERT` y `JAILBREAK_INCIDENT_DETECTED` son operaciones **proposed** en AsyncAPI (v9.9.0): no existe listener o publicador que las implemente. `CALIBRATION_APPROVED`, `CALIBRATION_OUT_OF_TOLERANCE` y `CALIBRATION_RUN_FAILED` ya están implementados (v9.9.0). Los seis campos del envelope (con `event_version: 1`) y los headers `traceparent` / `X-Request-Id` siguen siendo obligatorios por contrato; las brechas de validación y propagación identificadas por la auditoría requieren una corrección de código y pruebas posterior.

## 8. Cómo seguir

1. Tema 12 confirma o corrige los puntos 1 a 5 de la sección 6.
2. Una vez acordado un punto, se actualiza el mismo día el schema ejecutable afectado y este documento deja de listarlo como 🔴/🟡.
3. La creación de `llm.events`, el formato canónico de `timestamp` y la política de evolución se coordinan con Notificaciones.
