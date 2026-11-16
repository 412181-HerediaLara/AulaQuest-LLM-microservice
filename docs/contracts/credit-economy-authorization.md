# Autorización HTTP de Créditos por partidas

Las rutas propias de `credit-economy.openapi.json` se montan únicamente con
`llm.credits.http-enabled=true`. El valor ausente mantiene las rutas deshabilitadas.
Este incremento no habilita ese valor ni activa cohortes MANAGED.

Todas las rutas requieren identidad humana verificada por el Gateway, organización
seleccionada y ownership de cohorte registrado por Courses. Los comandos docentes
requieren además membresía vigente con escritura; la consulta docente exige lectura
y la consulta propia exige alumno activo. `GET /economy` y `GET /students/{student}`
aceptan también al ADMIN institucional (rol `ADMIN` afirmado por el Gateway) de la
organización dueña sin membresía en Courses: el ADMIN no se matricula en cada cohorte
y sin esta regla no tenía ninguna lectura V2 de la economía. Esa excepción no omite
organización, ownership ni el permiso efectivo `llm.budget.read`. Los IDs del alumno
de `/me` provienen de la identidad autenticada. Las credenciales se verifican por
ownership y nuevamente por estado/revisión dentro de la transacción económica.

El permiso general de presupuesto declarado con `RequirePermission` se conserva
como primera frontera del catálogo existente. Además, el guard exige modo ON y
evalúa la capacidad específica mediante el starter oficial y su PermissionSource.
Usa una caché efímera nueva por operación HTTP: `sensitive=true` por sí solo
no evita el TTL ordinario en la versión instalada del starter. No se modifica la
caché global ni se acepta un rol como sustituto de la capacidad específica.

## Dependencias de Identity, todavía sin alta por este cambio

Relevado el 2026-11-16: ninguna capacidad `llm.funding-*` figura en el catálogo de
`tpi-users` (develop `71e1ebf`) ni en `tpi-system-compose/registry/services.yml`
(develop `b4b7b5f`, entrada `llm-service`). Mientras no se publiquen ahí, toda ruta
que exija una de ellas responde 403 `credit_permission_denied` aunque
`llm.credits.http-enabled=true`. Las capacidades generales `llm.budget.read`,
`llm.budget.write`, `llm.budget-admin.write` y `llm.my-budget.read` sí existen.

| Operación | Permiso general existente | Capacidad efectiva adicional |
|---|---|---|
| Contribución ADMIN | `llm.budget-admin.write` | `llm.funding-admin.write` |
| Solicitar/cancelar aporte propio | `llm.budget.write` | `llm.funding.request` |
| Aprobar/rechazar | `llm.budget-admin.write` | `llm.funding.approve` |
| Límites | `llm.budget-admin.write` | `llm.funding-limits.write` |
| Congelar/reactivar/sustituir | `llm.budget-admin.write` | `llm.funding-backing.write` |
| Fuentes y economía institucional | `llm.budget.read` | `llm.funding-origin.read` |
| Consulta de límites | `llm.budget.read` | `llm.funding-origin.read` (lectura; no exige escritura) |
| Solicitudes propias | `llm.budget.read` | `llm.funding.request`, docente lector y ownership |
| Economía/alumnos para docente o ADMIN | `llm.budget.read` | El mismo código, fresco; docente activo en Courses o rol ADMIN de la organización |
| Checkpoint, readiness y activación MANAGED | `llm.budget-admin.write` | El mismo código, fresco, con rol ADMIN |
| Saldo/historial propio | `llm.my-budget.read` | El mismo código, fresco y alumno activo |

Estos nombres adicionales son dependencias propuestas del catálogo: no se modifica
el catálogo de Identity ni se conceden permisos localmente. Sin grants efectivos,
el guard rechaza. La matriz de rutas de tests registra la primera frontera existente;
los tests HTTP ejercitan adicionalmente el guard estricto y la revocación fresca.

No existe entrada M2M en esta vertical. Un principal de servicio se rechaza incluso
si aporta identidad delegada o roles. Su eventual audiencia, scopes, delegación y
contrato comercial requieren acuerdo independiente con los equipos responsables.

## Transición y errores

La contribución nueva modifica exclusivamente el componente institucional. El PUT
legacy conserva su contrato y su conflicto `economic_contract_upgrade_required`.
Los comandos que requieren MANAGED verifican el checkpoint y la referencia de
transición frontend dentro del adaptador económico.

Desde la PR #497 existe la activación administrativa, que reemplaza lo dicho en
ADR-031 ("este incremento no incorpora un comando de activación"). Se monta solo con
`llm.credits.http-enabled=true` **y** `llm.credits.managed-activation-enabled=true`
(`ManagedCreditController`):

| Paso | Ruta | Efecto |
|---|---|---|
| Checkpoint | `POST …/economy/checkpoint {reference}` | Crea la fila TRACKING inmutable y una fuente `LEGACY_UNKNOWN` aprobada y activa por el total V1 vigente. Exige la proyección de organización de la cohorte; repetir la misma referencia es replay. |
| Precondiciones | `GET …/economy/activation` | `{mode, version, reconciled, backed, drained, configured}`. `drained` exige que ninguna cuenta tenga reserva; `configured` exige cohorte no excluida (`llm.credits.managed-activation.excluded-cohorts`), en ENFORCE, Tutor habilitado y protección de saldo. |
| Activación | `POST …/economy/activation` con `Idempotency-Key` y `{checkpoint_reference, transition_reference, compatibility_reference, reason, version}` | Toma el lock de cohorte de las reservas, revalida las precondiciones, pasa a MANAGED y exige `credit_facts_match`. Un rechazo responde 409 `credit_state_conflict`. |

Las solicitudes de aporte docente exigen la cohorte en MANAGED; la configuración de
límites solo exige el checkpoint.

Errores del checkpoint (desde `credit-economy.openapi.json` 0.8.0). Las precondiciones
de `llm.credit_import_cohort` se verifican en la misma transacción antes de llamarla:

| Caso | Respuesta |
|---|---|
| Misma referencia ya registrada | 200, replay sin escribir de nuevo |
| La cohorte ya tiene checkpoint con otra referencia u otra organización | 409 `credit_checkpoint_conflict` |
| LLM todavía no tiene la proyección cohorte→organización de Cursos | 409 `credit_checkpoint_organization_unverified` (reintentar cuando Cursos la publique) |
| Carrera detectada por la base (SQLSTATE 23514) | 409 `credit_state_conflict` |
| Cualquier otra violación de integridad | 500 `credit_internal_error` |

### Protección fail-closed de MANAGED

La activación exige `configured=true`, que incluye que la cohorte esté en la lista ENFORCE
(`llm.gateway.economy.individual.activation.cohorts`). Pero esa lista es configuración y un
redeploy puede quitarla. Desde OpenAPI 4.86.0, `IndividualBudgetInvocation` lee el modo
persistido (`credit_economy_cohorts.mode`) siempre que la configuración no exija ENFORCE para
la cohorte:

- Recorridos RAG y de agente: en una cohorte MANAGED pasan siempre por la admisión, aunque no
  estén en `llm.gateway.economy.multidomain.flows`; en V1 siguen dependiendo de esa lista.
- MANAGED fuera de ENFORCE: Tutor, asistente y los recorridos RAG/agente se rechazan antes
  de llamar al proveedor con 503 `error=ai_pricing_unavailable`; métrica
  `llm.gateway.economy.managed.unenforced{reason=MANAGED}` y log WARN con la cohorte.
- Modo ilegible (base indisponible): 503 `dependency_unavailable`, `reason=UNKNOWN`.
- TRACKING o sin checkpoint: comportamiento V1 sin cambios.
- `GET …/economy/activation` con `mode=MANAGED` y `configured=false` es la señal operativa;
  se corrige restituyendo la configuración ENFORCE, no se reabre el despacho sin débito.

## Retenciones EXPOSED (rutas V1 de `llm-service.openapi.yaml`)

Las dos rutas exigen identidad humana, el permiso efectivo `llm.budget-admin.write` (rol
legacy `ADMIN`) y la organización afirmada por el Gateway; ningún principal de servicio las
usa. No dependen de `llm.credits.http-enabled`.

| Operación | Ruta | Aislamiento |
|---|---|---|
| Listar retenciones (4.86.0) | `GET /api/llm/courses/{c}/ai-budget/exposures?limit=1..200` | Filtra por la organización dueña de la cuenta: otra organización ve `total=0`; sin organización, 404 |
| Resolver como pérdida institucional (4.72.0) | `POST /api/llm/courses/{c}/ai-budget/exposures/{operation_id}/resolutions` + `Idempotency-Key` | Otra cohorte u organización, 404 |

La lista devuelve `operation_id` y `expected_generation` (lo que pide la resolución),
`held_credits` (lo que liberaría), `resolvable` y `blocked_by` con los mismos motivos que los 409
de la resolución (`IN_FLIGHT`, `USAGE_KNOWN`, `NOT_EXPOSED`). Es una lectura sin locks.

Las respuestas nuevas no contienen máscaras, fingerprints, referencias Vault,
revisiones de credencial ni evidencia privada. Los errores propios son ProblemDetail
correlacionados: solicitud inválida (400), falta de permiso (403), recurso ajeno o
inexistente (404), estado/versión/capacidad incompatible (409), o dependencia de
permisos/persistencia indisponible (503). Las identidades y claves de replay se
mantienen en los puertos transaccionales existentes.

El cupo y el protocolo comercial de Mercado (B7/B8) se describen en
`docs/contracts/equipos/creditos-b8-*.md` y en el contrato candidato de Mercado; este
documento solo cubre la autorización de las rutas humanas.
