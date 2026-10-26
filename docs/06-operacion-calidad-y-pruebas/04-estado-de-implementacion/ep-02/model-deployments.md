# Catálogo de deployments y candidatos de modelo

> Estado: 🟢 vigente para el catálogo y la administración implementados en `develop`.

## Catálogo de providers y deployments

`GET /api/llm/admin/model-adapters` no devuelve una lista hardcodeada. `ModelDeploymentController`
consulta `ProviderRegistry.descriptors()` y adjunta los deployments habilitados de cada provider.
Por eso el resultado refleja los adapters instalados y sus capacidades sin generar identificadores
efímeros. `GET /api/llm/courses/{courseId}/model-deployments` lista los deployments habilitados
para el curso después de la autorización docente.

El deployment persistido contiene la relación entre provider, modelo y credencial. La configuración
de una función no duplica esos datos: `function_model_config` conserva el principal mediante
`model_deployment_id`.

## Asignación y cadena de TUTOR

La asignación simple se consulta o reemplaza con:

- `GET /api/llm/model-assignments/{function}`
- `PUT /api/llm/model-assignments/{function}`

Para TUTOR, la cadena completa se administra con:

- `GET /api/llm/model-assignments/TUTOR/candidates`
- `PUT /api/llm/model-assignments/TUTOR/candidates`

La actualización es transaccional y tiene un principal más cero, uno o dos respaldos. Los respaldos
usan prioridades contiguas `1` y `2`; el principal siempre tiene prioridad `0`. La persistencia es
`llm.function_model_config` para el principal y `llm.function_model_backups` para los respaldos.
El cambio rige en la siguiente operación, sin restart, porque el selector carga la cadena al inicio
de cada invocación.

Al guardar, `ModelAssignmentService` exige deployments únicos, habilitados, con credencial activa
y provider instalado. También exige credenciales distintas entre principal y respaldos (ADR-027:
proveedor = credencial). El breaker es por credencial (HU 10086), así que dos cuentas del mismo
provider son candidatos independientes ante un límite de capacidad por cuenta; ante una caída
general del provider, el respaldo útil es otro provider. El mensaje de error de esa validación
todavía dice «providers distintos», pero lo que compara es la credencial.
Inmediatamente antes de invocar, `CandidateEligibilityService` vuelve a comprobar el estado vivo
del deployment, la credencial y el provider; un candidato que dejó de ser elegible se omite.

Solo TUTOR expone y usa esta cadena. EVALUATOR conserva una asignación única conforme a D-88;
no se habilita un endpoint equivalente ni se reutilizan respaldos de TUTOR.

## Límites y seguridad administrativa

Las rutas de asignación requieren la identidad de servicio administrativa y el scope configurado
`llm.model-assignment.manage`; los `PUT` requieren `Idempotency-Key`. Los endpoints no exponen
material de credenciales. La operación y los límites de routing se detallan en el
[runbook](runbook-ai-gateway.md).

## Antecedente corregido

La descripción histórica de `listAdapters` como una lista Java fija con UUID nuevo por request ya
no representa el código actual. Se corrigió en este documento porque es una superficie vigente; no
se reescriben las fotos históricas que el repositorio conserva como tales.
