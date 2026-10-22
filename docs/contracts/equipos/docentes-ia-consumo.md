# Configuración docente y consumo por cohorte — integración frontend

2026-10-21. Base develop e19701b753ea31c61f383f4e1170e5ba7695edb6.
Antes del gate final se incorpora develop 1fd46cb7baea81474d45a743e7b6f138231de6df
(#260, generador), sin solapamientos ni modificaciones propias a ese incremento.
[OpenAPI 4.4.0](../llm-service.openapi.yaml) es el contrato ejecutable.
Todas las rutas llevan prefijo **/api/llm**, exclusivamente por API Gateway.
No se acredita despliegue ni E2E real desde pruebas locales.

> **Actualización 2026-10-21 (OpenAPI 4.7.0):** la key personal ya no se asigna a funciones del curso.
> Se activa con `GET`/`PUT`/`DELETE /courses/{id}/personal-keys[/{generator|tutor}]`, solo para el generador
> del docente y el tutor de los alumnos. `model-deployments` ya no lista modelos USER, las escrituras de
> `model-assignments` son solo de ADMIN y `ai-setup` responde 422. Los pasos 4 y 5 de abajo quedan para un ADMIN
> con keys del sistema. Detalle en el [Diseño §16](../../02-arquitectura-y-plataforma/14-api-keys-vault-y-modelos-por-curso.md#16-la-key-personal-del-docente-solo-para-su-generador-y-el-tutor-2026-10-21).

## Existente, corregido y nuevo

| Pantalla/acción | Método y ruta bajo /api/llm | Permiso | Cambio frontend |
|---|---|---|---|
| Mis claves | GET/POST /me/provider-credentials; PATCH /{id}; PUT /{id}/secret; DELETE /{id} | Docente dueño de USER | Ya existe, no recrear |
| Probar conexión | POST /me/provider-credentials/connection-test o /{id}/connection-test | Docente dueño; límite por usuario | Ya existe, verifica conexión/discovery, no inferencia financiera |
| Registrar modelo | POST /me/provider-credentials/{id}/models | Dueño; modelo descubierto/permitido | Ya existe |
| Modelos de cohorte | GET /courses/{id}/model-deployments | ADMIN o docente activo | Usar kind, credential_id, credential_scope, mine existentes |
| Principal/respaldos | GET /courses/{id}/model-assignments; PUT /courses/{id}/model-assignments/tutor | ADMIN o docente; can_write para mutar | Ya existe; presentar errores de prioridad |
| Bolsa/reparto | GET /courses/{id}/ai-budget; GET /students; PUT /students/{student}; POST /students/bulk | ADMIN o docente; can_write para mutar | Corregida identidad humana, sin fingir servicio |
| Resumen docente | GET /courses/{id}/ai-consumption | ADMIN o docente activo de esa cohorte | **NUEVO**, integrar vista/filtros |
| Dominios docentes | GET /courses/{id}/ai-consumption/domains | Igual | **NUEVO**, integrar agrupación |
| Evolución docente | GET /courses/{id}/ai-consumption/timeseries | Igual | **NUEVO**, integrar gráfico UTC |

Las seis pantallas y ocho operaciones administrativas acordadas con Back Office permanecen intactas.
La conformidad anterior de Lucho no comprende estas tres rutas nuevas; falta integración/aceptación FE.
No se abren /admin/consumption a profesores ni S1 (/admin/gateway/usage/calls), C1, Kafka o reporte por key.
No se modifica el frontend en este repositorio.

## Recorrido docente existente

1. Profesor autenticado por Gateway; Courses confirma membresía activa y escritura.
2. POST /me/provider-credentials. Ejemplo **solo fake de tests**:

   ```json
   {"provider_key":"fake","display_name":"Mi key sintética","configuration":{},"secrets":{}}
   ```

   En integración usar campos del proveedor real según contrato, sin publicar secretos.
   La respuesta incluye id; la key pertenece al docente (USER), no se devuelve el secreto.
3. POST /me/provider-credentials/{id}/connection-test. Luego POST /{id}/models:

   ```json
   {"model_id":"fake-tutor-valid"}
   ```

4. GET /courses/{id}/model-deployments: opciones GLOBAL activas, COURSE de la cohorte y USER propias.
   Una key USER ajena no puede asignarse. No existe selección libre del alumno desde el chat.
5. PUT /courses/{id}/model-assignments/tutor:

   ```json
   {
     "principal_model_deployment_id":"10000000-0000-4000-8000-000000000001",
     "backups":[
       {"model_deployment_id":"10000000-0000-4000-8000-000000000002","priority":1},
       {"model_deployment_id":"10000000-0000-4000-8000-000000000003","priority":2}
     ]
   }
   ```

   UUID ilustrativos: sustituir por deployments existentes. Hasta dos respaldos y credenciales distintas.
   Prioridades distintas de 1 a 2; rango inválido/elemento null responde 400, duplicados 422.
   Una cadena válida conserva el orden; rechazo no modifica su persistencia.
6. GET /courses/{id}/model-assignments devuelve items por función con principal_model_deployment_id, backups, source, activation_state,
   assigned_by_user_id y assigned_at. Cruzar IDs con catálogo para mostrar modelo/proveedor.
7. Tutor usa esa cadena de cohorte y su failover elegible; sin override hereda global.

Rotación/baja conservan controles existentes de uso y ownership. Esta entrega no cambia Vault,
retries, breaker, máximo de candidatos ni autorización de test-model ADMIN.

Bolsa/reparto reutilizan los [ejemplos JSON versionados](../examples/consumo-ia/README.md):
[GET bolsa](../examples/consumo-ia/course-budget.json),
[GET alumnos](../examples/consumo-ia/course-students-budget.json),
[PUT asignación](../examples/consumo-ia/student-assign-request.json) y su
[respuesta](../examples/consumo-ia/student-assign-response.json),
[POST reparto](../examples/consumo-ia/bulk-assign-request.json).
PUT es asignación absoluta, no recarga; POST top-ups es el incremento financiero separado.
El orden persistido de respaldos sigue normalizado a ordinales 1..N como antes; no se conserva
un hueco artificial si se envía un único respaldo con priority=2.

## Contrato nuevo de reportes

ADMIN humano consulta cualquier cohorte. Profesor activo solo las propias, verificado con Courses,
independientemente del dueño GLOBAL/COURSE/USER de las keys. can_write no es necesario para lectura.
Se conserva M2M confiable/delegado anterior. UUID de URL no acredita permiso.
El cliente no fabrica X-User-* ni X-Service-*; el Gateway autentica y sanitiza.

Auditoría antes de leer: consumption.course.summary.queried, consumption.course.domains.queried
y consumption.course.timeseries.queried. Las lecturas de bolsa/asignaciones registran
consumption.course-budget.queried y consumption.allocations.queried. Se guardan actor,
correlación y filtros, no prompts/resultados. Courses o auditoría no disponibles: 503 sin datos.
Los agregados no exponen IDs de alumnos ni dependen del flag de vista global ADMIN por usuario.

| Parámetro común | Regla |
|---|---|
| course_cohort_id | UUID obligatorio en ruta |
| from/to | Fechas ISO inclusivas UTC, años 2000–2100; to=hoy y from=primer día del mes de to por defecto |
| include_non_ai | false por defecto; true agrega snapshot false. UNKNOWN/SQL NULL no equivale a false |
| provider | Protocolo opcional normalizado a minúsculas, 1–64 caracteres alfanuméricos, punto, guion o guion bajo |
| domain | Enum ConsumptionDomain opcional |
| granularity | Obligatorio solo en timeseries: day/week/month |

Máximo 366 días inclusivos para todas las consultas. Sin paginación de intentos/usuarios:
proveedores/dominios agrupados y hasta 366 puntos diarios. Cohorte y fechas filtran **antes** del GROUP BY.
No se suman filas sin cohorte ni de otra cohorte. Incluye intentos fallidos con costo y failover.

### Ejemplos sintéticos de respuesta

GET /courses/{id}/ai-consumption?from=2026-10-01&to=2026-10-03

```json
{
  "course_cohort_id":"20000000-0000-4000-8000-000000000001",
  "period":{"from":"2026-10-01","to":"2026-10-03"},
  "include_non_ai":false,"estimated":true,
  "calls":3,"tokens_in":350,"tokens_out":50,"cost_usd":"0.3000",
  "providers":[{"provider":"fake","calls":3,"tokens_in":350,"tokens_out":50,"cost_usd":"0.3000"}]
}
```

GET /courses/{id}/ai-consumption/domains?from=2026-10-01&to=2026-10-03&domain=rag

```json
{
  "period":{"from":"2026-10-01","to":"2026-10-03"},
  "include_non_ai":false,"estimated":true,
  "items":[{"domain":"rag","calls":1,"tokens_in":200,"tokens_out":30,
    "cost_usd":"0.2000","avg_cost_per_call_usd":"0.2000","errors":0,"error_rate_pct":"0.00"}]
}
```

GET /courses/{id}/ai-consumption/timeseries?from=2026-10-02&to=2026-10-02&granularity=day&domain=rag

```json
{
  "granularity":"day","timezone":"UTC","domain":"rag",
  "period":{"from":"2026-10-02","to":"2026-10-02"},
  "include_non_ai":false,"estimated":true,
  "points":[{"period_start":"2026-10-02","period_end":"2026-10-02",
    "calls":1,"tokens_in":200,"tokens_out":30,"cost_usd":"0.2000","is_partial":false}]
}
```

is_partial es true para período actual/futuro. Semana ISO y mes calendario tienen límites completos
del bucket aunque solo se suman filas del rango pedido. Sin datos: resumen con ceros y providers [];
domains items []; serie completa con períodos sin llamadas, nunca datos simulados.

calls cuenta hechos físicos, no operaciones lógicas. Tokens parciales suman lo conocido;
cost_usd es subtotal conocido, incluye estimaciones persistidas y NO reemplaza costos NULL en BD.
Un subtotal "0.0000" con estimated=true no acredita gratuidad ni costo completo. No se agrega
desglose público C1. provider es protocolo, no necesariamente vendedor comercial.
Sin fondos globales ni saldo individual. Bolsa/reparto conservan INFORMATIVE y las APIs financieras
separadas no cambian. Sin activación de cargos.

Errores ProblemDetail: 401 sin identidad; 403 alumno/docente ajeno; 422 UUID, rango o filtro inválido;
503 dependencia Courses, auditoría o BD. No presentar 503 como lista vacía.

## Pricing Qwen: pendiente operativo, no migración

Exacto: qwen/qwen3.8-27b, comercial Groq cuando el deployment apunta allí, protocolo openai-compatible.
El script [ai-model-price-verificados.sql](../../../scripts/sql/ai-model-price-verificados.sql) ya tiene
input 0.000800 / output 0.004000 USD/1000 tokens, vigencia 2026-10-03T00:00:00Z.
Equivale a USD 0.80 / 4.00 por millón, no por token.
[Fuente oficial del modelo](https://console.groq.com/docs/model/qwen/qwen3.8-27b) y
[catálogo](https://console.groq.com/docs/models), consultados 2026-10-21. Modelo Preview:
reconfirmar condiciones de la cuenta. No acredita aprobación del binding financiero interno.

SQL **solo lectura**, para operador autorizado de BD propia LLM:

```sql
SELECT id, provider_key, model_id, state
FROM llm.model_deployments WHERE model_id = 'qwen/qwen3.8-27b';

SELECT id, provider, model, usd_per_1k_input, usd_per_1k_output, effective_from
FROM llm.ai_model_price
WHERE provider = 'openai-compatible' AND model = 'qwen/qwen3.8-27b'
  AND effective_from <= CURRENT_TIMESTAMP
ORDER BY effective_from DESC LIMIT 1;

SELECT provider, model, cost_quality, usage_quality, count(*) AS attempts,
       count(*) FILTER (WHERE cost_usd IS NULL) AS unknown_costs
FROM llm.ai_call_log WHERE model = 'qwen/qwen3.8-27b'
GROUP BY provider, model, cost_quality, usage_quality;
```

No imprimir configuration, prompts, keys o respuestas. Validar destino comercial en privado:
openai-compatible por sí solo no prueba Groq. Catálogo sin API de administración.
Si falta la fila, aprobar y cargar el script versionado mediante operación separada: no se ejecuta
en servidores desde este trabajo. ON CONFLICT no duplica ni sobrescribe una fila con igual vigencia.
No recalcula históricos; cache legacy hasta 60 s.

WARN PROVIDER_FALLBACK es cálculo legacy aproximado, no tarifa financiera elegible; MISSING no
acredita gratuidad. Durable usa snapshot específico o costo NULL si falta evidencia.
El WARN del contador legacy no prueba el snapshot persistido. ENFORCE exige además binding de
deployment, credencial, configuración/destino y cotas. Tener un precio no habilita cobros automáticamente.

## Preparación E2E y responsabilidades

- LLM: SHA candidato realmente desplegado, contrato presente y cadena Flyway compatible.
- Gateway/Infra: JWT, headers sanitizados, /api/llm encaminado, sin puerto público LLM.
- Courses: profesor propio/ajeno, alumno y cohortes sintéticas; lectura y can_write diferenciados.
- Para invocar Tutor, Courses debe informar ai_enabled=true para esa cohorte. UNKNOWN no autoriza
  gasto; no sortear el guard con un bypass de demo. Las consultas históricas no requieren invocar IA.
- Picco/operador: Vault/key sintética o autorizada, discovery, dos credenciales distintas y destino verificado.
- Frontend: integrar tres rutas docentes, filtros UTC, estimated y errores; conservar pantallas existentes.
- Probar cadena principal/respaldo/reordenamiento; alumno no elige modelo.
- Comparar dos cohortes, GLOBAL/USER, vacío, parcial, precio ausente; auditoría y Courses caídos.
- Probar bolsa/reparto humano y M2M, docente de lectura no escribe, alumno/ajeno denegados.
- Registrar ruta, rol, cohorte sintética, HTTP, request-id, SHA y resultado esperado/real sin tokens secretos.

Pruebas locales PostgreSQL/Testcontainers y adapter fake no sustituyen esta E2E.

Los reportes no requieren activar cobros: preservar
LLM_GATEWAY_ECONOMY_INDIVIDUAL_MODE=OFF y LLM_GATEWAY_ECONOMY_CHARGING_ENABLED=false.
Registrar el valor efectivo de LLM_GATEWAY_ECONOMY_OBSERVATION_ENABLED (default false);
true elige la bitácora durable existente, no se habilita desde esta entrega.
Con persistencia legacy asíncrona esperar su cola antes de comparar cifras; el buffer local del Gateway
no es la fuente de estos reportes. LLM_CONSUMPTION_USER_VIEW_ENABLED no es requisito de agregados docentes.

## Taiga

Solo épica #170. Configuración docente es trabajo existente de Picco/Franco: no se recrea ni reasigna.
#9844 conserva pendientes F5/F7; estos reportes no los resuelven. No hay herramienta MCP de creación
expuesta. Fichas propuestas, **no tareas creadas**, responsable Francisco 855555:

| Entregable | US candidata, a confirmar antes de crear | Criterio |
|---|---|---|
| Reportes docentes por cohorte | #9844, sin confundir con F5/F7 | Tres rutas, SQL acotado, permisos/auditoría, NULL y negativos PostgreSQL, OpenAPI/handoff |
| Corregir las cuatro rutas de bolsa/reparto que aún exigen identidad de servicio | #10108, verificar que no duplique el alcance cerrado de #10115/#10116 | ADMIN/profesor humano, can_write, M2M, errores y auditoría |

No se reabre una US Done ni se fuerza el cambio bajo una tarea F5. Pruebas de prioridades/cadena
aportan evidencia para #10108 sin apropiarse de tareas de Picco. Estados propios requieren matriz
y aprobación de taiga-backlog. Ninguna tarea local se declara Closed antes del merge.

## Revisión de aceptación: regresiones locales y coordinación externa

Los escenarios negativos deben aislar la regla que verifican:

- En CourseBudgetControllerIT, solo el docente de la cohorte pierde can_write. El alumno
  destinatario conserva su membresía activa; un rechazo no puede atribuirse a que dejó de ser alumno.
  PUT individual y POST bulk deben rechazar antes de consultar la membresía del destinatario.
- En TeacherModelChainIT, el caso de prioridades repetidas usa principal y dos respaldos con
  tres credenciales distintas y comprueba el detalle del rechazo, además de la cadena persistida.
- Validación de regresión: los tests deben pasar con producción original y fallar al sustituir
  requireCourseMutation por requireCourseTeacher en cada escritura de presupuesto, o al quitar
  el guard de prioridades duplicadas. Las mutaciones se hacen solo en un worktree temporal.

### CI y versión del contrato

La ejecución de GitHub Actions 39668291573 del HEAD f1322b25 no inició por facturación/cupo
de la cuenta. No fue un rechazo del nombre de rama: feature/s03/... cumple el regex vigente.
La solución corresponde al administrador de GitHub Actions; no se relaja el workflow ni se
renombra la rama para resolver ese problema.

Orden de integración acordado para esta revisión: **#262 primero, conservando 4.4.0; #261
después**. Son incrementos separados. No se incorpora el contrato de discovery/recomendaciones
de #261 sin su implementación. Antes de integrar #261 en segundo lugar:

1. Confirmar cuál PR entró primero y actualizar las referencias de develop.
2. Simular la integración contra ese develop y conservar ambos cambios y changelogs.
3. Ajustar la versión y el changelog de #261 sobre el 4.4.0 publicado por #262; 4.5.0 es la
   siguiente versión aditiva propuesta. Revisar todas sus referencias documentales.
4. Ejecutar nuevamente el gate sobre el árbol final integrado.

### Evidencia externa que no sustituye el gate local

| Pendiente | Evidencia necesaria | Responsable |
|---|---|---|
| Aceptación de los tres GET docentes | Acuerdo del consumidor sobre DTO, filtros UTC, estimated y errores | Equipo frontend/Back Office |
| Check remoto efectivo | Resolver facturación/cupo y ejecutar el check sobre el HEAD candidato | Administrador de GitHub Actions |
| E2E desplegada | SHA de cada componente, roles/cohortes, headers sanitizados y resultados con request-id | LLM, Gateway/Infra, Courses y frontend |
| Pricing efectivo | Deployment, destino comercial, binding y tarifa vigente realmente cargada | Operador autorizado de LLM |
| Trazabilidad formal | CA/BDD/Done vigentes y asociación de tareas sin duplicaciones | Responsables de Taiga |

Estas evidencias siguen pendientes hasta que sus dueños las aporten. Corregir los tests no
acredita aceptación frontend, despliegue ni pricing operativo, y no habilita flags económicos.
