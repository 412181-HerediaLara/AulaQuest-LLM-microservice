# Adenda EP-08 · MOD-H10b — Calibrar, previsualizar y examinar la política (contrato 3.8.0)

> **Estado: INTEGRADA.** Las cuatro operaciones ya están en `llm-service.openapi.yaml` (3.8.0), con su controller
> (`ModerationPolicyCalibrationController`). La regla de activación está en `PolicyActivationRule`. Decisiones aprobadas por
> Disca el 2026-10-11 (abajo). Antes de H10b están V95 y las versiones/activaciones (misma versión 3.8.0 del contrato); el caché de respuestas es V96.

Cambio **aditivo** salvo una regla nueva sobre `POST /admin/moderation/policy/activations` (ver "Regla de activación").
Cuatro operaciones bajo `/admin/moderation/policy`. No toca `/api/llm/**` ni el contrato con chat.

## Reglas

- **Autorización:** la misma del corpus y de la 3.8.0 (`backoffice-service`, ADMIN, scope `llm.moderation-corpus.manage`).
- **Severidad** en el cable: `LOW/MEDIUM/HIGH`. Ningún texto de mensaje en cuerpos ni errores: los casos se nombran por su
  `case_ref`. Ninguna operación acepta texto libre: solo los sets del corpus (`CALIBRATION`, `GOLDEN`). Mensajes de alumnos nunca.
- **Las respuestas de los proveedores se guardan una sola vez** por (texto que recibió el proveedor, proveedor, modelo,
  huella de configuración). Cambiar una etiqueta, un umbral o una política **no cuesta ninguna llamada**: se recalcula sobre
  lo guardado. Solo un texto nuevo o editado, otro modelo u otra configuración necesita llamar.
- **Completar respuestas es lento y requiere confirmación.** El ADMIN ve cuántas llamadas faltan y cuánto tardan, y las
  confirma mandando ese mismo número. Corre en segundo plano respetando la cuota del proveedor.
- **Nunca se calibra con datos parciales:** si falta alguna respuesta, la operación responde 409 `responses_missing` con lo que falta.
- **Calibrar solo mira el set `CALIBRATION`.** El golden solo lo usa el examen de la vista previa.

## Operaciones

| Método y ruta | Qué hace | Respuestas |
|---|---|---|
| `GET /admin/moderation/policy/responses` | Por proveedor: respuestas guardadas, las que faltan, antigüedad, ritmo y tiempo estimado, y si hay una corrida en curso | 200, 401, 403 |
| `POST /admin/moderation/policy/responses/completions` | Confirma y empieza a completar las respuestas que faltan, en segundo plano | 202, 400, 401, 403, 409, 422 |
| `POST /admin/moderation/policy/calibrations` | Calibra con lo guardado del set `CALIBRATION` y devuelve la política propuesta | 200, 400, 401, 403, 409, 422 |
| `GET /admin/moderation/policy/versions/{version}/preview` | Diferencia contra la política vigente y examen contra el golden pareado | 200, 401, 403, 404, 409 |

### Cómo se usan juntas

1. `GET /responses` → "faltan 100 llamadas al safeguard, unos 50 min".
2. `POST /responses/completions` con `confirmed_calls: 100` → 202. `GET /responses` muestra cuánto falta mientras corre.
3. `POST /calibrations` → tabla por proveedor y política propuesta (umbrales y mapa por categoría del proveedor).
4. `POST /versions` (3.8.0) con esa propuesta → versión guardada y pareada con el golden.
5. `GET /versions/{version}/preview` → diferencia y examen (el examen se guarda por `(policy_hash, golden_version)`).
6. `POST /activations` (3.8.0) → activa, o vuelve atrás.

### Regla de activación (cambia `POST /activations` de la 3.8.0)

Antes de activar, la versión necesita un examen guardado contra su golden pareado (paso 5).
- Sin examen: **422** `exam_missing`.
- Examen que no alcanza (menos de **90 %** de los casos a bloquear bloqueados, o algún falso positivo): **422** `exam_not_met`,
  **salvo** que el pedido traiga `exception_reason`. Con excepción, activa y la deja registrada en `exception_reason`
  (la columna ya existe en V95).
- La regla mira si la versión tiene un examen guardado: al volver atrás a una que ya se examinó no hace falta repetirlo.

### Qué proveedores examinan

El examen mide lo que de verdad decide. Con `llm.moderation.routing.mode=PRIORITY` decide solo el **primero** de
`routing.order` (hoy el safeguard); omni entra únicamente si el primero falla, y eso no se puede reproducir desde lo guardado.
Con `ROUND_ROBIN` deciden todos. La respuesta del examen trae una entrada por proveedor, marcada `decides: true|false`; **solo
las que deciden bloquean la activación**, las demás son informativas.

### Errores (`application/problem+json`, extensión `error`)

| HTTP | `error` | Cuándo |
|---|---|---|
| 400 | — | cuerpo o parámetro inválido |
| 404 | `policy_version_not_found` | la versión del preview no existe |
| 409 | `responses_missing` | faltan respuestas para calibrar o examinar (trae `missing`) |
| 409 | `missing_calls_changed` | `confirmed_calls` ya no es lo que falta (trae `missing_calls`) |
| 409 | `completion_in_progress` | ya hay una corrida en curso para ese proveedor |
| 422 | `provider_not_enabled` | el proveedor no está habilitado o no existe |
| 422 | `nothing_to_complete` | no falta ninguna respuesta |
| 422 | `exam_missing`, `exam_not_met` | solo en `POST /activations`, ver arriba |

## Fragmento OpenAPI (para pegar en `llm-service.openapi.yaml` al integrarlo)

```yaml
  /admin/moderation/policy/responses:
    get:
      operationId: getModerationPolicyResponses
      summary: Estado de las respuestas guardadas de los proveedores (ADMIN)
      description: Por proveedor habilitado, en el orden del ruteo. `running` y `missing` salen de la base; `stopped_reason` solo lo conoce la instancia que corrió.
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      responses: {'200': {$ref: '#/components/responses/ModerationPolicyResponses'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}}
  /admin/moderation/policy/responses/completions:
    post:
      operationId: completeModerationPolicyResponses
      summary: Confirma y completa en segundo plano las respuestas que faltan
      description: |-
        `confirmed_calls` tiene que ser la cantidad que faltaba cuando el ADMIN la vio (`GET /responses`); si cambió, 409 `missing_calls_changed`. Responde 202 sin esperar: respeta la cuota del proveedor y se detiene ante un 429 o un proveedor caído (lo guardado hasta ahí queda). 409 `completion_in_progress` si ya hay una corrida; 422 si no falta nada o el proveedor no está habilitado.
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      requestBody: {required: true, content: {application/json: {schema: {$ref: '#/components/schemas/ModerationPolicyCompletionInput'}}}}
      responses: {'202': {$ref: '#/components/responses/ModerationPolicyResponses'}, '400': {$ref: '#/components/responses/Problem'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}, '409': {$ref: '#/components/responses/Problem'}, '422': {$ref: '#/components/responses/Problem'}}
  /admin/moderation/policy/calibrations:
    post:
      operationId: calibrateModerationPolicy
      summary: Calibra la política con las respuestas guardadas del set de calibración
      description: |-
        No llama a ningún proveedor. 409 `responses_missing` si falta alguna respuesta del set `CALIBRATION` (nunca calibra con datos parciales). Devuelve, por proveedor, lo recomendado y cómo bloquea con eso. No guarda nada: la propuesta se guarda con `POST /versions`.
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      responses: {'200': {$ref: '#/components/responses/ModerationPolicyCalibration'}, '400': {$ref: '#/components/responses/Problem'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}, '409': {$ref: '#/components/responses/Problem'}, '422': {$ref: '#/components/responses/Problem'}}
  /admin/moderation/policy/versions/{version}/preview:
    get:
      operationId: previewModerationPolicyVersion
      summary: Diferencia con la política vigente y examen contra el golden pareado
      description: |-
        El examen se calcula con lo guardado y se guarda por `(policy_hash, golden_version)`. 409 `responses_missing` si falta alguna respuesta del golden. Los casos que fallan se nombran por `case_ref`, sin texto.
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      parameters: [{name: version, in: path, required: true, schema: {type: integer, minimum: 1}}]
      responses: {'200': {$ref: '#/components/responses/ModerationPolicyPreview'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}, '404': {$ref: '#/components/responses/Problem'}, '409': {$ref: '#/components/responses/Problem'}}
```

```yaml
    ModerationPolicyCompletionInput:
      type: object
      required: [provider, dataset, confirmed_calls]
      properties:
        provider: {type: string, description: 'Id del proveedor, tal como figura en `GET /responses`'}
        dataset: {type: string, enum: [CALIBRATION, GOLDEN, ALL]}
        confirmed_calls: {type: integer, minimum: 1, description: 'Las llamadas que el ADMIN vio que faltaban'}
    ModerationPolicyResponsesStatus:
      type: object
      required: [providers]
      properties:
        providers:
          type: array
          items:
            type: object
            required: [provider, model, stored, missing_calls, running]
            properties:
              provider: {type: string}
              model: {type: string}
              stored: {type: integer, description: 'Respuestas guardadas para la configuración vigente'}
              missing_calls: {type: integer, description: 'Llamadas que faltan, sumando CALIBRATION y GOLDEN'}
              missing_by_dataset: {type: object, properties: {CALIBRATION: {type: integer}, GOLDEN: {type: integer}}}
              oldest_response_at: {type: string, format: date-time, description: 'Ausente si no hay ninguna guardada'}
              calls_per_minute: {type: number, description: 'Ritmo con el que se estima el tiempo; sale de la configuración'}
              estimated_minutes: {type: number, description: 'Ausente si no falta nada'}
              running: {type: boolean}
              stopped_reason: {type: string, enum: [RATE_LIMITED, PROVIDER_DOWN, BUDGET_EXHAUSTED, BREAKER_OPEN], description: 'Por qué se detuvo la última corrida de esta instancia. BUDGET_EXHAUSTED y BREAKER_OPEN solo aparecen con llm.moderation.via-gateway=true'}
    ModerationPolicyCalibration:
      type: object
      required: [providers]
      properties:
        providers:
          type: array
          items:
            type: object
            required: [provider, decides_by, blocked, blocking, false_positives, matches_active]
            properties:
              provider: {type: string}
              decides_by: {type: string, enum: [SCORE, CATEGORY]}
              thresholds: {type: object, properties: {media: {type: number}, alta: {type: number}}, description: 'Recomendados (si decide por score) o vigentes (si decide por categoría)'}
              provider_categories: {type: object, additionalProperties: {type: string, enum: [LOW, MEDIUM, HIGH]}, description: 'Solo si decide por categoría'}
              blocked: {type: integer}
              blocking: {type: integer}
              false_positives: {type: integer}
              matches_active: {type: boolean, description: 'true si la política vigente ya es la recomendada'}
    ModerationPolicyPreview:
      type: object
      required: [version, golden_version, diff, exams, meets_target]
      properties:
        version: {type: integer}
        golden_version: {type: integer}
        active_version: {type: integer, description: 'Ausente si rige el application.yml'}
        diff:
          type: array
          description: 'Qué cambia contra la política vigente'
          items:
            type: object
            required: [kind, key]
            properties:
              kind: {type: string, enum: [THRESHOLD, PROVIDER_CATEGORY, CORPUS_CATEGORY]}
              key: {type: string, description: 'Ej. `omni-moderation.media` o `llama-guard.INSULT`'}
              from: {type: string, description: 'Ausente si la clave es nueva'}
              to: {type: string, description: 'Ausente si la clave sale'}
        exams:
          type: array
          items:
            type: object
            required: [provider, decides, cases, blocking, blocked, severity_hits, false_positives, missed_blocks]
            properties:
              provider: {type: string}
              decides: {type: boolean, description: 'Solo los que deciden bloquean la activación'}
              cases: {type: integer}
              blocking: {type: integer}
              blocked: {type: integer}
              severity_hits: {type: integer}
              false_positives: {type: array, items: {type: string}, description: '`case_ref` de los casos BAJA que se bloquearon'}
              missed_blocks: {type: array, items: {type: string}, description: '`case_ref` de los casos a bloquear que no se bloquearon'}
        meets_target: {type: boolean, description: 'true si todos los que deciden bloquean al menos el 90 % y no tienen falsos positivos'}
```

Componentes de respuesta (mismo estilo que los de la 3.8.0): `ModerationPolicyResponses` → `ModerationPolicyResponsesStatus`,
`ModerationPolicyCalibration` y `ModerationPolicyPreview`.

## Decisiones tomadas (Disca, 2026-10-11)

1. **Cuatro operaciones**, una por pantalla del panel: estado, completar, calibrar y vista previa.
2. **Bloquean la activación solo los proveedores que deciden** (el primero en `PRIORITY`); omni queda informativo.
3. **La primera activación también exige examen**, igual que las demás.
4. **Ritmo (`calls_per_minute`):** el `application.yml` trae `llama-guard: 2` (lo que dice el comentario de la key gratuita
   de Groq). Para omni no hay dato en el repo, así que no tiene ritmo: se completa sin pausas y no muestra tiempo estimado.
   Se puede cargar con `llm.moderation.policy.completion.calls-per-minute.omni-moderation`.
5. **El examen se guarda en `moderation_exam_results`** (V86), una fila por proveedor que decide. No se agrega ninguna tabla.
6. **Estado de la corrida:** `missing_calls` y `running` salen de la base (candado de Postgres) y valen desde cualquier
   instancia; `stopped_reason` solo lo ve la instancia que corrió.

## Cómo quedó implementado (cosas a tener presente)

- **El examen se ata a la política completa, no solo al mapa del corpus.** `moderation_exam_results.policy_hash` guarda
  `PolicyRecord.examHash()` (mapa del corpus, umbrales y categorías por proveedor), no `policy_hash` de la versión. Con solo el
  mapa del corpus, dos versiones con los mismos ejemplos y otros umbrales compartirían examen, y el examen de una habilitaría
  a la otra. Dos versiones con el mismo contenido sí comparten examen. No hay cambio de esquema.
- **Un proveedor que no decide** solo figura en el examen si tiene todas las respuestas guardadas; si le faltan, se omite (no
  da 409). Solo las respuestas que faltan a un proveedor que decide dan 409 `responses_missing`.
- **Sin proveedores que decidan** (ninguno habilitado, o el primero del ruteo no se puede examinar, por ejemplo uno falso)
  no se puede previsualizar (422 `provider_not_enabled`) ni activar (422 `exam_missing`).
- **Un 429** se reconoce porque el mensaje de la excepción del cliente HTTP empieza con `429`. Con
  `llm.moderation.via-gateway=true`, el presupuesto diario del lote agotado se informa `BUDGET_EXHAUSTED` y el breaker abierto
  del gateway `BREAKER_OPEN`; cualquier otra falla se informa como `PROVIDER_DOWN`. El mensaje nunca se registra: puede traer
  texto del proveedor.
- **Sobre `omni-moderation-latest`:** el proveedor puede cambiar lo que hay detrás de ese nombre sin avisar y el caché seguiría
  devolviendo respuestas viejas; `oldest_response_at` muestra su antigüedad. Un "volver a pedir" manual queda para más adelante.
