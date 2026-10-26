# Ficha de uso de componentes Angular — Generador de Evaluaciones (HU #7085)

> **Documento de entrega de la Tarea 6 (#7099)**  
> **Historia padre:** [LLM-EP11-H10 · Llevar la demo del generador a Angular con componentes reutilizables](h10.md) (Taiga ref 7085)  
> **Épica:** EP-11 · Generador de evaluaciones (F3) (Taiga ref 4606)  
> **Destinatarios:** Equipo de UX/UI, desarrolladores frontend de otros microfrontends y consumidores del servicio `llm-service`.  
> **Código fuente:** `labs/angular/generador-interfaz/src/app/`  
> **Estado:** 🟢 Aprobado y verificado (Criterios de Aceptación CA1–CA5 cumplidos)

---

## 1. Introducción y propósito

Esta ficha de uso documenta el catálogo de **componentes standalone reutilizables** de Angular 22 construidos para la interfaz del generador de evaluaciones de `llm-service`.

### Principios de diseño arquitectónico
1. **Presentación pura (Dumb components):** Los componentes de interfaz (`DraftQuestionCardComponent`, `GenerationRequestFormComponent`, etc.) no realizan llamadas HTTP directamente ni mantienen estado global. Reciben datos vía `input()` y emiten eventos tipados vía `output()`.
2. **Signals y detección OnPush:** Todos los componentes utilizan `changeDetection: ChangeDetectionStrategy.OnPush` y la API moderna de **Signals** de Angular (`input()`, `output()`, `computed()`), garantizando alto rendimiento y reactividad granular.
3. **Librería de diseño institucional:** Todos los elementos visuales base (botones, badges, tarjetas, callouts, spinners, estadísticas y modales) consumen `@2026-p4-fe/ui` respetando los tokens de diseño y tonalidades Arcade (`cyan`, `gold`, `green`, `red`, `neutral`).
4. **Manejo de errores seguro (RFC 7807):** Los errores de validación (400), conflicto (409), cuota diaria (429) y servidor (5xx) se presentan de forma accesible mediante Problem Details sin exponer secretos, claves privadas ni prompts de sistema.

---

## 2. Catálogo de componentes standalone

### 2.1. `ProblemDetailCalloutComponent`
* **Selector:** `app-problem-detail-callout`
* **Ruta de importación:** `labs/angular/generador-interfaz/src/app/components/problem-detail-callout/problem-detail-callout.component.ts`
* **Propósito:** Banner accesible para desplegar errores estándar RFC 7807 (`application/problem+json`). Lista violaciones de validación, tiempos de espera (`retry_after`) y preguntas pendientes sin filtrar datos sensibles.

#### Inputs y Outputs
| Propiedad | Tipo | Requerido | Descripción |
|---|---|:---:|---|
| `[problem]` | `ProblemDetail \| string \| null` | No | Objeto ProblemDetail o mensaje de texto devuelto por el Gateway. |
| `[customTitle]` | `string \| null` | No | Título alternativo (si no se especifica, usa el título o HTTP status del problema). |
| `[tone]` | `ArcadeTone` (default: `'red'`) | No | Tono visual de `@2026-p4-fe/ui` (`'red'`, `'gold'`, etc.). |
| `[allowRawInspection]` | `boolean` (default: `true`) | No | Permite desplegar el acordeón con el JSON técnico crudo para depuración. |
| `(dismiss)` | `void` | Output | Emite cuando el usuario presiona el botón de cerrar. |

#### Ejemplo de uso
```html
<app-problem-detail-callout
  [problem]="errorProblem()"
  [tone]="'red'"
  (dismiss)="errorProblem.set(null)"
/>
```

---

### 2.2. `GeneratorHealthBarComponent`
* **Selector:** `app-generator-health-bar`
* **Ruta de importación:** `labs/angular/generador-interfaz/src/app/components/generator-health-bar/generator-health-bar.component.ts`
* **Propósito:** Barra superior con indicador de salud (`/api/llm/public/ping`), estado del modelo generador asignado y conmutador de tema visual claro/oscuro.

#### Inputs y Outputs
| Propiedad | Tipo | Requerido | Descripción |
|---|---|:---:|---|
| `[serviceConnected]` | `boolean` | **Sí** | `true` si el ping de `llm-service` responde 200 OK. |
| `[modelAssigned]` | `boolean` | **Sí** | `true` si la función `generator` tiene un despliegue asignado. |
| `[assignedModelName]` | `string` (default: `'fake-generator'`) | No | Nombre del modelo asignado. |
| `[currentTheme]` | `'light' \| 'dark'` (default: `'dark'`) | No | Tema visual actual. |
| `(toggleTheme)` | `void` | Output | Emite al presionar el botón de alternar tema. |
| `(checkHealth)` | `void` | Output | Emite al hacer clic sobre el badge de salud para reverificar. |

#### Ejemplo de uso
```html
<app-generator-health-bar
  [serviceConnected]="isConnected()"
  [modelAssigned]="isAssigned()"
  [currentTheme]="theme()"
  (toggleTheme)="onToggleTheme()"
  (checkHealth)="onCheckHealth()"
/>
```

---

### 2.3. `GeneratorSetupCardComponent`
* **Selector:** `app-generator-setup-card`
* **Ruta de importación:** `labs/angular/generador-interfaz/src/app/components/generator-setup-card/generator-setup-card.component.ts`
* **Propósito:** Panel de configuración inicial que permite aprovisionar la credencial fake, registrar el despliegue del modelo y asignarlo a la función `generator`.

#### Inputs y Outputs
| Propiedad | Tipo | Requerido | Descripción |
|---|---|:---:|---|
| `[isAssigning]` | `boolean` | No | Muestra spinner mientras el aprovisionamiento está en curso. |
| `[assigned]` | `boolean` | No | `true` si la asignación está confirmada. |
| `[logs]` | `SetupLogEntry[]` | No | Array de logs con marcas de tiempo y resultados de cada paso. |
| `(assignRequested)` | `void` | Output | Emite al hacer clic en el botón de aprovisionar modelo. |

#### Ejemplo de uso
```html
<app-generator-setup-card
  [isAssigning]="isAssigning()"
  [assigned]="isModelAssigned()"
  [logs]="logs()"
  (assignRequested)="onAssignRequested()"
/>
```

---

### 2.4. `GenerationRequestFormComponent`
* **Selector:** `app-generation-request-form`
* **Ruta de importación:** `labs/angular/generador-interfaz/src/app/components/generation-request-form/generation-request-form.component.ts`
* **Propósito:** Formulario para configurar y solicitar una evaluación teórica. Valida en tiempo real que los tipos de pregunta y dificultades sumen exactamente 100% y parsea las líneas de documentos fuente.

#### Inputs y Outputs
| Propiedad | Tipo | Requerido | Descripción |
|---|---|:---:|---|
| `[defaultCohortId]` | `string` | No | UUID de la cohorte predefinida. |
| `[loading]` | `boolean` | No | Deshabilita los botones durante el envío. |
| `(submitValid)` | `{ cohortId: string; payload: GenerationRequestPayload }` | Output | Emite el payload completo validado para enviar al backend. |
| `(submitInvalid)` | `{ cohortId: string }` | Output | Emite para enviar un pedido con parámetros intencionalmente inválidos (prueba de 400). |

#### Ejemplo de uso
```html
<app-generation-request-form
  [defaultCohortId]="cohortId()"
  [loading]="isSending()"
  (submitValid)="onSendRequest($event)"
  (submitInvalid)="onSendInvalidTest($event)"
/>
```

---

### 2.5. `GenerationRequestHistoryListComponent`
* **Selector:** `app-generation-request-history`
* **Ruta de importación:** `labs/angular/generador-interfaz/src/app/components/generation-request-history/generation-request-history.component.ts`
* **Propósito:** Lista compacta de pedidos anteriores del docente en la cohorte seleccionada.

#### Inputs y Outputs
| Propiedad | Tipo | Requerido | Descripción |
|---|---|:---:|---|
| `[requests]` | `GenerationRequestSummary[]` | **Sí** | Lista de solicitudes registradas. |
| `[selectedRequestId]` | `string \| null` | No | ID del pedido actualmente en foco. |
| `[loading]` | `boolean` | No | Muestra spinner mientras consulta el historial. |
| `(refresh)` | `void` | Output | Emite al presionar el botón de recarga. |
| `(selectRequest)` | `GenerationRequestSummary` | Output | Emite la solicitud seleccionada por el usuario. |

#### Ejemplo de uso
```html
<app-generation-request-history
  [requests]="historyList()"
  [selectedRequestId]="currentId()"
  [loading]="isHistoryLoading()"
  (refresh)="onRefreshHistory()"
  (selectRequest)="onSelectRequest($event)"
/>
```

---

### 2.6. `GenerationStatusCardComponent`
* **Selector:** `app-generation-status-card`
* **Ruta de importación:** `labs/angular/generador-interfaz/src/app/components/generation-status-card/generation-status-card.component.ts`
* **Propósito:** Tarjeta de monitoreo del ciclo de vida del trabajo de generación (`PENDING` $\to$ `GENERATING` $\to$ `READY` / `FAILED`). Muestra intentos, detalles de falla y estado del sondeo en vivo.

#### Inputs y Outputs
| Propiedad | Tipo | Requerido | Descripción |
|---|---|:---:|---|
| `[status]` | `GenerationRequestStatusView \| null` | No | Estado actual del pedido devuelto por el Gateway. |
| `[polling]` | `boolean` | No | `true` si el sondeo automático está activo. |
| `[pollElapsedSeconds]` | `number` | No | Segundos transcurridos en el sondeo. |
| `(retryPolling)` | `void` | Output | Emite para reanudar el sondeo. |
| `(stopPolling)` | `void` | Output | Emite para detener el sondeo manualmente. |

#### Ejemplo de uso
```html
<app-generation-status-card
  [status]="currentStatus()"
  [polling]="isPollingActive()"
  [pollElapsedSeconds]="secondsElapsed()"
  (retryPolling)="startPolling()"
  (stopPolling)="stopPolling()"
/>
```

---

### 2.7. `DraftVersionBarComponent`
* **Selector:** `app-draft-version-bar`
* **Ruta de importación:** `labs/angular/generador-interfaz/src/app/components/draft-version-bar/draft-version-bar.component.ts`
* **Propósito:** Barra de control de versión del borrador generado. Muestra KPIs (pendientes, aprobadas, descartadas), datos de aprobación formal, checkbox de fuentes retiradas y botones para aprobar todas las pendientes, aprobar el conjunto o abrir una versión nueva.

#### Inputs y Outputs
| Propiedad | Tipo | Requerido | Descripción |
|---|---|:---:|---|
| `[version]` | `number` | **Sí** | Número de versión actual (1, 2, ...). |
| `[draftStatus]` | `DraftStatus` (`'IN_REVIEW' \| 'APPROVED'`) | **Sí** | Estado del borrador. |
| `[counts]` | `DraftCounts` | **Sí** | Conteo consolidado de preguntas por estado. |
| `[approvedBy]` | `string \| null` | No | Usuario que aprobó el conjunto. |
| `[approvedAt]` | `string \| null` | No | Fecha ISO de aprobación. |
| `[busy]` | `boolean` | No | Bloquea botones durante mutaciones en curso. |
| `(loadVersion)` | `number` | Output | Emite el número de versión a cargar. |
| `(approveAllPending)` | `void` | Output | Emite para aprobar masivamente las pendientes. |
| `(approveSet)` | `{ acknowledgeRetiredSources: boolean }` | Output | Emite para aprobar formalmente el conjunto de preguntas. |
| `(newVersion)` | `void` | Output | Emite para abrir una nueva versión editable a partir de un conjunto aprobado. |

#### Ejemplo de uso
```html
<app-draft-version-bar
  [version]="draft().version"
  [draftStatus]="draft().status"
  [counts]="draft().counts"
  [approvedBy]="draft().approved_by"
  [approvedAt]="draft().approved_at"
  [busy]="isBusy()"
  (loadVersion)="onLoadVersion($event)"
  (approveAllPending)="onApproveAll()"
  (approveSet)="onApproveSet($event)"
  (newVersion)="onNewVersion()"
/>
```

---

### 2.8. `DraftQuestionCardComponent`
* **Selector:** `app-draft-question-card`
* **Ruta de importación:** `labs/angular/generador-interfaz/src/app/components/draft-question-card/draft-question-card.component.ts`
* **Propósito:** Tarjeta individual para presentar y editar una pregunta del borrador. Renderiza enunciado editable, campos de respuesta adaptativos según el tipo (`MULTIPLE_CHOICE`, `TRUE_FALSE`, `SINGLE_WORD`, `ESSAY`), el fragmento fuente del material de estudio con alertas de inyección sospechosa (`instruction_suspect`) y controles de regeneración.

#### Inputs y Outputs
| Propiedad | Tipo | Requerido | Descripción |
|---|---|:---:|---|
| `[question]` | `DraftQuestion` | **Sí** | Objeto completo de la pregunta. |
| `[disabled]` | `boolean` | No | Deshabilita la edición si la versión ya fue aprobada. |
| `[actionInProgress]` | `boolean` | No | Spinner si esta pregunta está guardándose o regenerándose. |
| `[lastResult]` | `QuestionActionResult \| null` | No | Feedback del resultado de la última operación sobre la pregunta. |
| `(saveEdition)` | `{ questionId: string; payload: QuestionEditionPayload }` | Output | Emite al guardar los cambios editados. |
| `(changeReviewStatus)` | `{ questionId: string; status: QuestionReviewStatus }` | Output | Emite al cambiar el estado a `APPROVED`, `DISCARDED` o `PENDING`. |
| `(regenerate)` | `string` (questionId) | Output | Emite para solicitar regeneración contra el modelo. |

#### Ejemplo de uso
```html
<app-draft-question-card
  [question]="item"
  [disabled]="isReadOnly()"
  [actionInProgress]="isMutating(item.id)"
  [lastResult]="actionResult(item.id)"
  (saveEdition)="onSaveEdition($event)"
  (changeReviewStatus)="onStatusChange($event)"
  (regenerate)="onRegenerate($event)"
/>
```

---

### 2.9. `DraftQuestionListComponent`
* **Selector:** `app-draft-question-list`
* **Ruta de importación:** `labs/angular/generador-interfaz/src/app/components/draft-question-list/draft-question-list.component.ts`
* **Propósito:** Lista contenedora que renderiza la colección de tarjetas de preguntas y proporciona pestañas de filtrado en vivo (`TODAS`, `PENDING`, `APPROVED`, `DISCARDED`).

#### Inputs y Outputs
| Propiedad | Tipo | Requerido | Descripción |
|---|---|:---:|---|
| `[questions]` | `DraftQuestion[]` | **Sí** | Array de preguntas del borrador. |
| `[disabled]` | `boolean` | No | Pasa estado deshabilitado a las tarjetas hijas. |
| `[actionInProgressId]` | `string \| null` | No | ID de la pregunta en mutación. |
| `[resultsMap]` | `Record<string, QuestionActionResult>` | No | Diccionario de feedback por ID. |
| `(saveEdition)` | `{ questionId: string; payload: QuestionEditionPayload }` | Output | Reenvía el evento de guardado. |
| `(changeReviewStatus)` | `{ questionId: string; status: QuestionReviewStatus }` | Output | Reenvía el cambio de estado. |
| `(regenerate)` | `string` | Output | Reenvía la regeneración. |

#### Ejemplo de uso
```html
<app-draft-question-list
  [questions]="draft().questions"
  [disabled]="draft().status === 'APPROVED'"
  [actionInProgressId]="mutatingId()"
  [resultsMap]="resultsMap()"
  (saveEdition)="onSaveEdition($event)"
  (changeReviewStatus)="onStatusChange($event)"
  (regenerate)="onRegenerate($event)"
/>
```

---

### 2.10. `GeneratorDashboardComponent` (Pantalla integradora completa)
* **Selector:** `app-generator-dashboard`
* **Ruta de importación:** `labs/angular/generador-interfaz/src/app/components/generator-dashboard/generator-dashboard.component.ts`
* **Propósito:** Componente contenedor que orquesta todas las secciones anteriores, interactúa con `GeneratorService`, maneja el polling asíncrono y los banners de error.

#### Ejemplo de uso
```typescript
import { Component } from '@angular/core';
import { GeneratorDashboardComponent } from './components/generator-dashboard/generator-dashboard.component';

@Component({
  standalone: true,
  imports: [GeneratorDashboardComponent],
  template: `<app-generator-dashboard />`
})
export class MyFeaturePageComponent {}
```

---

## 3. Guía de Servicios y Trazabilidad

### 3.1. `GeneratorService`
Para realizar operaciones contra el backend en un contenedor personalizado:

```typescript
import { Component, inject, signal } from '@angular/core';
import { GeneratorService } from './services/generator.service';
import { GenerationRequestPayload } from './models/generator.models';

@Component({ ... })
export class MyCustomComponent {
  private readonly generatorService = inject(GeneratorService);

  solicitar(cohortId: string, payload: GenerationRequestPayload) {
    this.generatorService.createGenerationRequest(cohortId, payload).subscribe({
      next: (req) => console.log('Pedido aceptado:', req.id),
      error: (err) => console.error('Error RFC 7807:', GeneratorService.formatProblem(err))
    });
  }
}
```

### 3.2. Configuración del Interceptor de Trazabilidad W3C
En `main.ts` de la aplicación consumidora:

```typescript
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { bootstrapApplication } from '@angular/platform-browser';
import { AppComponent } from './app/app.component';
import { tracingInterceptor } from './app/services/tracing.interceptor';

bootstrapApplication(AppComponent, {
  providers: [
    provideHttpClient(withInterceptors([tracingInterceptor])),
  ],
});
```

---

## 4. Matriz de Cumplimiento de Criterios de Aceptación (CA)

| Criterio | Estado | Evidencia de Cumplimiento |
|---|:---:|---|
| **CA1:** Reproducción fiel de flujos | ✅ **CUMPLIDO** | Se migraron las 4 secciones y 8 flujos de `index.html`: Setup de modelo, solicitud, polling con intentos, revisión y edición de preguntas, fragmentos RAG, regeneración con límite de 3 y versionado. |
| **CA2:** Componentes standalone con I/O documentados | ✅ **CUMPLIDO** | 10 componentes standalone creados, documentados en esta ficha y en [`inventario-y-diseno-componentes-generador.md`](inventario-y-diseno-componentes-generador.md) con tipado estricto. |
| **CA3:** Manejo controlado de errores 400, 429 y 5xx | ✅ **CUMPLIDO** | Integrado en `GeneratorService` y `ProblemDetailCalloutComponent`. El botón de "Pedido inválido" verifica el 400 con violaciones; el 429 muestra tiempo de reintento (`retry_after`) sin duplicar envíos. |
| **CA4 (negativo):** No almacenar claves, prompts ni solución esperada | ✅ **CUMPLIDO** | Ningún componente guarda credenciales ni tokens en LocalStorage. La identidad se delega en el Gateway. Los prompts internos del sistema no se envían al cliente. |
| **CA5:** Ficha de uso para UX y otros equipos | ✅ **CUMPLIDO** | Esta ficha detalla catálogo, tablas de I/O, snippets de plantillas y guía de importación. |

---

## 5. Matriz de Pruebas Unitarias (Vitest)

Todos los componentes y servicios cuentan con su archivo `.spec.ts`:
- `generator.service.spec.ts` (pruebas de cliente HTTP, headers de idempotencia y mapeo de errores RFC 7807).
- `generator-dashboard.component.spec.ts` (inicialización de salud y modelos).
- `generation-request-form.component.spec.ts` (validación de sumas al 100% y parseo de documentos).
- `generation-status-card.component.spec.ts` (asignación de tonos ArcadeTone según ciclo de vida).
- `generation-request-history.component.spec.ts` (estados vacío y lista poblada).
- `draft-version-bar.component.spec.ts` (cambio de estados y bloqueo inmutable).
- `draft-question-card.component.spec.ts` (sincronización de campos y emisión de edición).
- `draft-question-list.component.spec.ts` (filtrado por pestañas).
- `problem-detail-callout.component.spec.ts` (formato de violaciones).
- `generator-health-bar.component.spec.ts` (tonos de salud).
- `generator-setup-card.component.spec.ts` (etiquetas de botón según aprovisionamiento).
