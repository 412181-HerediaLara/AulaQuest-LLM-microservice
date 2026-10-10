# Adenda EP-08 · MOD-H09 — API admin del corpus de moderación (propuesta de contrato 3.4.0)

> **Estado: PROPUESTA para aprobación (H09-T02).** Todavía **no** está en
> `llm-service.openapi.yaml`. Diseño: [`11-moderacion-corpus-editable.md`](../../02-arquitectura-y-plataforma/11-moderacion-corpus-editable.md).

## Por qué es una adenda y no un cambio directo

`OpenApiContractTest.everyOperationInTheContractHasAControllerBehindIt` exige que cada operación del
contrato tenga un controller. Si estas rutas entraran hoy a `llm-service.openapi.yaml`, el build
fallaría hasta que exista el controller. Por eso el fragmento de abajo se **integra al contrato
junto con el controller (H09-T06)**, en el mismo PR, y recién ahí corren `OpenApiContractTest`,
`ContractCoherenceTest`, `ContractSnakeCaseTest` y `ModerationContractHashTest`.

Es un cambio **aditivo** (nuevas rutas bajo `/admin`): sube la versión a **3.4.0** y no toca ningún
esquema v1 de `/api/llm/**` ni el contrato con chat (`CONTRATO-MODERACION-LLM-CHAT.md`).

## Reglas de la API

- Autorización: servicio confiable `backoffice-service`, ADMIN delegado (`X-Delegated-User`) y scope
  `llm.moderation-corpus.manage`. Sin identidad válida: 401. Sin ADMIN o sin scope: 403.
- Nombres de cable en `snake_case`. Severidad en el cable: `LOW`, `MEDIUM`, `HIGH` (se guarda
  `BAJA/MEDIA/ALTA`).
- Errores en RFC 7807 (`application/problem+json`); nunca incluyen el texto del mensaje.
- `reason` es obligatorio en alta, edición y baja.
- `dataset` puede ser `CALIBRATION` o `GOLDEN`; solo `CALIBRATION` admite escritura (el golden
  responde 422).
- Cada escritura devuelve la nueva `corpus_version`.

## Cambio de versión (texto para `info.description`)

```
## Cambios de la 3.4.0 (aditivo)

MOD-H09: API administrativa del corpus de moderación bajo `/admin/moderation/corpus`. El ADMIN lista, crea,
edita y elimina casos del set de calibración (con `reason` obligatorio), busca con sugerencias, consulta las
categorías y exporta el corpus a `.jsonl`. El golden set es de solo lectura. Requiere el scope
`llm.moderation-corpus.manage`. No cambia `/api/llm/**` ni el contrato con chat.
```

## Fragmento para `paths:`

```yaml
  /admin/moderation/corpus/cases:
    get:
      operationId: listModerationCorpusCases
      summary: Lista los casos del corpus de moderación (ADMIN)
      description: Paginado, ordenado por `case_ref`. Sin `dataset` devuelve ambos sets.
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      parameters:
        - {name: dataset, in: query, required: false, schema: {type: string, enum: [CALIBRATION, GOLDEN]}}
        - {name: category, in: query, required: false, schema: {type: string}}
        - {name: severity, in: query, required: false, schema: {type: string, enum: [LOW, MEDIUM, HIGH]}}
        - $ref: '#/components/parameters/Page'
        - $ref: '#/components/parameters/Size'
      responses: {'200': {$ref: '#/components/responses/ModerationCorpusCasePage'}, '400': {$ref: '#/components/responses/Problem'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}}
    post:
      operationId: createModerationCorpusCase
      summary: Agrega un caso al set de calibración
      description: |-
        422 si el mensaje ya está (o es casi idéntico) en el golden set, si la categoría no existe, si la
        severidad no coincide con la de su categoría o con `expected_block`, o si una categoría protegida
        quedaría en `LOW`.
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      requestBody: {required: true, content: {application/json: {schema: {$ref: '#/components/schemas/ModerationCorpusCaseInput'}}}}
      responses: {'201': {$ref: '#/components/responses/ModerationCorpusCaseWritten'}, '400': {$ref: '#/components/responses/Problem'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}, '422': {$ref: '#/components/responses/Problem'}}
  /admin/moderation/corpus/cases/{caseId}:
    patch:
      operationId: updateModerationCorpusCase
      summary: Edita un caso del set de calibración
      description: Solo cambian los campos enviados. Mismos 422 que el alta, más 404 si el caso no existe y 422 si es del golden o si la categoría de origen quedaría sin casos.
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      parameters: [{name: caseId, in: path, required: true, schema: {type: string, format: uuid}}]
      requestBody: {required: true, content: {application/json: {schema: {$ref: '#/components/schemas/ModerationCorpusCasePatch'}}}}
      responses: {'200': {$ref: '#/components/responses/ModerationCorpusCaseWritten'}, '400': {$ref: '#/components/responses/Problem'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}, '404': {$ref: '#/components/responses/Problem'}, '422': {$ref: '#/components/responses/Problem'}}
    delete:
      operationId: deleteModerationCorpusCase
      summary: Elimina un caso del set de calibración
      description: Exige `reason`. 422 si el caso es del golden o si su categoría quedaría sin casos.
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      parameters: [{name: caseId, in: path, required: true, schema: {type: string, format: uuid}}]
      requestBody: {required: true, content: {application/json: {schema: {type: object, required: [reason], properties: {reason: {type: string, minLength: 1, maxLength: 500}}}}}}
      responses: {'200': {$ref: '#/components/responses/ModerationCorpusCaseWritten'}, '400': {$ref: '#/components/responses/Problem'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}, '404': {$ref: '#/components/responses/Problem'}, '422': {$ref: '#/components/responses/Problem'}}
  /admin/moderation/corpus/suggestions:
    get:
      operationId: suggestModerationCorpusCases
      summary: Sugerencias del buscador (ADMIN)
      description: Con `q` de 2 o más caracteres devuelve hasta 10 casos y categorías que contienen lo escrito, sin distinguir tildes ni mayúsculas. Sin coincidencias, listas vacías. Con menos de 2 caracteres, 400.
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      parameters: [{name: q, in: query, required: true, schema: {type: string, minLength: 2, maxLength: 200}}]
      responses: {'200': {$ref: '#/components/responses/ModerationCorpusSuggestions'}, '400': {$ref: '#/components/responses/Problem'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}}
  /admin/moderation/corpus/categories:
    get:
      operationId: listModerationCorpusCategories
      summary: Categorías del corpus con su severidad y cantidad de casos
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      responses: {'200': {$ref: '#/components/responses/ModerationCorpusCategories'}, '401': {$ref: '#/components/responses/Problem'}, '403': {$ref: '#/components/responses/Problem'}}
  /admin/moderation/corpus/export:
    get:
      operationId: exportModerationCorpus
      summary: Exporta un set del corpus a `.jsonl`
      description: Mismo formato que `calibration-set.jsonl` y `golden-set.jsonl` (severidad `BAJA/MEDIA/ALTA`), para versionar el baseline del CI.
      security: [{ serviceJwt: [llm.moderation-corpus.manage] }]
      parameters: [{name: dataset, in: query, required: true, schema: {type: string, enum: [CALIBRATION, GOLDEN]}}]
      responses:
        '200': {description: Una línea JSON por caso, content: {application/x-ndjson: {schema: {type: string}}}}
        '400': {$ref: '#/components/responses/Problem'}
        '401': {$ref: '#/components/responses/Problem'}
        '403': {$ref: '#/components/responses/Problem'}
```

## Fragmento para `components.responses:`

```yaml
    ModerationCorpusCasePage: {description: Página de casos del corpus, content: {application/json: {schema: {type: object, required: [items, page, size, total, corpus_version], properties: {items: {type: array, items: {$ref: '#/components/schemas/ModerationCorpusCase'}}, page: {type: integer}, size: {type: integer}, total: {type: integer}, corpus_version: {type: integer}}}}}}
    ModerationCorpusCaseWritten: {description: Caso resultante y versión del corpus tras el cambio, content: {application/json: {schema: {type: object, required: [case, corpus_version], properties: {case: {$ref: '#/components/schemas/ModerationCorpusCase'}, corpus_version: {type: integer}}}}}}
    ModerationCorpusSuggestions: {description: Sugerencias del buscador, content: {application/json: {schema: {type: object, required: [cases, categories], properties: {cases: {type: array, maxItems: 10, items: {type: object, required: [id, case_ref, dataset, category, snippet], properties: {id: {type: string, format: uuid}, case_ref: {type: string}, dataset: {type: string, enum: [CALIBRATION, GOLDEN]}, category: {type: string}, snippet: {type: string, maxLength: 120}}}}, categories: {type: array, maxItems: 10, items: {type: string}}}}}}}
    ModerationCorpusCategories: {description: Categorías del corpus, content: {application/json: {schema: {type: object, required: [items], properties: {items: {type: array, items: {type: object, required: [category, severity, protected, calibration_cases, golden_cases], properties: {category: {type: string}, severity: {type: string, enum: [LOW, MEDIUM, HIGH]}, protected: {type: boolean}, calibration_cases: {type: integer}, golden_cases: {type: integer}}}}}}}}}
```

## Fragmento para `components.schemas:`

```yaml
    ModerationCorpusContextMessage:
      type: object
      required: [position, sender_id, text]
      properties:
        position: {type: integer, enum: [-2, -1, 1]}
        sender_id: {type: string, minLength: 1}
        text: {type: string, minLength: 1, maxLength: 512}
    ModerationCorpusCase:
      type: object
      required: [id, case_ref, dataset, candidate, context, category, expected_severity, expected_block, doubtful]
      properties:
        id: {type: string, format: uuid}
        case_ref: {type: string, description: 'c-001, g-001…; los casos nuevos los numera el servidor'}
        dataset: {type: string, enum: [CALIBRATION, GOLDEN]}
        candidate: {type: string, minLength: 1, maxLength: 4096}
        context: {type: array, maxItems: 3, items: {$ref: '#/components/schemas/ModerationCorpusContextMessage'}}
        category: {type: string}
        expected_severity: {type: string, enum: [LOW, MEDIUM, HIGH]}
        expected_block: {type: boolean, description: 'true si y solo si expected_severity no es LOW'}
        doubtful: {type: boolean}
        notes: {type: string}
    ModerationCorpusCaseInput:
      type: object
      required: [candidate, category, expected_severity, expected_block, reason]
      properties:
        candidate: {type: string, minLength: 1, maxLength: 4096}
        context: {type: array, maxItems: 3, items: {$ref: '#/components/schemas/ModerationCorpusContextMessage'}}
        category: {type: string}
        expected_severity: {type: string, enum: [LOW, MEDIUM, HIGH]}
        expected_block: {type: boolean}
        doubtful: {type: boolean}
        notes: {type: string}
        reason: {type: string, minLength: 1, maxLength: 500}
    ModerationCorpusCasePatch:
      type: object
      required: [reason]
      description: Solo cambian los campos enviados.
      properties:
        candidate: {type: string, minLength: 1, maxLength: 4096}
        context: {type: array, maxItems: 3, items: {$ref: '#/components/schemas/ModerationCorpusContextMessage'}}
        category: {type: string}
        expected_severity: {type: string, enum: [LOW, MEDIUM, HIGH]}
        expected_block: {type: boolean}
        doubtful: {type: boolean}
        notes: {type: string}
        reason: {type: string, minLength: 1, maxLength: 500}
```

## Decisiones de contrato que conviene confirmar

1. **Una sola `corpus_version` por escritura** (alta, edición y baja suben la versión en 1); el listado
   también la informa.
2. **`DELETE` con cuerpo** (`reason`). Es poco común pero válido; la alternativa es `reason` como query
   param. Se eligió el cuerpo para que el motivo no quede en logs de acceso.
3. **El `snippet` de las sugerencias** es parte del texto del caso (hasta 120 caracteres): es corpus
   sintético y solo lo ve el ADMIN, pero no debe loguearse.
