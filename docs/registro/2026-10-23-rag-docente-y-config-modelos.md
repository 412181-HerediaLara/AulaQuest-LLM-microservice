# RAG para el docente, precio del safeguard y modelo de AUTHORING (2026-10-23)

**Fecha:** 2026-10-23 · **Tareas:** T08, T09 y T12 de la tabla maestra de correcciones de
`llm-service` (T13 de la planilla, «Runs: refrescar la lista», va en el repo del frontend) ·
**Feature:** `fix/rag-docente-y-config-modelos` · **Contratos:** aditivo (OpenAPI 4.22.1 → 4.23.0) ·
**Migraciones:** ninguna

## 1. Motivo

La QA del 2026-10-23 (profesor 1, Inglés II, y admin 2) dejó tres hallazgos de esta tanda:

- **A2 (T12):** todo `/api/llm/rag/**` exigía el servicio confiable con scope `llm.rag.query`.
  El profesor con su sesión recibía `401` en `GET /rag/documents` y `GET /rag/jobs` aunque fuera
  docente del curso: la segunda guarda (`CourseAuthorization`) nunca llegaba a ejecutarse.
- **C3/M9 (T09):** `groq-moderation / openai/gpt-oss-safeguard-20b` no tenía fila en
  `llm.ai_model_price`. Cada llamada dejaba `event=ai_model_price_missing
  pricing_source=PROVIDER_FALLBACK` y el panel de consumo marcaba todo como `estimated: true`.
- **A1/A8 (T08):** la función `authoring` no tiene modelo asignado, así que el copiloto de
  prácticos no puede correr.

## 2. Cambios

1. **Gestión de material RAG para el docente (T12).** `RagGatewayAuthorization` suma
   `requireMaterialManager()`: un usuario del Gateway pasa por `requireHuman()` (rol docente o
   ADMIN) y un servicio sigue por `require()` (servicio + scope, sin cambios). Lo usan los 13
   endpoints de gestión de `RagController` y `RagMaterialVersionController`. La pertenencia a la
   cohorte la sigue decidiendo `CourseAuthorization` contra Cursos, así que un docente de otra
   cohorte recibe `403` (o `404` en las rutas por id, para no filtrar). Es el mismo patrón de
   `GoldenSetAuthorization.requireHumanTeacherOrService()` (`isHumanCaller() ? requireHumanTeacher()
   : require()`). `POST /rag/chat` **no cambia**: sigue siendo solo M2M (el gasto del chat lo
   controla `RagEconomicGate` con el servicio confiable).
   **Workbench:** el usuario sintético del laboratorio local (`llm.workbench.enabled`) llega como
   usuario del Gateway pero sin `X-User-Roles`; en la rama humana recibiría `403 Rol requerido
   ausente`. `requireMaterialManager()` lo deja en `require()`, que ya respeta su bypass
   (`ROLE_WORKBENCH`), así que el laboratorio sigue funcionando igual que antes. No se tocó
   `GatewayIdentityFilter`: poblarle roles al workbench afectaría a todas las fachadas humanas y
   queda fuera del alcance de esta tarea.
2. **Contrato.** Las 13 operaciones declaran `security: [{gatewayUser: []}, {gatewayService: []}]`,
   sus `description` y respuestas `401`/`403` nombran las dos vías, y la OpenAPI pasa a 4.23.0 con
   su nota de cambio. Aditivo: los consumidores M2M no cambian. `ep-09/ingesta.md` y
   `ep-09/README.md` quedan alineados.
3. **Precio del safeguard (T09).** `scripts/sql/ai-model-price-verificados.sql` suma
   `openai/gpt-oss-safeguard-20b` a USD 0.075/M entrada y 0.30/M salida
   ([ficha oficial de Groq](https://console.groq.com/docs/model/openai/gpt-oss-safeguard-20b),
   consultada el 2026-10-23), bajo las tres claves con las que moderación registra el costo
   (`ModerationGatewayProviders`): `groq-moderation`, `groq-moderation-batch` y
   `groq-moderation-queue`. Sin código: el script es idempotente y lo corre una persona.
   **Alcance parcial, a propósito:** el respaldo `openai-moderation` (omni-moderation) sigue sin
   fila en `ai_model_price`; su tarifa de configuración es `0.0` porque se asume gratuita la API de
   moderaciones, pendiente de confirmar contra la facturación de OpenAI. Mientras no se confirme,
   sus llamadas siguen dejando `ai_model_price_missing` y no se carga un precio inventado.

## 3. Operación (no se hizo desde el repo)

Ninguna de estas acciones toca la base desde este cambio; las ejecuta quien opera el entorno.

**T09 — cargar el precio** (idempotente, no recalcula llamadas ya registradas):

```bash
psql -h <host> -U <usuario> -d llm -f scripts/sql/ai-model-price-verificados.sql
```

El último `SELECT` del script lista los modelos usados sin precio vigente: después de cargarlo,
`openai/gpt-oss-safeguard-20b` ya no debe aparecer.

**T08 — asignar modelo a `authoring`.** Solo después de que esté desplegado el gate de IA del
copiloto (T02, PR #295): sin él, un curso sin IA podría ejecutar el copiloto. Desde el panel
`/admin/llm/models` (usuario ADMIN) o con la API:

```http
PUT /api/llm/model-assignments/authoring
Idempotency-Key: <uuid nuevo>
Content-Type: application/json

{"model_deployment_id": "<deployment ENABLED elegido>"}
```

La QA encontró como candidato `ENABLED` el deployment `033ae377…` (`openai-compatible` /
`qwen/qwen3.8-27b`). Verificación: `GET /api/llm/model-assignments/authoring` devuelve el id (antes
`model_deployment_id: null`), y un `POST /practical-change-set-requests` sobre un curso **sin IA**
sigue respondiendo `409 ai_disabled` sin crear fila en `llm.authoring_requests`.

## 4. Evidencia

- `RagGatewayAuthorizationTest`: docente humano gestiona sin scope; alumno humano `403`; servicio
  sin scope `401`; el usuario de workbench sigue entrando por su bypass; el chat sigue rechazando
  al humano.
- `RagControllerTest.aTeacherWithHisOwnSessionManagesTheMaterialOfHisCohortOnly`: guardas reales,
  el docente lista, ve trabajos y sube material de su cohorte; el de otra cohorte recibe `403`;
  `POST /rag/chat` con sesión humana responde `401`.
- `RagControllerTest.theRealGatewayFilterChainLetsTheCohortTeacherInAndKeepsServiceAndWorkbenchWorking`:
  cadena real `GatewayIdentityFilter` → `RagGatewayAuthorization` → `CourseAuthorization` desde los
  headers del Gateway (usuario con `X-User-Roles`, servicio con scope y workbench sin headers).
- `OpenApiSecurityConsistencyTest`: los endpoints que declaran `gatewayUser` tienen guarda humana.
- `AiCallLogIT`: el script carga los precios del safeguard bajo sus tres claves y sigue siendo
  repetible, sin fijar cuántas tarifas trae en total.

## 5. Pendiente

- El frontend todavía no consume `/rag/**`: esta apertura habilita la pantalla de materiales del
  docente, que queda a cargo del equipo FE.
- Precio de `openai-moderation` (omni-moderation): confirmar si es gratuita contra la facturación
  de OpenAI y, si no, cargar su tarifa verificada en el script.
- Workbench con roles: si se quiere que el laboratorio local use las fachadas humanas, poblar
  `userRoles` en la rama workbench de `GatewayIdentityFilter` (cambio transversal, tarea aparte).
