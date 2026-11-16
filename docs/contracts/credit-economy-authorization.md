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

Las respuestas nuevas no contienen máscaras, fingerprints, referencias Vault,
revisiones de credencial ni evidencia privada. Los errores propios son ProblemDetail
correlacionados: solicitud inválida (400), falta de permiso (403), recurso ajeno o
inexistente (404), estado/versión/capacidad incompatible (409), o dependencia de
permisos/persistencia indisponible (503). Las identidades y claves de replay se
mantienen en los puertos transaccionales existentes.

El cupo y el protocolo comercial de Mercado (B7/B8) se describen en
`docs/contracts/equipos/creditos-b8-*.md` y en el contrato candidato de Mercado; este
documento solo cubre la autorización de las rutas humanas.
