# US #4925 — Smoke y evidencia reproducible de failover

## Propósito y límite

La demostración determinista de A/B/C se ejecuta como prueba backend: no llama proveedores,
no requiere credenciales y no agrega un endpoint de demostración. `ScriptedModelInvocationPort`
programa éxitos, 429/5xx normalizados o fallos repetidos; el flujo bajo prueba es el selector
productivo, su política, sus límites y su auditoría. El perfil local `dev` conserva el proveedor
`fake` para un smoke manual de éxito directo.

## Matriz de evidencia

| Requisito | Evidencia existente | Evidencia agregada por #4925 |
|---|---|---|
| A responde; no backup | `ModelInvocationFailoverSelectorTest` | BDD `scenarioDirectSuccessUsesOnlyPrimaryAndRecordsOneAttempt` |
| A→B y A→B→C | `ModelInvocationFailoverSelectorTest` | BDD de uno y dos fallos con secuencia/auditoría |
| Agotamiento controlado | `ModelInvocationFailoverSelectorTest`, `ModelInvocationRoutingAuditTest` | BDD sin invocación duplicada y `EXHAUSTED` |
| EVALUATOR sin failover | `ModelInvocationEvaluatorSingleDeploymentTest` | BDD de fallo con un único double consumido |
| Límite/deadline | `TutorDeadlineCandidatesTest` | Reutilizado: reloj monotónico, sin espera real |
| Clasificación | normalización por adapter y `ModelInvocationFailoverSelectorTest` | BDD usa `CAPACITY_LIMITED`, `PROVIDER_FAILURE` y `TIMEOUT` |
| Breaker y recovery | `ModelInvocationRecoverySelectorTest` | Reutilizado: OPEN→HALF_OPEN→CLOSED/OPEN sin `sleep` |

## Escenarios controlados

Desde la raíz del repositorio, con Java 21 y Docker disponible (Testcontainers solo es necesario
para las clases `*IT`):

```powershell
.\mvnw.cmd -B -pl app -am "-Dsurefire.failIfNoSpecifiedTests=false" "-Dtest=Us4925FailoverBddTest" test
```

La clase deja explícitos los escenarios oficiales: A; A→B; A→B→C; agotamiento A/B/C; y
EVALUATOR de candidato único. Cada caso verifica el orden y la cantidad de invocaciones, el
candidato final o el error controlado y el `RoutingAuditEvent` único. El double se reinicia por
fixture: no hay estado compartido ni limpieza posterior.

Para completar la evidencia técnica relacionada sin repetir pruebas ya existentes:

```powershell
.\mvnw.cmd -B -pl app -am "-Dsurefire.failIfNoSpecifiedTests=false" "-Dtest=Us4925FailoverBddTest,ModelInvocationFailoverSelectorTest,ModelInvocationEvaluatorSingleDeploymentTest,ModelInvocationRoutingAuditTest,ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorDeadlineCandidatesTest,ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ModelInvocationRecoverySelectorTest" test
```

## Smoke local del backend

### Soporte de providers para demo local

Activar el perfil `local-demo` registra solamente en ese proceso los aliases `demo-a`,
`demo-b` y `demo-c`. Cada uno reutiliza el protocolo OpenAI-compatible y acepta
una credencial administrativa normal con `configuration.baseUrl`, `secrets.apiKey`
dummy y el modelo del fake HTTP externo. El `baseUrl` puede ser
`http://127.0.0.1:<puerto>`: el adapter permite HTTP exclusivamente contra
loopback; los demás destinos deben usar HTTPS.

Los tres aliases son providerKeys distintos, por lo que `ProviderBreakers` crea
un breaker por cada uno aunque apunten al mismo fake. Para acortar la demostración,
el perfil define `LLM_LOCAL_DEMO_GATEWAY_BREAKER_MIN_CALLS` (default `2`) y
`LLM_LOCAL_DEMO_GATEWAY_BREAKER_OPEN_WAIT_S` (default `5`). Fuera de `local-demo`, los defaults
productivos permanecen `LLM_GATEWAY_BREAKER_MIN_CALLS=5` y
`LLM_GATEWAY_BREAKER_OPEN_WAIT_S=30`.

El bootstrap posterior no requiere endpoints nuevos: las APIs administrativas ya
permiten crear las tres credenciales, sus deployments y configurar la cadena TUTOR
con `PUT /model-assignments/tutor/candidates`. Este soporte no crea el fake HTTP ni
implementa la UI local #4955.

1. Crear un `.env` local con valores propios para `SPRING_DATASOURCE_PASSWORD` y
   `LLM_CREDENTIALS_MASTER_KEY` (Base64 de 32 bytes). No usar ni registrar credenciales reales.
2. Levantar `docker compose -f compose.yaml up -d`. El compose usa perfil `dev` y proveedor
   `fake`; para acceder desde el host usar el overlay local que publica puertos, si existe en el
   entorno de la persona. No publicar el puerto de producción por esta guía.
3. Confirmar salud por la ruta de gestión local: `GET /actuator/health` en el puerto de gestión.
4. Ejecutar una interacción TUTOR a través de la ruta real
   `POST /api/llm/tutor/interactions`, con los headers de identidad M2M del Gateway,
   `Idempotency-Key`, `X-Request-Id` y `traceparent`, y un payload válido del contrato. Con la
   asignación fake por defecto se espera 2xx y una sola llamada de modelo.
5. Consultar, con la misma autorización administrativa, `GET /api/llm/admin/gateway/calls?limit=50`
   y `GET /api/llm/admin/gateway/usage`. Las métricas de routing se exponen en
   `/actuator/prometheus` como `llm_gateway_routing_*`.
6. En una base local, observar la traza durable con una consulta de solo lectura a
   `llm.audit_events`, filtrando `action = 'gateway.routing.completed'`; `details` contiene
   resultado, candidato final e intentos ordenados. La escritura durable es eventual y de mejor
   esfuerzo: consultar con polling acotado, no asumir que estará al retornar TUTOR. Reiniciar el
   stack elimina los registros en memoria de `/calls` y `/usage`; la auditoría permanece en PostgreSQL.

El backend local no expone un interruptor de fallos de propósito general. Para A→B, A→B→C,
agotamiento, breaker y recovery se usa la prueba controlada anterior: agregar un endpoint o una
configuración productiva de fallos solo para la demo cambiaría el contrato y queda fuera de #4925.

## Guion backend de demostración

1. Ejecutar el BDD y mostrar, en orden, A; A→B; A→B→C; y agotamiento.
2. Mostrar en el resultado del BDD el candidato final, el conteo exacto y el `RoutingAuditEvent`.
3. Ejecutar los tests de EVALUATOR, límite/clasificación, breaker y recovery indicados arriba.
4. En el smoke local, mostrar `/calls`, `/usage`, Prometheus y el evento durable de routing.
5. **Pendiente #4955:** la UI local externa debe representar esa secuencia; no forma parte de este
   repositorio ni de este smoke.

## Insumos para la UI local futura (#4955)

- Backend: perfil `dev`, ruta privada `/api/llm`; el servicio se alcanza por el API Gateway en
  integración o por el overlay local de puertos en un laboratorio.
- Superficies útiles: `POST /api/llm/tutor/interactions`,
  `GET /api/llm/admin/gateway/calls?limit=50`,
  `GET /api/llm/admin/gateway/usage` y `/actuator/prometheus` (gestión).
- Configuración observable, no controlable desde UI: `GET/PUT /api/llm/model-assignments/TUTOR/candidates`
  requiere autorización administrativa y `Idempotency-Key`; no inyecta fallos.
- Auditoría: `gateway.routing.completed` queda en `llm.audit_events`; no existe endpoint de lectura
  específico para routing. La UI no debe acceder a PostgreSQL.
- CORS solo está habilitado por el perfil `workbench` para las rutas privadas; los orígenes
  permitidos están definidos en `WorkbenchCorsConfiguration`. Un frontend externo con otro origen
  necesita coordinación explícita; no se amplió CORS aquí.
