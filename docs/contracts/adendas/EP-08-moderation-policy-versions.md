# Adenda EP-08 · MOD-H10a — Versiones de política de moderación (contrato 3.8.0)

> **Estado: INTEGRADA.** Las cuatro operaciones ya están en `llm-service.openapi.yaml` (3.8.0), con su controller
> (`ModerationPolicyAdminController`). Decisiones aprobadas por Disca el 2026-10-11: scope del corpus
> (`llm.moderation-corpus.manage`), número 3.7.0, renumerado a 3.8.0 al integrar develop y 201 también en el replay de la `Idempotency-Key`.

Cambio **aditivo**: cuatro operaciones nuevas bajo `/admin/moderation/policy`. No toca ningún esquema v1 de `/api/llm/**`
ni el contrato con chat (la severidad y los umbrales nunca viajaron en ese contrato).

## Reglas

- **Autorización:** misma cadena que el corpus (`backoffice-service`, rol ADMIN en la identidad del Gateway). Sin
  identidad válida 401; sin ADMIN 403; sin el scope 403. Scope: `llm.moderation-corpus.manage` (el mismo del corpus y del golden).
- **Severidad** en el cable: `LOW/MEDIUM/HIGH` (se guarda `BAJA/MEDIA/ALTA`). Ningún texto de mensaje en cuerpos ni errores.
- **Una versión es inmutable.** Guardarla no la activa. Activar y volver atrás son la misma operación: activar una versión
  **menor** que la vigente queda registrado como `ROLLBACK`. Nada se borra.
- **El servidor deriva lo que sale del corpus.** El cliente no manda el mapa del corpus ni la versión del golden: el
  servidor deriva la política del calibration set (H12), crea o reutiliza el golden pareado y guarda `policy_hash` y
  `golden_version` en la versión. Así una versión no puede contradecir al examen.
- **Activar exige la versión que el ADMIN vio vigente** (`expected_active_version`). Si ya cambió, 409: dos admins a la
  vez no se pisan. Con la misma `Idempotency-Key` se devuelve la activación ya hecha.
- **Alcance a las instancias:** la que recibe el pedido refresca su política al terminar; las demás, en hasta 30 s
  (`llm.moderation.policy.refresh-delay-ms`). Las decisiones ya guardadas no cambian.

## Operaciones

| Método y ruta | Qué hace | Respuestas |
|---|---|---|
| `GET /admin/moderation/policy/versions` | Versiones, de la más nueva a la más vieja, y cuál rige (`active_version`, ausente si rige el `application.yml`) | 200, 401, 403 |
| `POST /admin/moderation/policy/versions` | Guarda una versión nueva (no la activa) | 201, 400, 401, 403, 404, 422 |
| `GET /admin/moderation/policy/activations` | Registro de activaciones y vueltas atrás, de la más nueva a la más vieja | 200, 401, 403 |
| `POST /admin/moderation/policy/activations` | Activa una versión o vuelve atrás | 201, 400, 401, 403, 404, 409, 422 |

### Errores (`application/problem+json`, extensión `error`)

| HTTP | `error` | Cuándo |
|---|---|---|
| 400 | — | cuerpo inválido o `Idempotency-Key` ausente |
| 404 | `policy_version_not_found` | la versión a activar no existe |
| 404 | `golden_version_not_found` | no existe la versión del golden |
| 409 | `active_version_changed` | la vigente cambió desde que el ADMIN la vio |
| 409 | `already_active` | esa versión ya rige |
| 409 | `idempotency_key_reused` | la clave ya se usó para otra versión |
| 422 | `reason_required` | falta el motivo |
| 422 | `policy_not_unanimous` | una categoría del corpus no es unánime |
| 422 | `category_map_unknown_category` | el mapa nombra una categoría que el corpus no tiene |
| 422 | `none_must_be_low` | una categoría mapeada a `none` no es `LOW` |
| 422 | `provider_category_not_unanimous` | categorías del corpus con el mismo destino y severidades distintas |
| 422 | `provider_category_mismatch` | el mapa de un proveedor contradice al corpus |

## Fragmento OpenAPI (para pegar en `llm-service.openapi.yaml` al integrarlo)

```yaml
  /admin/moderation/policy/versions:
    get:
      operationId: listModerationPolicyVersions
      summary: Versiones de la política de moderación y cuál rige (ADMIN)
      description: De la más nueva a la más vieja. `active_version` falta si rige el `application.yml`.
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      responses: {'200': {$ref: '#/components/responses/ModerationPolicyVersions'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}}
    post:
      operationId: createModerationPolicyVersion
      summary: Guarda una versión de política (no la activa)
      description: |-
        El servidor deriva `corpus_policy` del calibration set y parea la versión con el golden (H12). 422 si el corpus
        no es unánime, si falta `reason` o si los mapas se contradicen. 404 si `golden_version` no existe.
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      requestBody: {required: true, content: {application/json: {schema: {$ref: '#/components/schemas/ModerationPolicyVersionInput'}}}}
      responses: {'201': {$ref: '#/components/responses/ModerationPolicyVersionWritten'}, '400': {$ref: '#/components/responses/Problem'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}, '404': {$ref: '#/components/responses/Problem'}, '422': {$ref: '#/components/responses/Problem'}}
  /admin/moderation/policy/activations:
    get:
      operationId: listModerationPolicyActivations
      summary: Registro de activaciones y vueltas atrás (ADMIN)
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      responses: {'200': {$ref: '#/components/responses/ModerationPolicyActivations'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}}
    post:
      operationId: activateModerationPolicyVersion
      summary: Activa una versión de política o vuelve atrás
      description: |-
        Activar una versión menor que la vigente queda como `ROLLBACK`. 409 si la vigente ya no es `expected_active_version`,
        si esa versión ya rige o si la `Idempotency-Key` se usó para otra versión. Con la misma clave y la misma versión
        devuelve la activación ya hecha.
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      parameters: [{$ref: '#/components/parameters/IdempotencyKey'}]
      requestBody: {required: true, content: {application/json: {schema: {$ref: '#/components/schemas/ModerationPolicyActivationInput'}}}}
      responses: {'201': {$ref: '#/components/responses/ModerationPolicyActivationWritten'}, '400': {$ref: '#/components/responses/Problem'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}, '404': {$ref: '#/components/responses/Problem'}, '409': {$ref: '#/components/responses/Problem'}, '422': {$ref: '#/components/responses/Problem'}}
```

```yaml
    ModerationPolicyVersionInput:
      type: object
      required: [thresholds, provider_categories, category_map, reason]
      properties:
        thresholds:
          type: object
          description: 'Umbrales por proveedor (`default` para el resto)'
          additionalProperties: {type: object, required: [media, alta], properties: {media: {type: number, minimum: 0, maximum: 1}, alta: {type: number, minimum: 0, maximum: 1}}}
        provider_categories:
          type: object
          description: 'Severidad por categoría del proveedor, por proveedor (los que deciden por categoría)'
          additionalProperties: {type: object, additionalProperties: {type: string, enum: [LOW, MEDIUM, HIGH]}}
        category_map:
          type: object
          description: 'Categoría del corpus a categoría del proveedor; `none` si no es violación (debe ser LOW)'
          additionalProperties: {type: string}
        reason: {type: string, minLength: 1, maxLength: 500}
    ModerationPolicyVersion:
      type: object
      required: [version, policy_hash, corpus_policy, thresholds, provider_categories, category_map, golden_version, reason, actor, created_at]
      properties:
        version: {type: integer, minimum: 1}
        policy_hash: {type: string, description: 'SHA-256 del mapa del corpus; el mismo que ata los exámenes del golden'}
        corpus_policy: {type: object, additionalProperties: {type: string, enum: [LOW, MEDIUM, HIGH]}}
        thresholds: {type: object, additionalProperties: {type: object, properties: {media: {type: number}, alta: {type: number}}}}
        provider_categories: {type: object, additionalProperties: {type: object, additionalProperties: {type: string, enum: [LOW, MEDIUM, HIGH]}}}
        category_map: {type: object, additionalProperties: {type: string}}
        golden_version: {type: integer, minimum: 1}
        parent_version: {type: integer, description: 'Ausente en la primera'}
        reason: {type: string}
        actor: {type: string, format: uuid}
        created_at: {type: string, format: date-time}
    ModerationPolicyActivationInput:
      type: object
      required: [version, reason]
      properties:
        version: {type: integer, minimum: 1}
        expected_active_version: {type: integer, minimum: 1, description: 'La que el ADMIN vio vigente; ausente si rige el application.yml'}
        reason: {type: string, minLength: 1, maxLength: 500}
        exception_reason: {type: string, minLength: 1, maxLength: 500, description: 'Motivo de la excepción si el examen no alcanzó (se exige en MOD-H10b)'}
    ModerationPolicyActivation:
      type: object
      required: [id, policy_version, action, actor, reason, created_at]
      properties:
        id: {type: integer, format: int64, description: 'Orden de registro; la activa es la mayor'}
        policy_version: {type: integer}
        previous_version: {type: integer, description: 'Ausente en la primera activación'}
        action: {type: string, enum: [ACTIVATE, ROLLBACK]}
        actor: {type: string, format: uuid}
        reason: {type: string}
        exception_reason: {type: string}
        created_at: {type: string, format: date-time}
```

Respuestas de componentes (mismo estilo que `ModerationGoldenVersions`): `ModerationPolicyVersions` (`active_version` + `items`),
`ModerationPolicyVersionWritten`, `ModerationPolicyActivations` (`items`) y `ModerationPolicyActivationWritten`.

## Decisiones tomadas (Disca, 2026-10-11)

1. **Scope:** se reusa `llm.moderation-corpus.manage`, como el golden. No hace falta que el Back Office emita un scope nuevo.
   Si más adelante se quiere separar quién edita ejemplos de quién cambia lo que se bloquea en vivo, se agrega
   `llm.moderation-policy.manage` y una propiedad `llm.gateway.moderation-policy-required-scope`.
2. **Número de contrato:** se pidió 3.7.0 (la 3.6.0 era la de `develop`); otra rama tomó la 3.7.0 antes, así que al integrar `develop` quedó **3.8.0**.
3. **Replay con la misma `Idempotency-Key`:** responde **201** con la activación ya hecha, igual que la primera vez.

## Cosas a tener presente

- `POST /versions` puede crear una versión nueva del golden (H12 `deriveVersion`) si el mapa del corpus cambió, y
  relabelea el golden vivo, aunque la política todavía no esté activa. Las versiones del golden son inmutables y cada
  política guarda la suya, así que activar una anterior sigue examinando contra su golden.
- El examen del 90 % con 0 falsos positivos y la excepción motivada se exigen en MOD-H10b: hoy `exception_reason` se guarda
  pero no se exige.
