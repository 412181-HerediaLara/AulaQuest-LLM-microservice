# Inventario y diseño de componentes Angular — Demo del Generador de Evaluaciones

> **Documento de diseño de la Tarea 1 (#7094)**  
> **Historia padre:** [LLM-EP11-H10 · Llevar la demo del generador a Angular con componentes reutilizables](h10.md) (Taiga ref 7085)  
> **Épica:** EP-11 · Generador de evaluaciones (F3) (Taiga ref 4606)  
> **Autor / Pareja:** Lázaro (G03 - Sprint 2)  
> **Fuente original:** `labs/html/generador-demo/index.html` y Gateway simulado `labs/html/generador-demo/default.conf.template`  
> **Patrón de referencia frontend:** `labs/angular/RAG-interfaz/` (Angular 22 standalone, signals, `OnPush`, `@2026-p4-fe/ui`)  
> **Estado:** 🟢 Listo para aprobación del equipo

---

## 1. Resumen ejecutivo

Este documento releva la demo monolítica actual del generador de evaluaciones (`labs/html/generador-demo/index.html`, 660 líneas de HTML/CSS/JavaScript vanilla) y define su arquitectura modular en Angular 22. 

El objetivo es descomponer la funcionalidad en **componentes standalone reutilizables**, basados en la librería de diseño institucional `@2026-p4-fe/ui`, con detección de cambios `OnPush` y reactividad basada en **Signals** (`input()`, `output()`, `model()`). Los componentes se diseñan con estricta separación de responsabilidades: los componentes de presentación no realizan llamadas HTTP ni mutan estado global, facilitando su importación directa por parte del equipo de UX y de otros microfrontends de la plataforma.

---

## 2. Relevamiento de la demo actual (`labs/html/generador-demo/index.html`)

La demo monolítica actual cubre 4 secciones principales y 8 flujos funcionales:

### 2.1. Pantallas y secciones

```
┌────────────────────────────────────────────────────────────────────────┐
│ HEADER: Título · Health ping · Pill Asignación Modelo · Selector Tema │
└────────────────────────────────────────────────────────────────────────┘
  │
  ├─► SECCIÓN 1: Preparar la demo (Setup)
  │    └─ Botón "Asignar fake-generator", status y consola de logs.
  │
  ├─► SECCIÓN 2: Pedir una evaluación teórica
  │    ├─ Formulario: Cohorte, cantidad de preguntas, tema de foco,
  │    │  distribución de tipos (%), distribución de dificultad (%),
  │    │  documentos fuente (id + páginas), indicaciones opcionales.
  │    ├─ Acciones: "Pedir generación" (202), "Pedido inválido" (test 400).
  │    └─ Panel lateral: Lista de pedidos anteriores con botón "usar".
  │
  ├─► SECCIÓN 3: Estado del pedido (Polling)
  │    └─ Tarjeta de estado: ID, estado (PENDING/GENERATING/READY/FAILED),
  │       intentos, códigos de falla y detalle de error. Polling cada 2 s.
  │
  └─► SECCIÓN 4: Revisar y aprobar el borrador
       ├─ Barra de control: Selector de versión, botón "Cargar versión",
       │  KPIs (pendientes, aprobadas, descartadas), autor y fecha de aprobación.
       ├─ Acciones masivas: "Aprobar todas las pendientes", checkbox
       │  "acknowledge_retired_sources", "Aprobar el conjunto", "Abrir versión nueva".
       └─ Lista de tarjetas de preguntas:
            ├─ Cabecera: #Posición, Tipo, Dificultad, Chip estado, Flags (editada, regen).
            ├─ Alertas: Falla de generación (si aplica) con motivos.
            ├─ Enunciado (textarea editable).
            ├─ Respuestas según tipo (opciones + índice correcto / true-false / esperada).
            ├─ Fragmento fuente: Documento, página, ID, extracto y alerta si sospechoso.
            ├─ Acciones por pregunta: Guardar edición, Aprobar, Descartar, Volver a pendiente, Regenerar.
            └─ Banner de resultado local con ProblemDetail expandible.
```

### 2.2. Máquina de estados del flujo de generación

1. **Estado del Pedido (`GenerationRequestState`):**
   - `PENDING`: Pedido recibido por el API Gateway, aceptado con HTTP 202 y encolado para procesamiento.
   - `GENERATING`: El job runner asíncrono tomó el pedido con `SKIP LOCKED` y está consultando el RAG / modelo generador.
   - `READY`: Generación finalizada exitosamente; se creó el borrador v1 en la base de datos.
   - `FAILED`: Generación fallida (trae `failure_code` y `failure_detail`). Se detiene el sondeo.

2. **Estado de Revisión de cada Pregunta (`QuestionReviewStatus`):**
   - `PENDING`: Pregunta recién generada, pendiente de revisión docente (color ámbar).
   - `APPROVED`: Pregunta aceptada para formar parte de la evaluación (color verde).
   - `DISCARDED`: Pregunta excluida de la evaluación (color rojo/apagado).

3. **Estado del Borrador (`DraftStatus`):**
   - `IN_REVIEW`: Borrador en edición y revisión humana (permite mutaciones de preguntas).
   - `APPROVED`: Conjunto aprobado formalmente. La versión pasa a ser inmutable. Para hacer modificaciones posteriores se debe abrir una nueva versión (`POST .../draft/versions`).

---

## 3. Mapeo de Endpoints del API Gateway y ProblemDetails

Todas las peticiones atraviesan el API Gateway de la demo (`labs/html/generador-demo/default.conf.template`) o el Gateway de producción, inyectando cabeceras de correlación y trazabilidad:
- `X-Request-Id`: Identificador único de solicitud (UUID v4).
- `traceparent`: Trazabilidad distribuida W3C (`00-{traceId}-{spanId}-01`).
- `Idempotency-Key`: UUID v4 en mutaciones idempotentes (creación de pedido, asignación).

### 3.1. Tabla de Endpoints

| Método | Endpoint | Perfil Gateway / Scope | Propósito | Códigos HTTP esperados |
|---|---|---|---|---|
| `GET` | `/api/llm/public/ping` | Público | Chequeo de salud del servicio | 200 OK |
| `GET` | `/api/llm/admin/provider-credentials` | `admin` (`llm.golden-set.manage`) | Consulta credenciales de proveedores LLM | 200 OK |
| `POST` | `/api/llm/admin/provider-credentials` | `admin` (`llm.golden-set.manage`) | Crea credencial fake si no existe | 200 OK, 400 |
| `GET` | `/api/llm/admin/evaluator-models` | `admin` (`llm.golden-set.manage`) | Lista despliegues de modelos | 200 OK |
| `POST` | `/api/llm/admin/provider-credentials/{id}/deployments` | `admin` (`llm.golden-set.manage`) | Registra despliegue `fake-generator` | 200 OK, 400 |
| `PUT` | `/api/llm/model-assignments/generator` | `admin` (`llm.golden-set.manage`) | Asigna modelo a la función `generator` | 200 OK, 400 |
| `GET` | `/api/llm/model-assignments/generator` | `admin` (`llm.golden-set.manage`) | Verifica asignación activa | 200 OK, 404 |
| `POST` | `/api/llm/v1/courses/{cohort}/generation-requests` | `generador` (`llm.generator.manage`) | Pide generación de evaluación teórica | 202 Accepted, 200 OK (idempotente), 400, 429 |
| `GET` | `/api/llm/v1/courses/{cohort}/generation-requests` | `generador` (`llm.generator.manage`) | Lista pedidos de la cohorte | 200 OK |
| `GET` | `/api/llm/v1/courses/{cohort}/generation-requests/{id}` | `generador` (`llm.generator.manage`) | Consulta estado de un pedido (polling) | 200 OK, 404 |
| `GET` | `/api/llm/v1/courses/{cohort}/generation-requests/{id}/draft?version={v}` | `generador` (`llm.generator.manage`) | Carga borrador de preguntas | 200 OK, 404, 409 Conflict |
| `PATCH` | `/api/llm/v1/courses/{cohort}/generation-requests/{id}/draft/questions/{qid}` | `generador` (`llm.generator.manage`) | Edita enunciado/opciones/respuesta | 200 OK, 400, 404, 409 Conflict |
| `PUT` | `/api/llm/v1/courses/{cohort}/generation-requests/{id}/draft/questions/{qid}/review` | `generador` (`llm.generator.manage`) | Cambia estado de revisión de pregunta | 200 OK, 400, 404, 409 Conflict |
| `POST` | `/api/llm/v1/courses/{cohort}/generation-requests/{id}/draft/questions/{qid}/regeneration` | `generador` (`llm.generator.manage`) | Regenera pregunta contra el modelo | 200 OK, 400, 409 Conflict |
| `POST` | `/api/llm/v1/courses/{cohort}/generation-requests/{id}/draft/approval` | `generador` (`llm.generator.manage`) | Aprueba el conjunto de preguntas | 200 OK, 400, 409 Conflict |
| `POST` | `/api/llm/v1/courses/{cohort}/generation-requests/{id}/draft/versions` | `generador` (`llm.generator.manage`) | Abre nueva versión editable | 201 Created (con header Location), 409 |

### 3.2. Manejo de Errores RFC 7807 (`ProblemDetail`)

El servicio backend devuelve respuestas de error estándar `application/problem+json`:

```typescript
export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  violations?: string[];
  pending_question_ids?: string[];
  affected_question_ids?: string[];
  limit?: number;
  retryAfter?: number;
  error?: string;
  function?: string;
  request_id?: string;
}
```

- **HTTP 400 Bad Request:**  
  - Suma de porcentajes de tipo != 100% o dificultad != 100%.  
  - Cantidad de preguntas menor a 1 o mayor a 30.  
  - Documentos no activos o inexistentes en la cohorte.  
  - Delimitadores maliciosos o inyección detectada en `instructions` o `focus_topic` (H09).
- **HTTP 409 Conflict:**  
  - Pedir el borrador antes de que el trabajo esté `READY`.  
  - Aprobar el conjunto con preguntas aún en estado `PENDING` (devuelve `pending_question_ids`).  
  - Modificar preguntas en una versión ya `APPROVED`.  
  - Fuentes dadas de baja sin confirmación (`acknowledge_retired_sources` requerido, devuelve `affected_question_ids`).
- **HTTP 429 Too Many Requests:**  
  - Cupo diario agotado para el docente en la cohorte (devuelve `limit` y `retryAfter` en segundos).
- **HTTP 5xx Server Error:**  
  - Indisponibilidad de PostgreSQL o fallo no recuperable del proveedor de IA.

---

## 4. Catálogo de componentes standalone propuestos

Siguiendo las pautas de Angular 22, los componentes se agrupan en **componentes de presentación (dumb)** y **componentes contenedores/servicios (smart)**:

```
src/app/
├── components/
│   ├── generator-health-bar/          (Dumb: Header de salud y asignación)
│   ├── generator-setup-card/          (Dumb: Configuración inicial del modelo)
│   ├── generation-request-form/       (Dumb: Formulario de parámetros de generación)
│   ├── generation-request-history/    (Dumb: Listado de solicitudes previas)
│   ├── generation-status-card/        (Dumb: Monitoreo visual del job y estados)
│   ├── draft-version-bar/             (Dumb: Barra de versiones, métricas y acciones globales)
│   ├── draft-question-card/           (Dumb: Tarjeta individual de pregunta y edición)
│   ├── problem-detail-callout/        (Dumb: Callout accesible para errores RFC 7807)
│   └── generator-dashboard/           (Smart: Pantalla integradora de la demo)
├── models/
│   └── generator.models.ts            (Tipos de dominio, DTOs y ProblemDetail)
└── services/
    ├── generator.service.ts           (Cliente HTTP tipado con Signals)
    └── tracing.interceptor.ts         (Interceptor W3C traceparent y X-Request-Id)
```

### 4.1. `ProblemDetailCalloutComponent` (Componente compartido de error)
- **Responsabilidad:** Renderiza errores RFC 7807 de forma controlada y accesible. Si vienen `violations` o `pending_question_ids`, los lista de forma comprensible sin filtrar secretos.
- **Librería UI:** `GenericCallout` de `@2026-p4-fe/ui`.
- **Inputs:**
  - `problem = input<ProblemDetail | string | null>(null)`: Objeto de error o mensaje simple.
  - `tone = input<ArcadeTone>('red')`: Tono visual del callout.
  - `showRawDetails = input<boolean>(false)`: Si permite desplegar el JSON crudo para depuración técnica.
- **Outputs:**
  - `dismiss = output<void>()`: Emite cuando el usuario cierra el callout.

### 4.2. `GeneratorHealthBarComponent` (Barra superior de estado)
- **Responsabilidad:** Muestra el ping de conectividad con `llm-service`, el estado de la asignación del modelo generador y el botón para alternar el tema claro/oscuro.
- **Librería UI:** `GenericBadge`, `GenericButton` de `@2026-p4-fe/ui`.
- **Inputs:**
  - `serviceConnected = input.required<boolean>()`: Indica si el ping responde 200.
  - `modelAssigned = input.required<boolean>()`: Indica si la función `generator` tiene despliegue asignado.
  - `assignedModelName = input<string>('fake-generator')`: Nombre del modelo asignado.
  - `currentTheme = input<'light' | 'dark'>('light')`: Tema visual activo.
- **Outputs:**
  - `toggleTheme = output<void>()`: Solicita cambio de tema visual.
  - `checkHealth = output<void>()`: Solicita reverificación manual de conectividad.

### 4.3. `GeneratorSetupCardComponent` (Preparar la demo)
- **Responsabilidad:** Tarjeta para verificar o aprovisionar el modelo `fake-generator` en el slot correspondiente. Muestra estado del proceso y log de eventos.
- **Librería UI:** `GenericCard`, `GenericButton`, `GenericSpinner`, `GenericBadge` de `@2026-p4-fe/ui`.
- **Inputs:**
  - `isAssigning = input<boolean>(false)`: Spinner mientras se crean credenciales y asignación.
  - `assigned = input<boolean>(false)`: True si ya está confirmado.
  - `logs = input<SetupLogEntry[]>([]);`
- **Outputs:**
  - `assignRequested = output<void>()`: Dispara el aprovisionamiento del modelo.

### 4.4. `GenerationRequestFormComponent` (Formulario de solicitud)
- **Responsabilidad:** Formulario para configurar parámetros de la evaluación teórica: cohorte, cantidad de preguntas (1-30), proporciones por tipo y dificultad, documentos activos y páginas, foco e instrucciones.
- **Librería UI:** `GenericCard`, `GenericButton`, `GenericCallout`, `@angular/forms`.
- **Inputs:**
  - `defaultCohortId = input<string>('22222222-2222-2222-2222-222222222222')`: Cohorte por defecto.
  - `loading = input<boolean>(false)`: Deshabilita botones mientras se envía.
- **Outputs:**
  - `submitValid = output<GenerationRequestPayload>()`: Emite carga útil completa validada.
  - `submitInvalid = output<void>()`: Emite payload inválido a propósito para probar el manejo de HTTP 400.

### 4.5. `GenerationRequestHistoryListComponent` (Historial de solicitudes del docente)
- **Responsabilidad:** Muestra la lista de solicitudes previas de la cohorte con su estado y fecha, permitiendo seleccionar una para inspeccionar o reanudar.
- **Librería UI:** `GenericCard`, `GenericBadge`, `GenericButton`, `GenericEmptyState`.
- **Inputs:**
  - `requests = input.required<GenerationRequestSummary[]>()`: Lista de pedidos.
  - `selectedRequestId = input<string | null>(null)`: ID del pedido actualmente en foco.
  - `loading = input<boolean>(false)`: Indicador de carga de la lista.
- **Outputs:**
  - `refresh = output<void>()`: Dispara recarga de la lista.
  - `selectRequest = output<GenerationRequestSummary>()`: Emite el pedido seleccionado.

### 4.6. `GenerationStatusCardComponent` (Seguimiento del pedido)
- **Responsabilidad:** Muestra el progreso de un pedido específico: ID, estado con badge de color (`PENDING`: cyan, `GENERATING`: gold, `READY`: green, `FAILED`: red), número de intentos y detalle de fallas.
- **Librería UI:** `GenericCard`, `GenericBadge`, `GenericSpinner`, `GenericStat`.
- **Inputs:**
  - `status = input<GenerationRequestStatusView | null>(null)`: Estado actual del pedido.
  - `polling = input<boolean>(false)`: Indica si el timer de sondeo está activo.
- **Outputs:**
  - `retryPolling = output<void>()`: Permite reanudar sondeo si hubo un corte temporal.

### 4.7. `DraftVersionBarComponent` (Control de versiones y aprobación global)
- **Responsabilidad:** Barra superior de la sección de revisión. Controles para cambiar de versión, KPIs de preguntas (pendientes, aprobadas, descartadas), checkbox de aceptación de fuentes retiradas y botones de acción masiva ("Aprobar todas las pendientes", "Aprobar el conjunto", "Abrir versión nueva").
- **Librería UI:** `GenericBadge`, `GenericButton`, `GenericStat`.
- **Inputs:**
  - `version = input.required<number>()`: Versión actual del borrador.
  - `draftStatus = input.required<DraftStatus>()`: Estado (`IN_REVIEW` o `APPROVED`).
  - `counts = input.required<DraftCounts>()`: Cantidades por estado.
  - `approvedBy = input<string | null>(null)`: Usuario que aprobó el conjunto.
  - `approvedAt = input<string | null>(null)`: Fecha ISO de aprobación.
  - `busy = input<boolean>(false)`: Indicador de operación en curso.
- **Outputs:**
  - `versionSelected = output<number>()`: Cambio de versión solicitado.
  - `approveAllPending = output<void>()`: Aprueba todas las preguntas en PENDING.
  - `approveSet = output<{ acknowledgeRetiredSources: boolean }>()`: Aprueba el conjunto completo.
  - `newVersion = output<void>()`: Solicita creación de una nueva versión editable.

### 4.8. `DraftQuestionCardComponent` (Tarjeta de pregunta individual)
- **Responsabilidad:** Renderiza una pregunta del borrador: posición, tipo, dificultad, badge de estado de revisión, chips de banderas (`editada`, `generation_failed`, `regen X/Y`), alertas de fallo, inputs de edición de enunciado y respuestas, tarjeta del fragmento fuente (con alerta de posible instrucción inyectada) y botones de acción (Guardar, Aprobar, Descartar, Volver a pendiente, Regenerar).
- **Librería UI:** `GenericCard`, `GenericBadge`, `GenericButton`, `GenericCallout`, `GenericTooltip`.
- **Inputs:**
  - `question = input.required<DraftQuestion>()`: Pregunta a renderizar.
  - `disabled = input<boolean>(false)`: Si el borrador está aprobado y cerrado a edición.
  - `actionInProgress = input<boolean>(false)`: Spinner durante regeneración o guardado.
  - `lastResult = input<QuestionActionResult | null>(null)`: Mensaje de resultado de la última acción.
- **Outputs:**
  - `saveEdition = output<{ questionId: string; payload: QuestionEditionPayload }>()`: Emite cambios editados.
  - `changeReviewStatus = output<{ questionId: string; status: QuestionReviewStatus }>()`: Emite nuevo estado.
  - `regenerate = output<string>()`: Emite `questionId` para regenerar contra el LLM.

---

## 5. Modelos de datos TypeScript (`models/generator.models.ts`)

```typescript
export type QuestionType = 'MULTIPLE_CHOICE' | 'TRUE_FALSE' | 'SINGLE_WORD' | 'ESSAY';
export type QuestionDifficulty = 'EASY' | 'MEDIUM' | 'HARD';
export type QuestionReviewStatus = 'PENDING' | 'APPROVED' | 'DISCARDED';
export type GenerationJobState = 'PENDING' | 'GENERATING' | 'READY' | 'FAILED';
export type DraftStatus = 'IN_REVIEW' | 'APPROVED';

export interface DocumentReference {
  document_id: string;
  page_from?: number;
  page_to?: number;
}

export interface GenerationRequestPayload {
  kind: 'THEORY';
  total_questions: number;
  type_percent: Record<QuestionType, number>;
  difficulty_percent: Record<QuestionDifficulty, number>;
  documents: DocumentReference[];
  focus_topic?: string;
  instructions?: string;
}

export interface GenerationRequestSummary {
  id: string;
  course_cohort_id: string;
  status: GenerationJobState;
  total_questions: number;
  attempts: number;
  created_at: string;
  failure_code?: string;
  failure_detail?: string;
}

export type GenerationRequestStatusView = GenerationRequestSummary;

export interface QuestionSourceFragment {
  document_id: string;
  document_name: string;
  page_number: number;
  text: string;
  instruction_suspect?: boolean;
}

export interface DraftQuestion {
  id: string;
  position: number;
  type: QuestionType;
  difficulty: QuestionDifficulty;
  review_status: QuestionReviewStatus;
  statement: string;
  options?: string[];
  correct_option_index?: number;
  correct_answer?: boolean;
  expected_answer?: string;
  edited: boolean;
  generation_failed: boolean;
  failure_reasons?: string[];
  regenerations_used: number;
  regenerations_left: number;
  source: QuestionSourceFragment;
}

export interface DraftCounts {
  pending: number;
  approved: number;
  discarded: number;
  total: number;
}

export interface DraftView {
  request_id: string;
  version: number;
  status: DraftStatus;
  approved_by: string | null;
  approved_at: string | null;
  counts: DraftCounts;
  questions: DraftQuestion[];
}

export interface QuestionEditionPayload {
  statement: string;
  options?: string[];
  correct_option_index?: number;
  correct_answer?: boolean;
  expected_answer?: string;
}

export interface QuestionActionResult {
  kind: 'ok' | 'fail' | 'info';
  message: string;
  problemDetail?: ProblemDetail;
}

export interface SetupLogEntry {
  message: string;
  kind: 'ok' | 'fail' | 'run';
  timestamp: string;
}
```

---

## 6. Ejemplos de uso para UX y otros equipos

### 6.1. Ejemplo: `app-draft-question-card`

```html
<app-draft-question-card
  [question]="item"
  [disabled]="isDraftLocked()"
  [actionInProgress]="isQuestionMutating(item.id)"
  [lastResult]="getActionResult(item.id)"
  (saveEdition)="onSaveQuestion($event)"
  (changeReviewStatus)="onStatusChange($event)"
  (regenerate)="onRegenerateQuestion($event)"
/>
```

```typescript
@Component({
  standalone: true,
  imports: [DraftQuestionCardComponent],
  templateUrl: './my-review-screen.component.html'
})
export class MyReviewScreenComponent {
  readonly currentQuestion = signal<DraftQuestion>({ ... });

  onSaveQuestion(event: { questionId: string; payload: QuestionEditionPayload }) {
    console.log('Guardando edición de', event.questionId, event.payload);
  }

  onStatusChange(event: { questionId: string; status: QuestionReviewStatus }) {
    console.log('Cambiando estado a', event.status);
  }

  onRegenerateQuestion(questionId: string) {
    console.log('Pidiendo regeneración de', questionId);
  }
}
```

### 6.2. Ejemplo: `app-generation-status-card`

```html
<app-generation-status-card
  [status]="currentStatus()"
  [polling]="isPollingActive()"
  (retryPolling)="startPolling()"
/>
```

---

## 7. Criterios de aceptación cubiertos por el diseño

| Criterio de Aceptación | Cómo lo satisface este diseño |
|---|---|
| **CA1:** Reproducción fiel de flujos | Se mapearon exhaustivamente las 4 secciones y 8 flujos de `index.html` original. |
| **CA2:** Componentes standalone con I/O documentados | 8 componentes standalone definidos con `input()`, `output()` y contratos TypeScript completos. |
| **CA3:** Errores 400, 429 y 5xx controlados | Definición de `ProblemDetailCalloutComponent` y mapeo de errores RFC 7807 sin fallos no controlados. |
| **CA4 (negativo):** No almacenar claves ni prompts | La interfaz delega la seguridad en el API Gateway; ningún componente maneja claves privadas ni expone prompts del sistema. |
| **CA5:** Ficha de uso para UX y otros equipos | El documento incluye catálogo de componentes, interfaces y ejemplos de uso en plantillas. |

---

## 8. Próximos pasos (Tareas 2 a 6)

1. **Tarea 2 (#7095):** Scaffolding de `labs/angular/generador-interfaz/` clonando la configuración de `labs/angular/RAG-interfaz/` (Angular 22, `proxy.conf.json`, `tracing.interceptor.ts`, `@2026-p4-fe/ui`).
2. **Tarea 3 (#7096):** Implementación de componentes de solicitud (`generation-request-form`, `generation-status-card`, `generation-request-history`).
3. **Tarea 4 (#7097):** Implementación de componentes de borrador y preguntas (`draft-version-bar`, `draft-question-card`).
4. **Tarea 5 (#7098):** Implementación de `generator.service.ts` e integración completa del dashboard `generator-dashboard.component.ts`.
5. **Tarea 6 (#7099):** Pruebas de aceptación, verificación de paridad con la demo monolítica y documentación final.
