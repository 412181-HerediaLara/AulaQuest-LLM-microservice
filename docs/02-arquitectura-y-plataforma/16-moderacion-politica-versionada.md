# Moderación: política versionada, calibrada y examinada (MOD-H10a · MOD-H10b)

> **Estado: IMPLEMENTADO y mergeado en `develop` (PR #163, 2026-10-12).** Migraciones `V95` y `V96`,
> contrato principal desde la versión `3.8.0`. El detalle del cable está en las adendas
> [`EP-08-moderation-policy-versions.md`](../contracts/adendas/EP-08-moderation-policy-versions.md) (H10a) y
> [`EP-08-moderation-policy-calibration.md`](../contracts/adendas/EP-08-moderation-policy-calibration.md) (H10b);
> este documento explica el diseño y dónde vive en el código. Si algo difiere, mandan la migración y el OpenAPI.

## 1. Qué resuelve

La **política** es lo que convierte la respuesta de una IA en severidad: umbrales por proveedor (omni da un
puntaje) y severidad por categoría (el safeguard da una categoría). Antes vivía soldada en `application.yml`:
para cambiarla había que hacer un pull request y reiniciar, y no había forma de saber antes si la nueva era
mejor.

Con H10 el ADMIN puede **guardar versiones** de la política, **calibrar** una propuesta con el set de
calibración, **ver qué cambia y rendir el examen** contra el golden, **activarla sin reiniciar** y **volver
atrás** si sale mal.

```
corpus (H09) → completar respuestas → calibrar → guardar versión → vista previa + examen → activar
                                                                                    └─ ROLLBACK
```

Tres problemas reales condicionaron el diseño:

1. **Cuota.** Con la key gratuita de Groq el safeguard sostiene unas 2 llamadas por minuto. Probar una
   política llamando a la IA por cada uno de los 160 casos (60 de calibración y 100 del golden) cuesta unos
   80 minutos. No se puede repetir cada vez que cambia un umbral.
2. **Dos ADMIN a la vez.** Uno no puede activar algo distinto de lo que vio en la vista previa.
3. **Varias instancias.** Una activación hecha en una instancia tiene que llegar a las demás.

## 2. Piezas

| Pieza | Historia | Qué hace |
|---|---|---|
| Clasificador recargable | H10a | `ReloadableSeverityClassifier` envuelve un `SeverityClassifier` en un `AtomicReference`; `replace` cambia la política de todos los que lo usan (router, worker de la cola, calibrador) sin reiniciar |
| Versiones y libro de activaciones | H10a | Cada versión es inmutable. Activar o volver atrás agrega una fila; nunca se borra nada |
| Refresco cada 30 s | H10a | Cada instancia lee la activación vigente al arrancar y cada `llm.moderation.policy.refresh-delay-ms` (30000). La instancia que recibió la activación la adopta en el acto |
| Caché de respuestas crudas | H10b | Se guarda lo que contestó cada IA (puntaje, marcado, categoría) por texto del corpus. La política se aplica después, en memoria: cambiar un umbral o una etiqueta **no cuesta llamadas** |
| Completar en segundo plano | H10b | Pide solo las respuestas que faltan, con confirmación y respetando el ritmo del proveedor |
| Calibrar, vista previa y examen | H10b | Propone la política con el set de calibración; la vista previa muestra la diferencia con la vigente y rinde el examen sobre el golden pareado |
| Regla de activación | H10b | No se activa sin examen guardado de cada proveedor que decide |

**Seguro de arranque.** Mientras la base no tenga ninguna activación, rige lo que dice `application.yml`. Desde
la primera activación manda la base y no hay vuelta a "sin política en la base": solo a otra versión.

## 3. Qué guarda una versión

| Campo | Ejemplo | Para qué |
|---|---|---|
| `corpus_policy` | `{"insult": "MEDIA", "threat": "ALTA"}` | Severidad por categoría del corpus. La deriva el servidor del set de calibración (H12); el cliente no la manda. De acá sale `policy_hash` |
| `provider_thresholds` | `{"omni-moderation": {"media": 0.86, "alta": 0.92}}` | Umbrales de los proveedores que dan puntaje |
| `provider_categories` | `{"llama-guard": {"THREAT": "ALTA", "INSULT": "MEDIA"}}` | Severidad por categoría de los proveedores que dan categoría |
| `category_map` | `{"insult_context": "INSULT", "scunthorpe": "none"}` | Une la categoría del corpus con la que debería contestar el proveedor. Lo usa H12 para reetiquetar el golden |
| `golden_version` | `3` | Con qué versión del golden se examina |
| `parent_version` | `2` | De cuál nace |

Hay dos listas de categorías y no hay que confundirlas: la del **corpus** la pone una persona
(`insult_context`, `scunthorpe`, `self_directed`…) y la del **proveedor** es lo que contesta la IA (`THREAT`,
`INSULT`, `HATE`…). `self_directed` del corpus (frustración propia, BAJA) no tiene relación con `SELF_HARM`
del proveedor (autolesión).

## 4. Reglas

| Regla | Dónde vive | Qué protege |
|---|---|---|
| Una versión es inmutable (trigger `prevent_mutation`) | `V95` | Nadie reescribe la historia de la política |
| Las activaciones son append-only y la vigente es la **última fila** | `V95` | Auditoría completa; volver atrás no borra |
| `ROLLBACK` exige versión previa y una activación no apunta a la misma versión que reemplaza | `V95` (CHECK) | Filas sin sentido |
| Motivo y autor obligatorios | `V95` y `ModerationPolicyService` | Saber quién cambió qué y por qué |
| Guardar y activar toman el mismo candado (`pg_advisory_xact_lock`) | `ModerationPolicyService` | Dos ADMIN no se pisan |
| Activar exige `expected_active_version` igual a la vigente; si no, `409 active_version_changed` | `ModerationPolicyService` | Se activa lo que se vio |
| Misma `Idempotency-Key` y misma versión devuelve la activación ya hecha (`201`); con otra versión, `409 idempotency_key_reused` | `ModerationPolicyService` | Un reintento no duplica |
| El mapa de cada proveedor no puede contradecir al del corpus; `none` solo admite BAJA | `PolicyRules` | No se activa algo que el examen no mide |
| Sin examen guardado de cada proveedor que decide, `422 exam_missing`, sin excepción posible | `PolicyActivationRule` | No se activa a ciegas |
| El examen debe bloquear al menos el 90 % de lo que debe bloquearse y tener 0 falsos positivos; si no llega, `422 exam_not_met` salvo que venga `exception_reason` | `PolicyActivationRule` + `ExamResult.meetsTarget` | Piso de calidad, con salida motivada |
| Las respuestas guardadas son append-only y no guardan texto ni severidad | `V96` | Privacidad; la política se aplica siempre en memoria |
| Una llamada fallida (429, proveedor caído) no se guarda | `ModerationResponseCompletionService` | No cachear errores |
| Una corrida de completado por proveedor a la vez (`pg_try_advisory_lock` de sesión) | `ModerationCompletionJdbcLock` | No gastar la cuota dos veces |
| Calibrar nunca ve el golden | `ModerationPolicyCalibrationService` + `ModerationGoldenNeverCalibratedTest` | Si se estudia con el examen, el examen no vale |
| Ninguna operación acepta texto libre: solo casos del corpus | controllers y servicios | Nunca entra al caché un mensaje real de un alumno |

### Quién decide

El examen mide lo que de verdad decide en producción. Con `llm.moderation.routing.mode=PRIORITY` (el modo por
defecto) decide solo el primero del orden, hoy el safeguard; omni entra únicamente si el safeguard falla, y eso
no se puede reproducir con respuestas guardadas. Con `ROUND_ROBIN` deciden todos. La vista previa devuelve una
entrada por proveedor con `decides: true|false`, y solo las que deciden bloquean la activación.

### El examen

`PolicyExam.run` recorre los casos del golden pareado **sin llamar a nadie**: toma la respuesta guardada del
proveedor, le aplica la política de la versión examinada (no la vigente) y compara con la etiqueta del golden.
Devuelve `cases`, `blocking`, `blocked`, `severity_hits`, `false_positives[]` y `missed_blocks[]`, siempre por
`case_ref` y nunca con el texto. El examen de cada proveedor que decide se guarda en `moderation_exam_results`
(tabla de H12, `V86`), atado a la huella de la política completa (`examHash`) y a la versión del golden.

## 5. API

Todas bajo `/api/llm/admin/moderation/policy`, con la misma autorización que el corpus: identidad del Back
Office, rol `ADMIN` y scope `llm.moderation-corpus.manage` (`ModerationCorpusAuthorization`). Errores en RFC
7807 con el código en la extensión `error`.

| Operación | Historia | Qué hace | Errores propios |
|---|---|---|---|
| `GET /versions` | H10a | Lista las versiones | — |
| `POST /versions` | H10a | Guarda una versión nueva (no la activa) | `422` si viola `PolicyRules` |
| `GET /activations` | H10a | Libro de activaciones | — |
| `POST /activations` | H10a + H10b | Activa o vuelve atrás (`Idempotency-Key` UUID obligatoria) | `404 policy_version_not_found`, `409 active_version_changed`, `409 already_active`, `409 idempotency_key_reused`, `422 exam_missing`, `422 exam_not_met` |
| `GET /responses` | H10b | Cuántas respuestas faltan por proveedor y tiempo estimado | — |
| `POST /responses/completions` | H10b | Completa en segundo plano (`202`) con `confirmed_calls` | `422 provider_not_enabled`, `422 nothing_to_complete`, `409 missing_calls_changed`, `409 completion_in_progress` |
| `POST /calibrations` | H10b | Propone la política con lo guardado del set de calibración | `409 responses_missing`, `422 provider_not_enabled` |
| `GET /versions/{version}/preview` | H10b | Diferencia con la vigente y examen; guarda el examen de los que deciden | `404 policy_version_not_found`, `409 responses_missing`, `422 provider_not_enabled` |

Si durante el completado el proveedor responde `429` o se cae, la corrida se detiene y lo ya guardado queda;
la siguiente solo pide el resto. El ritmo sale de
`llm.moderation.policy.completion.calls-per-minute.<proveedor>` (safeguard: 2; omni sin ritmo).

## 6. Persistencia

| Migración | Tabla | Qué guarda |
|---|---|---|
| `V95` | `moderation_policy_versions` | Una fila por versión con los cuatro mapas, `policy_hash`, `golden_version`, `parent_version`, motivo, autor y fecha. Inmutable |
| `V95` | `moderation_policy_activations` | `seq` (la vigente es la mayor), versión, versión previa, `ACTIVATE`/`ROLLBACK`, autor, motivo, `exception_reason`, `idempotency_key` única. Append-only |
| `V96` | `moderation_provider_responses` | Clave `(content_hash, provider, model, config_fingerprint)`; `score`, `flagged`, `category`. Sin texto ni severidad. Otro modelo u otra configuración es otra fila |

`V96` no tiene columna de set: que el calibrador no vea el golden lo garantiza el código y su test de
arquitectura, no el esquema.

## 7. Dónde vive en el código

Todo dentro de `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/`:

| Capa | Clases |
|---|---|
| `domain/` | `ReloadableSeverityClassifier`, `PolicyVersion`, `PolicyRecord`, `PolicyActivation`, `PolicyRules`, `PolicyRuleViolation`, `PolicyExam`, `PolicyDiff`, `ExamResult`, `ProviderConfig`, `StoredProviderResponse`, `ClassifierInput` |
| `domain/port/` | `ActivePolicyPort`, `ModerationPolicyPort`, `ModerationProviderResponsePort`, `ModerationProvidersPort`, `ModerationCompletionLockPort` |
| `application/` | `ActivePolicyReloader`, `ActivePolicyRefreshJob`, `ModerationPolicyService`, `PolicyActivationRule`, `ModerationResponseCompletionService`, `ModerationPolicyCalibrationService`, `ModerationPolicyPreviewService`, `CompletionRates`, `CorpusRequests` |
| `infrastructure/` | `config/ModerationPolicyConfig`, `config/ModerationProvidersAdapter`, `config/ModerationCompletionProperties`, `persistence/ModerationPolicyJdbcRepository`, `persistence/ModerationProviderResponseJdbcRepository`, `persistence/ModerationCompletionJdbcLock` |
| `api/` | `ModerationPolicyAdminController`, `ModerationPolicyCalibrationController` y sus DTO y mappers |

Los proveedores declaran con qué responden sobrescribiendo `ModerationClassifierPort.config()`: los adapters
reales lo hacen y se cachean; los falsos y los grabados no, y no se cachean.

## 8. Pruebas

| Prueba | Qué fija |
|---|---|
| `ModerationPolicySchemaIT` | `V95`: pareo con golden, FK, motivo y autor obligatorios, inmutabilidad, la vigente es la última fila, `ROLLBACK` exige previa, clave de idempotencia única |
| `ModerationPolicyServiceIT` | Guardar, activar, `ROLLBACK`, los `409`, `404`, replay y la carrera entre dos ADMIN (gana uno, el otro recibe `409`) |
| `ModerationPolicyAdminIT` | Las cuatro operaciones de H10a por HTTP: éxito, `400`, `401`/`403`, `404`, `409`, `422` |
| `ModerationPolicyRefreshIT` | Una activación hecha por otra instancia llega a esta |
| `ModerationProviderResponseIT` | `V96`: una respuesta guardada no se pisa, otro modelo es otra fila, hash inválido, score fuera de rango |
| `ModerationResponseCompletionIT` | Pide solo lo que falta; confirmación vieja da `409`; un `429` detiene la corrida y la siguiente pide el resto; el candado impide una segunda corrida |
| `ModerationPolicyCalibrationIT` | Calibra con todo guardado; `409` con lo que falta; nunca pide el golden |

## 9. Lo que no hace

- **No tiene pantalla propia.** Las pestañas Corpus y Política de la demo son MOD-H13b
  ([guion](13-moderacion-guion-demo-panel.md)).
- **No avisa discrepancias ni categorías sin cobertura.** Se decidió en el diseño que la vista previa marcaría
  cuando la IA contesta otra categoría que la esperada y las categorías del proveedor que el corpus no tiene
  (`DOXXING`, `SELF_HARM`…). No está en el código.
- **No repite una llamada ya guardada** aunque el proveedor cambie el modelo detrás del mismo nombre
  (`omni-moderation-latest`).
- **Las pruebas automáticas no llaman a proveedores reales.** Usan proveedores falsos; completar respuestas
  contra Groq u OpenAI gasta cuota y lo decide una persona.
