# evaluador-interfaz · Demo del evaluador en Angular con componentes reutilizables (US #7084)

Versión Angular de la demo del evaluador de intentos de `llm-service` (Tema 07). Reproduce los flujos de
`labs/html/evaluador-demo/index.html`: los 8 escenarios contra el broker local, «Probá vos», las lecturas de lo que
rodea al evaluador, la salud de las dependencias y la tabla de estado. Esa página se mantiene mientras dura la
revisión con UX y se retira después, en un PR aparte.

## Stack

- **Angular 22** standalone, signals, `OnPush`, zoneless; control flow nativo (`@if`, `@for`, `@switch`).
- **`@2026-p4-fe/ui` 0.4.0** para todo lo visual (misma versión y lockfile que `labs/angular/generador-interfaz`).
- Todo pasa por el **API Gateway simulado de la demo** (`/api/llm/**` y `/demo/**`); `tracingInterceptor` agrega
  `traceparent` y `X-Request-Id` a cada pedido.

## Requisitos

`@2026-p4-fe/ui` es un paquete privado de GitHub Packages: hace falta un token `read:packages` de la
organización `2026-P4-FE`. El `.npmrc` usa `${NPM_TOKEN}`, así que ningún secreto queda en el repo.

```bash
export NPM_TOKEN=<token con read:packages>
npm ci
```

## Ejecutar

```bash
bash scripts/up.sh local evaluador-demo   # desde la raíz del repo: llm-service, Kafka, Gateway (:8091) y puente
cd labs/angular/evaluador-interfaz
npm start                                 # http://localhost:4200, con proxy a http://localhost:8091
npm test                                  # Vitest
npm run build
```

## Estructura

```
src/app/
  models/evaluador.models.ts           DTOs y ProblemDetail (RFC 7807)
  services/evaluador-api.service.ts    Cliente HTTP tipado; nunca falla: devuelve HttpExchange con el problema
  services/scenario-runner.service.ts  Lógica de los escenarios (sin presentación)
  services/tracing.interceptor.ts      traceparent y X-Request-Id
  scenarios/                           Armado de ATTEMPT_CLOSED, contenido estático y marcas de recuperación
  components/                          Presentación (sin acceso a datos) + evaluador-dashboard (la pantalla)
  testing/fake-api.ts                  API simulada para las pruebas
```

## Ficha de uso de los componentes

Todos son standalone y `OnPush`, no hacen pedidos HTTP y no guardan nada en el navegador. Se importan por ruta
relativa desde `src/app/components/<nombre>/<nombre>.component`. Los tres primeros son **piezas compartidas** con
las demos del tutor (#7083) y de consumo (#7848): reutilizalas antes de crear otras.

### `app-problem-detail-callout` — banner de error (compartido)

Muestra un error RFC 7807 con un título claro para 400, 429 y 5xx, el detalle, las violaciones y `retry_after`.
Se anuncia con `role="alert"`. No reintenta nada. Misma API que el de `labs/angular/generador-interfaz`, sin la parte propia
del generador.

| Entrada | Tipo | Por defecto | Para qué |
|---|---|---|---|
| `problem` | `ProblemDetail \| string \| null` | `null` | Error a mostrar; `null` lo oculta |
| `customTitle` | `string \| null` | `null` | Título propio en vez del inferido del código |
| `tone` | `ArcadeTone` | `'red'` | Tono del callout |
| `allowRawInspection` | `boolean` | `true` | Permite desplegar el JSON del error |

| Salida | Tipo | Cuándo |
|---|---|---|
| `dismiss` | `void` | El usuario cerró el banner |

```html
<app-problem-detail-callout [problem]="error()" (dismiss)="error.set(null)" />
```

### `app-work-status-badge` — estado del trabajo (compartido)

| Entrada | Tipo | Por defecto | Para qué |
|---|---|---|---|
| `state` | `'idle' \| 'running' \| 'ok' \| 'fail'` | requerido | Estado del trabajo |
| `label` | `string \| null` | `null` | Texto propio en vez del del estado |

```html
<app-work-status-badge [state]="saving() ? 'running' : 'idle'" />
```

### `app-event-message-card` — tarjeta de mensaje (compartido)

Un mensaje de `llm.events`: puntaje y dimensiones (`SCORE_CALCULATED`), motivo y reintento (`SCORE_DEFERRED`),
motivo sin nota (`SCORE_NOT_EVALUATED`) o largo de la transcripción (`ATTEMPT_CLOSED`), más el mensaje crudo.

| Entrada | Tipo | Por defecto | Para qué |
|---|---|---|---|
| `event` | `ParsedEvent` | requerido | Mensaje ya interpretado (`parseEvent` de `scenarios/attempt-closed.ts`) |

```html
@for (event of events(); track event.offset) {
  <app-event-message-card [event]="event" />
}
```

### `app-attempt-close-form` — cierre de un intento

Valida que la transcripción sea JSON antes de emitir. Con `submitting` en `true` no emite (no duplica).

| Entrada | Tipo | Por defecto | Para qué |
|---|---|---|---|
| `attemptId` | `string` | requerido | Id del intento (solo lectura) |
| `defaultCohort` / `defaultLearner` | `string` | `''` | Valores iniciales |
| `presets` | `{ label, transcript }[]` | `[]` | Transcripciones de ejemplo; la primera es la inicial |
| `submitting` | `boolean` | `false` | Hay una publicación en curso |
| `canResend` | `boolean` | `false` | Habilita «Reenviar el mismo evento» |
| `statusMessage` | `string` | `''` | Mensaje de estado (se anuncia con `aria-live`) |

| Salida | Tipo | Cuándo |
|---|---|---|
| `publish` | `AttemptCloseDraft` | Pidió publicar y la transcripción es JSON |
| `resend` | `void` | Pidió reenviar el mismo evento |
| `newAttempt` | `void` | Pidió un intento nuevo |

```html
<app-attempt-close-form [attemptId]="id()" [presets]="presets" [submitting]="busy()"
  (publish)="publicar($event)" (resend)="reenviar()" (newAttempt)="nuevo()" />
```

### `app-scenario-card` — escenario

| Entrada | Tipo | Por defecto | Para qué |
|---|---|---|---|
| `scenario` | `ScenarioDefinition` | requerido | Qué se prueba y qué se espera |
| `index` | `number` | `0` | Posición, para numerarlo |
| `state` | `WorkState` | `'idle'` | Estado de la última ejecución |
| `result` | `ScenarioResult \| null` | `null` | Comprobaciones, pedidos y nota |
| `step` / `stepNumber` | `PipelineStep \| null` / `number` | `null` / `0` | Paso del pipeline que decide |

| Salida | Tipo | Cuándo |
|---|---|---|
| `run` | `void` | Pidió ejecutar (no se emite mientras corre) |
| `stepSelected` | `string` | Quiere ver el paso que decidió |

### Otros componentes

| Selector | Entradas | Para qué |
|---|---|---|
| `app-service-health-bar` | `checks: HealthCheck[]` | Salud de cada dependencia |
| `app-evaluation-pipeline` | `steps: PipelineStep[]`, `highlighted: string \| null` | Pasos del evaluador, con uno resaltado |
| `app-http-exchange-list` | `calls: HttpExchange[]` | Pedidos y respuestas de una operación |
| `app-related-read-card` | `read: RelatedRead`, `exchange: HttpExchange \| null` | Una lectura de solo consulta |
| `app-status-table` | `rows: StatusRow[]` | Tabla «Estado y pendientes» |

## Errores y seguridad

- **Errores (CA3):** `EvaluadorApiService` no falla nunca: cada pedido devuelve un `HttpExchange` con `problem`
  armado desde el ProblemDetail. La pantalla lo muestra con `app-problem-detail-callout` y deja la decisión al
  usuario; ninguna operación se reenvía sola y los botones se deshabilitan mientras algo corre.
- **Datos sensibles (CA4):** ningún componente guarda ni muestra claves, prompts del sistema ni la solución
  esperada. La lista de credenciales se reduce a `id`, `provider_key` y `state` antes de mostrarla. El navegador
  solo guarda, en `localStorage`, la marca para deshacer «Evaluador caído» (ids de deployment y slot), y en
  `sessionStorage` el id de la pestaña.
- **Accesibilidad:** foco visible, etiquetas en todos los campos, errores con `role="alert"` y estados con
  `aria-live`.

## Diferencias con la demo anterior

- «Uso del gateway de modelos» llamaba a `/api/llm/admin/gateway/usage`, que no existe. Ahora lee
  `/api/llm/admin/consumption/domains/evaluator`, que está en el OpenAPI.
- El botón de tema se descarta: el tema sale de los tokens de `@2026-p4-fe/ui`.
