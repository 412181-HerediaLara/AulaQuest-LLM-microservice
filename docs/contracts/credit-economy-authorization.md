# Autorización HTTP de Créditos por partidas

Las rutas propias de `credit-economy.openapi.json` se montan únicamente con
`llm.credits.http-enabled=true`. El valor ausente mantiene las rutas deshabilitadas.
Este incremento no habilita ese valor ni activa cohortes MANAGED.

Todas las rutas requieren identidad humana verificada por el Gateway, organización
seleccionada y ownership de cohorte registrado por Courses. Los comandos docentes
requieren además membresía vigente con escritura; la consulta docente exige lectura
y la consulta propia exige alumno activo. Los IDs del alumno de `/me` provienen de
la identidad autenticada. Las credenciales se verifican por ownership y nuevamente
por estado/revisión dentro de la transacción económica.

El permiso general de presupuesto declarado con `RequirePermission` se conserva
como primera frontera del catálogo existente. Además, el guard exige modo ON y
evalúa la capacidad específica mediante el starter oficial y su PermissionSource.
Usa una caché efímera nueva por operación HTTP: `sensitive=true` por sí solo
no evita el TTL ordinario en la versión instalada del starter. No se modifica la
caché global ni se acepta un rol como sustituto de la capacidad específica.

## Dependencias de Identity, todavía sin alta por este cambio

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
| Economía/alumnos para docente | `llm.budget.read` | El mismo código, fresco y con Courses |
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
transición frontend dentro del adaptador económico. No hay endpoint de activación.

Las respuestas nuevas no contienen máscaras, fingerprints, referencias Vault,
revisiones de credencial ni evidencia privada. Los errores propios son ProblemDetail
correlacionados: solicitud inválida (400), falta de permiso (403), recurso ajeno o
inexistente (404), estado/versión/capacidad incompatible (409), o dependencia de
permisos/persistencia indisponible (503). Las identidades y claves de replay se
mantienen en los puertos transaccionales existentes.

El cupo y el protocolo comercial de Mercado permanecen en su frontera interna B7/B8;
este contrato no agrega endpoints comerciales de servicio ni eventos externos.
