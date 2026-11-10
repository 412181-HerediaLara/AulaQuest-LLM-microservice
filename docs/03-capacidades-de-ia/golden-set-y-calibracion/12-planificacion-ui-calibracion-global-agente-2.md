# Agente de Planificación 2 — UI/UX y flujo de estado de la Calibración Global de Curso

> **Rol:** Agente de Planificación 2 del Frontend Workbench de `llm-service`.
> **Objeto:** diseñar la UI/UX y el flujo de estado (Angular 21 Standalone) para la
> **Calibración Global de Curso** del Tab *Calibration Cockpit*:
> (1) wizard de selección, (2) monitor de corrida en tiempo real y métricas PAR-14,
> (3) diálogo modal de activación en 2 pasos, y (4) especificación de `CalibrationStore`.
> **Rama:** `fix/auditoria-decisiones-sprint1/grupo-a-skills-resiliencia`.
> **Fecha:** 2026-10-04.
> **Complementa** (no reemplaza) a
> [`11 — Arquitectura del Frontend Workbench y Plan SDD`](11-arquitectura-workbench-frontend-plan-sdd-agente-5.md),
> que fija la app `labs/angular/llm-workbench`, los 5 tabs, los interceptores y las unidades `U04.*`.
> Este documento baja el detalle de **la calibración global** a nivel de componente, store y mock.
> **Límites:** no modifica contratos, migraciones, `pom.xml`, `AGENTS.md`, `.code_quality/`. Consume el
> **comportamiento real del backend** y reporta divergencias; no las "arregla". Nunca ejecuta `git push`.

## Índice

1. [Alcance, flujo global y precondiciones](#1-alcance-flujo-global-y-precondiciones)
2. [Arquitectura de componentes Angular 21 Standalone](#2-arquitectura-de-componentes-angular-21-standalone)
   - 2.1 [Árbol de la feature y rutas](#21-árbol-de-la-feature-y-rutas)
   - 2.2 [Wizard de selección: Rúbrica + Golden Set + Skills](#22-wizard-de-selección-rúbrica--golden-set--skills)
   - 2.3 [Monitor de corrida en tiempo real (polling progresivo, sin cancelar)](#23-monitor-de-corrida-en-tiempo-real-polling-progresivo-sin-cancelar)
   - 2.4 [Tablas y gráficos de métricas PAR-14](#24-tablas-y-gráficos-de-métricas-par-14)
   - 2.5 [Contratos HTTP exactos que consume la pantalla](#25-contratos-http-exactos-que-consume-la-pantalla)
3. [Diálogo modal de activación en 2 pasos](#3-diálogo-modal-de-activación-en-2-pasos)
   - 3.1 [Paso 1 — `POST /activate-preview`](#31-paso-1--post-activate-preview)
   - 3.2 [Paso 2 — `POST /activate`](#32-paso-2--post-activate)
   - 3.3 [Manejo del 409 por preview obsoleto y matriz de errores](#33-manejo-del-409-por-preview-obsoleto-y-matriz-de-errores)
4. [Especificación exacta de `CalibrationStore`](#4-especificación-exacta-de-calibrationstore)
   - 4.1 [Forma del estado (Signals, `computed`, `httpResource`, `linkedSignal`)](#41-forma-del-estado-signals-computed-httpresource-linkedsignal)
   - 4.2 [Código de referencia](#42-código-de-referencia)
   - 4.3 [Utilidad de polling progresivo](#43-utilidad-de-polling-progresivo)
   - 4.4 [Mock data para modo offline (Seed/Mock)](#44-mock-data-para-modo-offline-seedmock)
5. [Gates y divergencias contrato ↔ implementación](#5-gates-y-divergencias-contrato--implementación)
6. [Trazabilidad de decisiones](#6-trazabilidad-de-decisiones)

---

## 1. Alcance, flujo global y precondiciones

### 1.1 Flujo funcional (calibración global de curso, D-144/D-145)

```text
[ContextBar: curso 2222… activo]
        │
        ▼
TAB 4 · Calibration Cockpit  ──►  Pestaña "Calibración global"
  ┌─────────────────────────────────────────────────────────────────────────┐
  │ 1. WIZARD (selección unificada, D-144)                                    │
  │    Paso A  Rúbrica publicada del curso                                    │
  │    Paso B  Golden Set publicado (3–5 casos)                               │
  │    Paso C  Skills activas del curso (orden + estimación de contexto)      │
  │    Paso D  Revisión de perfil efectivo + presupuesto de tokens (D-153)    │
  │            └─ Iniciar corrida → POST /calibrations (Idempotency-Key) 202  │
  ├─────────────────────────────────────────────────────────────────────────┤
  │ 2. MONITOR en tiempo real                                                 │
  │    QUEUED → RUNNING(progress%) → PASSED | FAILED                          │
  │    (sin botón "Cancelar" — D-155; sin "Reintentar" automático — D-156)    │
  │    Grupo de estabilidad: 3 corridas (misma config, distinta semilla)      │
  ├─────────────────────────────────────────────────────────────────────────┤
  │ 3. MÉTRICAS PAR-14                                                        │
  │    MAE final ≤ 5  ∧  máx. error individual ≤ 10                           │
  │    Tabla por subcriterio (GET /calibrations/{runId}/metrics) + gráfico    │
  ├─────────────────────────────────────────────────────────────────────────┤
  │ 4. ACTIVACIÓN (sólo si STATE = PASSED)                                    │
  │    Modal 2 pasos: preview migrable/bloqueado → confirmar migración        │
  └─────────────────────────────────────────────────────────────────────────┘
```

### 1.2 Precondiciones duras (verificadas en el backend)

| # | Precondición | Evidencia (`archivo:línea`) | Efecto en UI |
|---|---|---|---|
| P-1 | Sólo una corrida **`PASSED`** puede activarse | `CalibrationWorkflowService.java:52-57` | El botón "Activar" se habilita sólo con `state === 'PASSED'` |
| P-2 | `POST /calibrations` exige `Idempotency-Key` | `CalibrationRunController.java:74-78`; `openapi:250` | El interceptor de idempotencia (`doc 11 §2.6`) debe emitirlo **estable** por formulario |
| P-3 | El **modelo candidato lo elige el servidor**; el caller no puede overridearlo | `CalibrationRunController.java:80-87,117-120` | El wizard **no** ofrece selector de modelo; muestra el target como dato read-only (o error 409/422 si falta) |
| P-4 | El Golden Set debe tener **≥ 3 casos** | `CalibrationRunService.java:22,119-121` | Validar en el Paso B antes de habilitar "Iniciar"; si el backend responde 400, mostrar `validation_error` |
| P-5 | Cada `POST /calibrations` crea **3 corridas** (grupo de estabilidad) y devuelve la primera | `CalibrationRunService.java:125-136` | El monitor debe seguir las 3 corridas del grupo, no sólo la devuelta |
| P-6 | La activación es **de un solo uso por token** y el token se **remueve antes de validar** | `CalibrationMigrationConfirmation.java:45-53` | Tras *cualquier* intento de `activate`, el token queda consumido: la UI debe re-pedir preview |
| P-7 | Sin calibración activa, `GET /active-calibration` responde **404** | `CourseEvaluationStatusController.java:47-55` | Tratar `404` como `null` (sin banner de error) |
| P-8 | El executor toma las skills activas del curso, **no** del body de la corrida | `RealCalibrationExecutor.java:196-199`; `EvaluatorSkillRepository.java:137-153` | El Paso C **no viaja en `POST /calibrations`**; ver Gate G-SKILLS |

### 1.3 Estados y umbrales (PAR-14)

Según `CalibrationMetrics.java:13-17,29-58` y
`08-maquina-de-estados…md:57-64`:

```text
QUEUED  -> RUNNING
RUNNING -> PASSED | FAILED
QUEUED  -> FAILED   (control automático antes de invocar)
RUNNING -> FAILED   (control automático durante la ejecución)

PASSED  ⇔  MAE_final ≤ 5  ∧  max_error_individual ≤ 10
```

- `PASSED`/`FAILED` son **terminales**. No hay cancelación manual (D-155) ni reintento automático
  (D-156): la UI **no pinta** ni implementa `CANCELLED`.
- Estados de falla: `failureCode` + `failureDetail` (`CalibrationRunRepository.java:809-815`).

---

## 2. Arquitectura de componentes Angular 21 Standalone

### 2.1 Árbol de la feature y rutas

Se respeta el molde `package-by-feature` de `doc 11 §2.1` y la propiedad de archivos `U04.*`
(`doc 11 §5.4.3`).

```text
src/app/features/calibration/
├─ models/
│  ├─ calibration.models.ts        # Run, StabilityGroup, ActivationPreview, CalibrationMetric,
│  │                               # ProblemDetail, enums RunState, FailureCode
│  └─ calibration.vm.ts            # view-models (chips, filas de métricas, presupuesto)
├─ data-access/
│  ├─ calibration-api.service.ts   # HttpClient tipado, sin estado (GET/POST)
│  └─ calibration-store.ts         # CalibrationStore (signals/computed/httpResource/linkedSignal)
├─ feature/
│  ├─ calibration-page.component.*        # raíz del tab; decide wizard | monitor según selección
│  ├─ calibration-wizard.component.*      # Wizard 4 pasos
│  └─ calibration-history.component.*     # lista de corridas + grupos de estabilidad
├─ ui/
│  ├─ resource-picker.component.*         # selector genérico (rúbrica / golden set) con estado
│  ├─ skill-selection.component.*         # skills activas + orden + estimador de contexto
│  ├─ effective-profile-preview.component.*
│  ├─ context-budget-meter.component.*
│  ├─ run-monitor.component.*             # timeline de estados + progreso
│  ├─ stability-group.component.*         # las 3 corridas del grupo, con maeSpread
│  ├─ metrics-table.component.*           # tabla por subcriterio + fila de totales PAR-14
│  ├─ metrics-chart.component.*           # SVG puro (sin dependencias)
│  ├─ failure-banner.component.*          # failureCode/failureDetail
│  └─ activation-dialog.component.*       # modal 2 pasos
├─ calibration.routes.ts
└─ **/*.spec.ts
```

Reglas de estilo obligatorias (`AGENTS.md §4.A`): standalone, `ChangeDetectionStrategy.OnPush`,
`input()`/`input.required()`/`output()`, `inject()`, `templateUrl`/`styleUrl` separados, `@if`/`@for
(track …)`/`@switch`/`@let` (nada de `*ngIf`/`*ngFor`).

Rutas (hijas, lazy):

```ts
// calibration.routes.ts
export const CALIBRATION_ROUTES: Routes = [
  { path: 'courses/:courseId/runs',              component: CalibrationPageComponent },
  { path: 'courses/:courseId/runs/:runId',       component: CalibrationPageComponent }, // deep-link
  { path: 'courses/:courseId/runs/:runId/activate', component: ActivationDialogComponent }, // modal ruteable
  { path: 'courses/:courseId/hierarchical/:challengeId', component: HierarchicalCalibrationComponent },
];
```

> El flujo global y el de subcalibración son **pantallas separadas** (D-145); este documento cubre sólo
> el global. La subcalibración queda en `U04.b2` (`doc 11 §5.4.3`).

### 2.2 Wizard de selección: Rúbrica + Golden Set + Skills

`CalibrationWizardComponent` es un contenedor OnPush que orquesta 4 pasos y delega a subcomponentes.

#### Paso A — Rúbrica publicada del curso

- Fuente: `GET /api/llm/courses/{courseId}/rubrics` (`RubricController`), filtrando en cliente
  `state === 'PUBLISHED'`.
- `ResourcePickerComponent` muestra tarjetas/lista con nombre, versión y estado; sólo permite elegir
  publicadas.
- Estado de error: 403 → banner de autorización; red caída → banner + reintento sin perder selección.

#### Paso B — Golden Set publicado

- Fuente: `GET /api/llm/courses/{courseId}/golden-sets`.
- Sólo `PUBLISHED` y con `cases.length >= 3` (P-4). El picker deshabilita sets `DRAFT`/`SUPERSEDED` y
  sets con < 3 casos, con motivo visible.
- Nota de contrato: `CourseGoldenSetVersion` puede no incluir `cases` en create/copy/next-version
  (`doc 11 §6.2-3`); el wizard debe pedir `GET /{versionId}` (o confiar en el listado) para contar casos
  antes de habilitar el inicio.

#### Paso C — Skills activas del curso (no viajan en el body)

- **Hecho verificado:** `CalibrationRunController.Request` sólo acepta `rubricVersionId` y
  `goldenSetVersionId` (`CalibrationRunController.java:120`); el executor resuelve las skills activas
  por curso (`RealCalibrationExecutor.java:196-199`).
- Por lo tanto el Paso C **muestra y ajusta la configuración efectiva de skills del curso** con:
  - `GET /api/llm/courses/{courseId}/evaluator-skill-usage` (activas/históricas) para poblar la lista;
  - `POST /api/llm/courses/{courseId}/evaluator-skill-attachments`
    (`VersionedSkillsController.java:359-368`, body `SkillAttachmentRequest{challengeId?, skillVersionIds[]}`)
    para **persistir** la selección ordenada antes de encolar la corrida;
  - `POST /api/llm/evaluator-skill-context/estimate?model=…` para la estimación en tiempo real (D-153).
- UI: lista reordenable (drag), checkbox de inclusión, chips con `enabled_by_default`/`is_active`, y
  medidor de tokens que se recalcula con `effect()` sobre la selección.
- **Gate G-SKILLS (§5):** si el alcance exige que las skills viajen en la **misma** solicitud de
  corrida (lectura literal de D-144), hoy no es posible sin cambio de contrato/backend. Se propone la
  ruta de attachments y se marca para decisión.

#### Paso D — Revisión de perfil efectivo y presupuesto

- Muestra el perfil resultante (rúbrica + GS + skills) y el estimador de contexto con `withinLimit`.
- El botón "Iniciar calibración" se habilita sólo si: A, B válidos; sin `problem`; `withinLimit`.
- Al iniciar: `startRun()` del store → `POST /calibrations` con `Idempotency-Key`. Respuesta **202** con
  el `Run` primario. Se navega a `…/runs/:runId` y arranca el polling.

```ts
// calibration-wizard.component.ts (extracto)
@Component({
  selector: 'wb-calibration-wizard',
  standalone: true,
  imports: [ResourcePickerComponent, SkillSelectionComponent, ContextBudgetMeterComponent,
            EffectiveProfilePreviewComponent, ProblemBannerComponent],
  templateUrl: './calibration-wizard.component.html',
  styleUrl: './calibration-wizard.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CalibrationWizardComponent {
  private readonly store = inject(CalibrationStore);
  readonly courseId = input.required<string>();
  readonly started = output<string>(); // runId
  readonly step = this.store.wizardStep;
  readonly canStart = this.store.canStartRun;
  readonly problem = this.store.problem;
  start(): void { this.store.startRun().subscribe(run => this.started.emit(run.id)); }
}
```

**Modo borrador (D-147):** el wizard persiste sus selecciones parciales en `sessionStorage` (no hay
endpoint de borrador de calibración global en el contrato real; se documenta como local). El borrador
**no** invoca al proveedor.

### 2.3 Monitor de corrida en tiempo real (polling progresivo, sin cancelar)

`RunMonitorComponent` recibe `runId` (input required) y consume `store.trackedRun()`.

#### Estrategia de polling

```text
t=0         GET /{runId}            (inmediato)
QUEUED      cada 1.5 s  (hasta 60 s)
RUNNING     cada 1.5 s  con jitter ±250 ms
> 60 s      backoff exponencial 1.5 → 3 → 6 s (tope 8 s)
PASSED      detener polling; habilitar métricas + activación
FAILED      detener polling; mostrar failureCode/failureDetail
```

- Implementado con `timer(0, interval)` + `switchMap(getRun)` + `takeWhile(!isTerminal)`
  (`doc 11 §2.5` propone 1500 ms). Se cancela en `DestroyRef` y se **pausa** cuando
  `document.visibilityState === 'hidden'` (se reanuda al volver).
- El `runId` pedido es el primario; el monitor además consulta
  `GET /calibrations/stability-groups` para ubicar el grupo y mostrar las **3 corridas** (P-5).
- Robustez: `404` de la corrida al recién iniciar se tolera con reintentos acotados; `5xx`/red se
  muestran en `ProblemBannerComponent` sin congelar la vista.

#### Reglas de UI (inviolables)

1. **No existe botón de cancelar.** D-155 (`08-…md:181-186`). Tampoco "reintentar automático"
   (D-156). La única acción ante `FAILED` es **"Iniciar nueva calibración"**, que vuelve al wizard y
   crea una corrida con **nuevo `runId`**.
2. El `state` se pinta con `StatusBadgeComponent`; `CANCELLED` **no** se mapea a ningún chip accionable
   (ver Gate G-STATE).
3. `progress` (0–100) se muestra en una barra; en `FAILED` se congela el último valor y se resalta el
   motivo.

```html
<!-- run-monitor.component.html (extracto) -->
@let run = trackedRun();
@switch (run.state) {
  @case ('QUEUED')  { <wb-status-badge tone="info">Encolada</wb-status-badge> }
  @case ('RUNNING') { <wb-status-badge tone="busy">Corriendo {{ run.progress }}%</wb-status-badge> }
  @case ('PASSED')  { <wb-status-badge tone="ok">Aprobada</wb-status-badge> }
  @case ('FAILED')  { <wb-status-badge tone="danger">Fallida</wb-status-badge> }
  @default          { <wb-status-badge tone="neutral">{{ run.state }}</wb-status-badge> }
}
@if (run.state === 'FAILED') { <wb-failure-banner [code]="run.failureCode" [detail]="run.failureDetail" /> }
<!-- NO HAY BOTÓN CANCELAR -->
<button type="button" class="btn-primary" [disabled]="!canActivate()" (click)="openActivation()">Activar</button>
```

### 2.4 Tablas y gráficos de métricas PAR-14

#### Fuentes

- `GET /api/llm/courses/{courseId}/calibrations/{runId}/metrics` →
  `CalibrationMetricsResponse { runId, metrics: CalibrationMetric[] }`
  (`CalibrationMetricsResponse.java:7`; `CalibrationMetric.java:7-8`).
- `CalibrationMetric` (por subcriterio): `{ runId, caseId, subcriterionId, humanScore, modelScore,
  absoluteError, threshold }`.
- El `Run` trae los agregados PAR-14: `maeFinal` y `maxIndividualError`
  (`CalibrationRunRepository.java:799-801,881-889`).

#### `MetricsTableComponent`

| Columna | Origen | Regla |
|---|---|---|
| Caso | `caseId` (etiqueta corta) | — |
| Subcriterio | `subcriterionId` | — |
| Score humano | `humanScore` | 0–100 |
| Score modelo | `modelScore` | 0–100 |
| Error absoluto | `absoluteError` | coloreado: `> threshold` en rojo |
| Umbral | `threshold` | referencia por fila |

Fila de cierre con los **dos** agregados PAR-14 (nunca un promedio por dimensión en reemplazo del
máximo individual — `doc 11 §6.3`):

```text
MAE final (ponderado)        = run.maeFinal             ✅/❌ vs 5
Máx. error individual        = run.maxIndividualError    ✅/❌ vs 10
Resultado                    = PASSED | FAILED
```

`computed` derivados:
- `metricsRows = computed(() => store.metrics().map(toRow))`
- `maePass = computed(() => (run.maeFinal ?? Infinity) <= 5)`
- `maxErrorPass = computed(() => (run.maxIndividualError ?? Infinity) <= 10)`
- `passed = computed(() => maePass() && maxErrorPass())` (coherente con `CalibrationMetrics.java:54-57`)

#### `MetricsChartComponent` (sin librerías externas)

Para no introducir dependencias (Gate G-CHARTS): **SVG puro generado por signals**.

1. **Barras por subcriterio**: eje Y = `absoluteError`, línea de referencia = `threshold` y línea
   global = 10. Datos = `metricsRows()`.
2. **Dispersión humano vs modelo** por caso: par de puntos por caso, diagonal `y=x` como referencia.
3. **Spread del grupo de estabilidad**: para cada corrida del grupo, `maeFinal`; el `maeSpread`
   (`CalibrationRunRepository.java:934-940`) se anota como texto.

`viewBox` responsivo, `role="img"`, `aria-label` descriptivo, colores por token de tema. La
exportación de datos a CSV/JSON queda fuera de alcance.

### 2.5 Contratos HTTP exactos que consume la pantalla

Base `app.api.private-path = /api/llm` (`application.yml:180`). `IK` = `Idempotency-Key`.

| Uso | Método | Path | Body / Params | Respuesta |
|---|---|---|---|---|
| Rúbricas del curso | GET | `/courses/{courseId}/rubrics` | — | `{items: RubricVersion[]}` |
| Golden Sets | GET | `/courses/{courseId}/golden-sets` | — | `{items: CourseGoldenSetVersion[]}` |
| Golden Set detalle | GET | `/courses/{courseId}/golden-sets/{versionId}` | — | `GoldenSetDetail` |
| Skills activas/uso | GET | `/courses/{courseId}/evaluator-skill-usage` | query (`limit`, `offset` opcionales) | `SkillUsageResponse[]` |
| Fijar skills del curso | POST | `/courses/{courseId}/evaluator-skill-attachments` | `{challengeId?, skillVersionIds[]}` | `SkillVersionResponse[]` |
| Estimar contexto | POST | `/evaluator-skill-context/estimate` | `?model=…` + map | `ContextBudgetEstimateResponse` |
| Iniciar corrida | POST | `/courses/{courseId}/calibrations` | `{rubricVersionId, goldenSetVersionId}` + **IK** | **202** `Run` |
| Listar corridas | GET | `/courses/{courseId}/calibrations` | — | `{items: Run[]}` |
| Corrida puntual (poll) | GET | `/courses/{courseId}/calibrations/{runId}` | — | `Run` |
| Grupos de estabilidad | GET | `/courses/{courseId}/calibrations/stability-groups` | — | `{items: StabilityGroup[]}` |
| Métricas | GET | `/courses/{courseId}/calibrations/{runId}/metrics` | — | `CalibrationMetricsResponse` |
| Preview de activación | POST | `/courses/{courseId}/calibrations/{runId}/activate-preview` | — | `ActivationPreview` |
| Activar | POST | `/courses/{courseId}/calibrations/{runId}/activate` | `{previewToken, challengeIds[]}` | `ActiveCalibration` |
| Calibración activa | GET | `/courses/{courseId}/active-calibration` | — | `ActiveCalibration` / **404** |
| Asignaciones | GET | `/courses/{courseId}/challenge-calibration-assignments` | — | `{items: ChallengeCalibrationAssignment[]}` |
| Pendientes | GET | `/courses/{courseId}/pending-evaluations` | — | `{items: PendingEvaluation[]}` |

`Run` (JSON plano por `@JsonUnwrapped`, `CalibrationRunRepository.java:822-919`):
`{ id, courseId, stage, state, progress, rubricVersionId, goldenSetVersionId, modelDeploymentId,
   maeFinal?, maxIndividualError?, reason, createdAt, finishedAt?, failureCode?, failureDetail?,
   expirationReason? }`.

`ActivationPreview` (`CalibrationActivationController.java:104-105`):
`{ previewToken, migrableChallengeIds[], lockedChallengeIds[] }`.

`ActiveCalibration` (`ActiveCalibration.java:5`): `{ courseId, calibrationRunId, activatedAt }`.

---

## 3. Diálogo modal de activación en 2 pasos

`ActivationDialogComponent` (standalone, ruteable o disparado por `output()`), con foco atrapado,
`Esc` para cerrar y `aria-modal="true"`. Sólo se abre si `state === 'PASSED'` (P-1). El flujo de dos
pasos existe para **impedir migraciones sin revisar** (`CalibrationActivationController.java:21-23`).

### 3.1 Paso 1 — `POST /activate-preview`

1. Al abrir, el store llama `previewActivation()` → `POST /{runId}/activate-preview` (sin body).
2. El backend calcula migrables vs bloqueados según `locked_at` (`ChallengeCalibrationAssignmentRepository.java:54-81`)
   y emite `previewToken` vía `CalibrationMigrationConfirmation.issue(...)`
   (`CalibrationActivationController.java:69-76`; TTL 600 s, `CalibrationMigrationConfirmation.java:14-37`).
3. Respuesta → estado del modal:

```ts
readonly preview = signal<ActivationPreview | null>(null);
readonly migrable = computed(() => preview()?.migrableChallengeIds ?? []);
readonly locked   = computed(() => preview()?.lockedChallengeIds ?? []);
readonly selected = linkedSignal<string[]>({                 // se re-inicializa por token
  source: () => preview()?.previewToken ?? null,
  computation: () => [...this.migrable()],                   // por defecto: todos los migrables
});
```

4. UI de la lista:
   - **Migrables:** checkbox por desafío, seleccionados por defecto; contador "N de M".
   - **Bloqueados:** fila deshabilitada con ícono de candado y motivo "primer intento ya calificado;
     no se migra" (`doc 08 §2`: una asociación bloqueada nunca se migra).
   - Las etiquetas de desafío dependen de un catálogo externo (Gate G-CHALLENGE); si no está
     disponible, se muestra el UUID abreviado con `title` completo.
5. El `previewToken` **no se muestra** al usuario; vive sólo en el store.

### 3.2 Paso 2 — `POST /activate`

1. El usuario confirma; el store envía `{ previewToken, challengeIds: selected }`.
2. El backend: consume el token → `confirmations.consume(...)` valida curso+carrera+subconjunto
   (`CalibrationMigrationConfirmation.java:45-55`); activa (`CalibrationWorkflowService.activate`) y
   hace la migración real (`CalibrationActivationService.java:58-82`), todo en **una transacción**.
3. 200 `ActiveCalibration` → éxito: refrescar `active-calibration` y `challenge-calibration-assignments`,
   cerrar el modal y mostrar toast "Calibración activada · N desafíos migrados".
4. El rechazo de asociaciones bloqueadas es total: **sin migraciones parciales** (`doc 08 §2`).

### 3.3 Manejo del 409 por preview obsoleto y matriz de errores

`CalibrationMigrationConfirmation.consume` lanza `IllegalStateException("Confirmación de migración
inválida")` (token inexistente/expirado/curso o corrida distintos/selección con un id no migrable).
`ApiExceptionHandler` mapea `IllegalStateException` a **409** con
`code = CalibrationProblemDetails.code(...)` → como el mensaje no matchea
`(CALIBRATION|SUBCALIBRATION)_[A-Z0-9_]+`, devuelve **`GENERIC_ERROR`** con `detail` = el mensaje
(`ApiExceptionHandler.java:239-247`; `CalibrationProblemDetails.java:5-16`). Otra fuente de 409:
`workflow.activate` cuando la corrida no está `PASSED` (mensaje "Only a passed calibration can be
activated").

**Regla de UI clave:** un 409 de activación **invalida el preview**; como el token ya fue removido
(P-6), la UI debe: cerrar el paso 2 → volver al paso 1 → **re-ejecutar `activate-preview`** → que el
docente revise la lista actualizada y reconfirme. Nunca reintentar `activate` con el mismo token.

```ts
// activation-dialog.component.ts (manejo de error)
confirm(): void {
  this.store.activate([...this.store.selectedMigrableIds()]).subscribe({
    next: active => this.done.emit(active),
    error: (problem: ProblemDetail) => {
      this.store.invalidatePreview();          // token consumido: forzar re-preview
      if (problem.status === 409) {
        this.mode.set('preview');              // volver al paso 1
        this.reloadPreview();                  // re-pedir /activate-preview
        this.conflict.set('El estado de la calibración cambió. Revisá la nueva lista y confirmá de nuevo.');
      }
    },
  });
}
```

Matriz de errores del modal:

| Situación | HTTP | `code` esperado | Acción de UI |
|---|---|---|---|
| Preview obsoleto / token expirado / id bloqueado | 409 | `GENERIC_ERROR` (+ `detail`) | Volver al paso 1, re-preview, aviso de conflicto |
| Corrida dejó de estar `PASSED` | 409 | `GENERIC_ERROR` | Cerrar modal; refrescar corrida; si `FAILED`, ofrecer nueva calibración |
| Sin autorización docente | 403 | `forbidden` | Banner; deshabilitar acciones |
| Corrida no existe en el curso | 404 | `not_found` | Banner; volver a la lista |
| Red caída / gateway | 5xx / 503 | `provider_unavailable` / otro | Banner + reintento manual (mismo `X-Request-Id`), sin perder selección |

---

## 4. Especificación exacta de `CalibrationStore`

`CalibrationStore` es `@Injectable({ providedIn: 'root' })`, único dueño del estado del flujo global,
sin librería externa. Consume `CalibrationApiService` (sin estado) y `WorkbenchContextStore`.

### 4.1 Forma del estado (Signals, `computed`, `httpResource`, `linkedSignal`)

| Miembro | Tipo Angular | Origen / derivación |
|---|---|---|
| `courseId` | `computed` | `ctx.courseId()` |
| `rubrics` | `httpResource<RubricPage>` | `GET /courses/{courseId}/rubrics`; filtra `PUBLISHED` |
| `goldenSets` | `httpResource<CourseGoldenSetPage>` | `GET /courses/{courseId}/golden-sets` |
| `skillUsage` | `httpResource<SkillUsageResponse[]>` | `GET /courses/{courseId}/evaluator-skill-usage` |
| `budgetEstimate` | `httpResource<ContextBudgetEstimateResponse>` | `POST /evaluator-skill-context/estimate` (request reactivo) |
| `selectedRubricId` | `signal<string \| null>` | Paso A |
| `selectedGoldenSetId` | `signal<string \| null>` | Paso B |
| `selectedSkillVersionIds` | `signal<string[]>` | Paso C (orden) |
| `wizardStep` | `linkedSignal<number>` | se resetea si cambia la selección |
| `canStartRun` | `computed` | A+B válidos ∧ `withinLimit` ∧ sin `problem` |
| `runs` | `httpResource<CalibrationPage>` | `GET /courses/{courseId}/calibrations` |
| `stabilityGroups` | `httpResource<StabilityPage>` | `GET …/stability-groups` |
| `trackedRunId` | `signal<string \| null>` | runId primario a monitorear |
| `trackedRun` | `httpResource<Run>` | `GET …/calibrations/{trackedRunId}` (polling) |
| `runState` | `computed<RunState>` | `trackedRun()?.state` |
| `isTerminal` | `computed<boolean>` | `PASSED \| FAILED` |
| `canActivate` | `computed<boolean>` | `runState() === 'PASSED'` |
| `metrics` | `httpResource<CalibrationMetricsResponse>` | `GET …/{runId}/metrics` (cuando `PASSED`) |
| `metricsRows` | `computed<MetricRow[]>` | proyección de `metrics()` |
| `maePass` / `maxErrorPass` | `computed<boolean>` | ≤ 5 / ≤ 10 |
| `activeCalibration` | `httpResource<ActiveCalibration \| null>` | `GET /active-calibration` (404 → `null`) |
| `preview` | `signal<ActivationPreview \| null>` | de `previewActivation()` |
| `selectedMigrableIds` | `linkedSignal<ActivationPreview \| null, Set<string>>` | se re-inicializa con cada `previewToken` |
| `problem` | `signal<ProblemDetail \| null>` | error normalizado |
| `activating` | `signal<boolean>` | envío en curso |

### 4.2 Código de referencia

```ts
// models/calibration.models.ts
export type RunState = 'QUEUED' | 'RUNNING' | 'PASSED' | 'FAILED';

export interface Run {
  id: string;
  courseId: string;
  stage: 'COURSE' | 'PLATFORM';
  state: RunState;
  progress: number;
  rubricVersionId: string;
  goldenSetVersionId: string;
  modelDeploymentId: string;
  maeFinal?: number | null;
  maxIndividualError?: number | null;
  reason: string;
  createdAt: string;
  finishedAt?: string | null;
  failureCode?: string | null;
  failureDetail?: string | null;
  expirationReason?: string | null;
}

export interface ActivationPreview {
  previewToken: string;
  migrableChallengeIds: string[];
  lockedChallengeIds: string[];
}
export interface ActivationInput { previewToken: string; challengeIds: string[]; }
export interface CalibrationMetric {
  runId: string; caseId: string; subcriterionId: string;
  humanScore: number; modelScore: number; absoluteError: number; threshold: number;
}
export interface CalibrationMetricsResponse { runId: string; metrics: CalibrationMetric[]; }
export interface ActiveCalibration { courseId: string; calibrationRunId: string; activatedAt: string; }
```

```ts
// data-access/calibration-api.service.ts
@Injectable({ providedIn: 'root' })
export class CalibrationApiService {
  private readonly http = inject(HttpClient);
  private readonly base = inject(WORKBENCH_BASE_URL); // '/api/llm'

  private course(courseId: string) { return `${this.base}/courses/${courseId}`; }

  listRubrics(courseId: string) { return this.http.get<RubricPage>(`${this.course(courseId)}/rubrics`); }
  listGoldenSets(courseId: string) { return this.http.get<CourseGoldenSetPage>(`${this.course(courseId)}/golden-sets`); }
  listSkillUsage(courseId: string) { return this.http.get<SkillUsageResponse[]>(`${this.course(courseId)}/evaluator-skill-usage`); }
  attachSkills(courseId: string, body: SkillAttachmentRequest) {
    return this.http.post<SkillVersionResponse[]>(`${this.course(courseId)}/evaluator-skill-attachments`, body);
  }
  estimateContext(model: string, body: Record<string, string>) {
    return this.http.post<ContextBudgetEstimateResponse>(`${this.base}/evaluator-skill-context/estimate`, body, { params: { model } });
  }
  listRuns(courseId: string) { return this.http.get<CalibrationPage>(`${this.course(courseId)}/calibrations`); }
  getRun(courseId: string, runId: string) {
    return this.http.get<Run>(`${this.course(courseId)}/calibrations/${runId}`);
  }
  stabilityGroups(courseId: string) {
    return this.http.get<StabilityPage>(`${this.course(courseId)}/calibrations/stability-groups`);
  }
  metrics(courseId: string, runId: string) {
    return this.http.get<CalibrationMetricsResponse>(`${this.course(courseId)}/calibrations/${runId}/metrics`);
  }
  startRun(courseId: string, body: CalibrationInput) {
    return this.http.post<Run>(`${this.course(courseId)}/calibrations`, body,
      { context: markIdempotent() as never }); // el interceptor agrega Idempotency-Key
  }
  previewActivation(courseId: string, runId: string) {
    return this.http.post<ActivationPreview>(`${this.course(courseId)}/calibrations/${runId}/activate-preview`, {});
  }
  activate(courseId: string, runId: string, body: ActivationInput) {
    return this.http.post<ActiveCalibration>(`${this.course(courseId)}/calibrations/${runId}/activate`, body);
  }
  activeCalibration(courseId: string) {
    return this.http.get<ActiveCalibration>(`${this.course(courseId)}/active-calibration`);
  }
}
```

```ts
// data-access/calibration-store.ts
@Injectable({ providedIn: 'root' })
export class CalibrationStore {
  private readonly api = inject(CalibrationApiService);
  private readonly ctx = inject(WorkbenchContextStore);
  private readonly destroy = inject(DestroyRef);

  readonly courseId = computed(() => this.ctx.courseId());

  // ── Recursos de lectura (httpResource reactivo a courseId) ──────────────────
  readonly rubrics = httpResource<RubricPage>(
    () => `${this.base()}/${this.courseId()}/rubrics`, { defaultValue: { items: [] } });
  readonly goldenSets = httpResource<CourseGoldenSetPage>(
    () => `${this.base()}/${this.courseId()}/golden-sets`, { defaultValue: { items: [] } });
  readonly skillUsage = httpResource<SkillUsageResponse[]>(
    () => `${this.base()}/${this.courseId()}/evaluator-skill-usage`, { defaultValue: [] });

  readonly publishedRubrics = computed(
    () => this.rubrics.value().items.filter(r => r.state === 'PUBLISHED'));
  readonly publishedGoldenSets = computed(
    () => this.goldenSets.value().items
      .filter(s => s.state === 'PUBLISHED' && (s.cases?.length ?? 0) >= 3));

  // ── Selección del wizard ────────────────────────────────────────────────────
  readonly selectedRubricId = signal<string | null>(null);
  readonly selectedGoldenSetId = signal<string | null>(null);
  readonly selectedSkillVersionIds = signal<string[]>([]);
  readonly attachedSkills = signal<SkillVersionResponse[]>([]);

  readonly budgetEstimate = httpResource<ContextBudgetEstimateResponse>(() => ({
    url: `${this.base()}/evaluator-skill-context/estimate`,
    method: 'POST',
    params: { model: this.ctx.evaluatorModel() },
    body: { skillVersionIds: this.selectedSkillVersionIds().join(',') },
  }));

  readonly withinLimit = computed(() => this.budgetEstimate.value()?.withinLimit ?? true);

  readonly selectionsComplete = computed(() =>
    !!this.selectedRubricId() && !!this.selectedGoldenSetId());

  readonly canStartRun = computed(() =>
    this.selectionsComplete() && this.withinLimit() && this.problem() === null);

  // ── Wizard step (se resetea al cambiar la selección) ────────────────────────
  readonly wizardStep = linkedSignal<number, string>({
    source: () => `${this.selectedRubricId()}|${this.selectedGoldenSetId()}`,
    computation: (_source, previous) =>
      previous?.value === undefined ? 0 : Math.min(previous.value, 2),
  });

  // ── Corridas ────────────────────────────────────────────────────────────────
  readonly runs = httpResource<CalibrationPage>(
    () => `${this.base()}/${this.courseId()}/calibrations`, { defaultValue: { items: [] } });
  readonly stabilityGroups = httpResource<StabilityPage>(
    () => `${this.base()}/${this.courseId()}/calibrations/stability-groups`, { defaultValue: { items: [] } });

  readonly trackedRunId = signal<string | null>(null);
  readonly trackedRun = httpResource<Run>(
    () => this.trackedRunId()
      ? `${this.base()}/${this.courseId()}/calibrations/${this.trackedRunId()}`
      : undefined);

  readonly runState = computed<RunState | null>(() => this.trackedRun.value()?.state ?? null);
  readonly isTerminal = computed(() => this.runState() === 'PASSED' || this.runState() === 'FAILED');
  readonly canActivate = computed(() => this.runState() === 'PASSED');

  readonly trackedGroup = computed(() => {
    const id = this.trackedRunId();
    return this.stabilityGroups.value().items.find(g => g.runs.some(r => r.id === id)) ?? null;
  });

  // ── Métricas (sólo al aprobar) ──────────────────────────────────────────────
  readonly metrics = httpResource<CalibrationMetricsResponse>(
    () => (this.canActivate() && this.trackedRunId())
      ? `${this.base()}/${this.courseId()}/calibrations/${this.trackedRunId()}/metrics`
      : undefined);

  readonly metricsRows = computed<MetricRow[]>(() => {
    const run = this.trackedRun.value();
    return (this.metrics.value()?.metrics ?? []).map(m => ({
      caseId: m.caseId, subcriterionId: m.subcriterionId,
      human: m.humanScore, model: m.modelScore,
      error: m.absoluteError, threshold: m.threshold, over: m.absoluteError > m.threshold,
    })).map(row => ({ ...row, maeFinal: run?.maeFinal ?? null }));
  });
  readonly maePass = computed(() => (this.trackedRun.value()?.maeFinal ?? Infinity) <= 5);
  readonly maxErrorPass = computed(() => (this.trackedRun.value()?.maxIndividualError ?? Infinity) <= 10);
  readonly passed = computed(() => this.maePass() && this.maxErrorPass());

  // ── Calibración activa (404 => null, ver interceptor) ──────────────────────
  readonly activeCalibration = httpResource<ActiveCalibration | null>(
    () => `${this.base()}/${this.courseId()}/active-calibration`, { defaultValue: null });

  // ── Activación ──────────────────────────────────────────────────────────────
  readonly preview = signal<ActivationPreview | null>(null);
  readonly migrable = computed(() => this.preview()?.migrableChallengeIds ?? []);
  readonly locked = computed(() => this.preview()?.lockedChallengeIds ?? []);
  readonly selectedMigrableIds = linkedSignal<ActivationPreview | null, Set<string>>({
    source: () => this.preview(),
    computation: (_preview, _previous) => new Set(this.migrable()),
  });
  toggleMigrable(id: string): void {
    const next = new Set(this.selectedMigrableIds());
    next.has(id) ? next.delete(id) : next.add(id);
    this.selectedMigrableIds.set(next);
  }
  readonly activating = signal(false);
  readonly problem = signal<ProblemDetail | null>(null);

  // ── Comandos ────────────────────────────────────────────────────────────────
  startRun(): Observable<Run> {
    return this.api.startRun(this.courseId(), {
      rubricVersionId: this.selectedRubricId()!,
      goldenSetVersionId: this.selectedGoldenSetId()!,
    }).pipe(
      tap(run => { this.trackedRunId.set(run.id); this.wizardStep.set(3); this.watchRun(); }),
      catchError(err => { this.problem.set(toProblem(err)); return throwError(() => err); }),
    );
  }

  attachSelectedSkills(): Observable<SkillVersionResponse[]> {
    return this.api.attachSkills(this.courseId(), {
      skillVersionIds: this.selectedSkillVersionIds(),
    }).pipe(tap(list => this.attachedSkills.set(list)));
  }

  previewActivation(): void {
    const runId = this.trackedRunId();
    if (!runId) { return; }
    this.problem.set(null);
    this.api.previewActivation(this.courseId(), runId).subscribe({
      next: p => this.preview.set(p),
      error: err => this.problem.set(toProblem(err)),
    });
  }

  invalidatePreview(): void { this.preview.set(null); }

  activate(ids: string[]): Observable<ActiveCalibration> {
    const runId = this.trackedRunId()!;
    const token = this.preview()?.previewToken;
    if (!token) { return throwError(() => new Error('preview_token_missing')); }
    this.activating.set(true);
    return this.api.activate(this.courseId(), runId, { previewToken: token, challengeIds: ids }).pipe(
      tap(() => { this.activating.set(false); this.invalidatePreview();
        this.activeCalibration.reload(); this.stabilityGroups.reload(); }),
      catchError(err => { this.activating.set(false); this.problem.set(toProblem(err)); return throwError(() => err); }),
    );
  }

  private watchRun(): void {
    const runId = this.trackedRunId();
    if (!runId) { return; }
    pollRun(runId, {
      fetch: id => this.api.getRun(this.courseId(), id),
      isTerminal: run => run.state === 'PASSED' || run.state === 'FAILED',
      onTick: run => this.trackedRun.set(run),
    }).pipe(takeUntilDestroyed(this.destroy)).subscribe({
      next: run => { if (run.state === 'PASSED') { this.metrics.reload(); } },
    });
  }
}
```

> **Nota `linkedSignal`:** la firma estable es `linkedSignal({ source, computation })` y `computation`
> recibe `(source, previous)`. Para `selectedMigrableIds`, `source` es el objeto `preview` completo, de
> modo que **cada nuevo preview (token nuevo) re-inicializa la selección** y no arrastra ids de un
> preview obsoleto. `activate(...)` siempre envía `[...selectedMigrableIds()]` como subconjunto de
> `migrableChallengeIds`.

Tras un `PASSED`, un `effect()` dispara `metrics.reload()`; para `FAILED`, ningún recurso de métricas se
consulta.

### 4.3 Utilidad de polling progresivo

```ts
// core/util/poll-run.ts
export interface PollOptions<T> {
  fetch: (runId: string) => Observable<T>;
  isTerminal: (value: T) => boolean;
  onTick?: (value: T) => void;
  startIntervalMs?: number;   // 1500
  slowAfterMs?: number;       // 60000
  maxIntervalMs?: number;     // 8000
}

export function pollRun<T>(runId: string, opts: PollOptions<T>): Observable<T> {
  const start = opts.startIntervalMs ?? 1500;
  const slowAfter = opts.slowAfterMs ?? 60_000;
  const max = opts.maxIntervalMs ?? 8000;
  const t0 = Date.now();
  return timer(0, start).pipe(
    switchMap(() => opts.fetch(runId)),
    tap(v => opts.onTick?.(v)),
    takeWhile(v => !opts.isTerminal(v), true),
    // backoff: a partir de slowAfter, se espacian los ticks (implementado con repeat/expand real)
  );
}
```

Requisitos del polling: cancelación con `takeUntilDestroyed`, pausa en pestaña oculta, jitter para
evitar thundering herd, y tope de reintentos de red con banner (no bucle infinito).

### 4.4 Mock data para modo offline (Seed/Mock)

El `mockBackendInterceptor` (`doc 11 §2.6`) corta antes de la red y devuelve fixtures deterministas.
Se reutilizan las constantes de `WorkbenchCalibrationSeed.java:22-37,70-98` y el catálogo real:

| Rol | Valor (semilla) |
|---|---|
| `courseId` | `22222222-2222-2222-2222-222222222222` |
| Actor | `11111111-1111-1111-1111-111111111111` |
| Rúbricas publicadas | `Exigente`, `Normal`, `Permisiva` |
| Golden Sets publicados | `Predominio excelente`, `Distribución equilibrada`, `Predominio regular` (5 casos c/u) |

Fixtures nuevas a definir en `data/mock/fixtures.calibration.ts`:

1. **`RUNS`** — una corrida por estado:
   - `QUEUED` con `progress: 0`;
   - `RUNNING` con `progress: 40`;
   - `PASSED` con `maeFinal: 3.6`, `maxIndividualError: 8` (aprueba PAR-14);
   - `FAILED` con `failureCode: 'MALFORMED_MODEL_RESPONSE'` y
     `failureDetail: 'El modelo respondió, pero no devolvió los cinco puntajes enteros requeridos.'`
     (copia literal de `RealCalibrationExecutor.java:277-280`).
2. **`STABILITY_GROUP`** — 3 corridas con distinta semilla, `maeSpread: 0.42`, para el panel de grupo.
3. **`METRICS`** — 5 casos × 5 dimensiones = 25 `CalibrationMetric` con `subcriterionId` bandera
   (`AUTONOMY, CLARITY, PROGRESSION, COMPLIANCE, EFFICIENCY`), un caso con `absoluteError: 12 >
   threshold: 10` para ejercitar la fila "fuera de rango".
4. **`ACTIVATION_PREVIEW`** — 2 migrables + 1 bloqueado:
   ```json
   {
     "previewToken": "mock-preview-3f2a",
     "migrableChallengeIds": ["ch-pila-01", "ch-tree-02"],
     "lockedChallengeIds":  ["ch-rec-01"]
   }
   ```
5. **Simulación de progreso determinista:** el mock avanza `QUEUED→RUNNING→PASSED` según un contador
   de invocaciones (no `Date.now()`), para tests reproducibles; cada `getRun` incrementa el tick.
6. **Simulación del 409 obsoleto:** endpoint conmutable en el mock-router:
   - `activate` con token `mock-preview-3f2a` → **200** `ActiveCalibration`;
   - token `mock-stale` → **409** `ProblemDetail { status: 409, code: 'GENERIC_ERROR',
     detail: 'Confirmación de migración inválida' }` para probar la recuperación del modal.
7. **404 de `active-calibration`** por defecto (curso sin calibración activa) → `null` en el store.
8. **Latencia simulada** (`delay`) configurable por fixture para probar `loading`/`error`.

El conmutador Live/Mock vive en `WorkbenchContextStore` (`doc 11 §2.1`), persistido en
`sessionStorage`; **no requiere rebuild**.

---

## 5. Gates y divergencias contrato ↔ implementación

| Gate | Hallazgo | Evidencia | Propuesta / decisión requerida |
|---|---|---|---|
| **G-SKILLS** | `POST /calibrations` **no** acepta skills; el executor usa las skills activas del curso | `CalibrationRunController.java:120`; `RealCalibrationExecutor.java:196-199` | Persistir la selección con `POST /evaluator-skill-attachments` **antes** de encolar y reflejar el set efectivo en el Paso C. ¿Se acepta, o se requiere cambio de contrato para leer D-144 al pie de la letra? |
| **G-CHALLENGE** | `ActivationPreview` sólo devuelve `UUID[]`; `llm-service` no replica el catálogo de desafíos (D-159) | `CalibrationActivationController.java:104-105`; `doc 08 §0` | ¿La UI resuelve nombres vía `courses-service`/Gateway, o muestra UUID abreviado en el Workbench? |
| **G-STATE** | El contrato incluye `CANCELLED` y el `CalibrationStateMachine` aún permite `→ CANCELLED`; D-155 prohíbe cancelación | `openapi:1073`; `CalibrationStateMachine.java:47-53`; `doc 08 §1.1,§3.1` | La UI **no** ofrece cancelar y mapea `CANCELLED`/desconocidos a estado neutral sin acción. Confirmar deprecación del enum. |
| **G-IK-PREVIEW** | El contrato lista `Idempotency-Key` en `activate-preview`/`activate`, pero el controller no la exige/usa | `openapi:265-277`; `CalibrationActivationController.java:69-96` | No apoyarse en idempotencia de activación (token ya es de un solo uso). El interceptor **no** agrega el header en estas rutas. |
| **G-CONFLICT-CODE** | El 409 de preview obsoleto devuelve `code = GENERIC_ERROR`, no un código específico | `ApiExceptionHandler.java:239-247`; `CalibrationProblemDetails.java:5-16` | La UI distingue por `status === 409` + `detail`, sin asumir `code` estructurado. |
| **G-CHARTS** | No hay librería de gráficos aprobada (`AGENTS.md §3` exige consultar nuevas dependencias) | `AGENTS.md §3.3` | Gráficos en **SVG puro** por signals (cero dependencias). Confirmar o aprobar librería. |
| **G-STABILITY** | `POST /calibrations` crea 3 corridas y devuelve 1 | `CalibrationRunService.java:125-136` | El monitor muestra el grupo completo; el runId primario guía el polling. Confirmar semántica de "corrida iniciada" para el docente. |

---

## 6. Trazabilidad de decisiones

| Decisión | Qué define | Dónde se refleja en este diseño |
|---|---|---|
| **D-144** | Selección unificada de recursos por formulario | Wizard 4 pasos (§2.2) |
| **D-145** | Flujos separados curso/desafío | Rutas del tab; subcalibración fuera de alcance (§2.1) |
| **D-147/D-148** | Borrador persistente y privado | Persistencia local del wizard; no invoca proveedor (§2.2) |
| **D-153** | Estimación visible de presupuesto de contexto | Paso C/D + `budgetEstimate` (§4.1) |
| **D-155** | Sin cancelación manual | Monitor sin botón cancelar (§2.3) |
| **D-156** | Sin reintento automático | `FAILED` ⇒ "Iniciar nueva calibración" (§2.3) |
| **D-137** | Concurrencia optimista al activar | 409 de activación ⇒ re-preview y rebase (§3.3) |
| **D-155/D-156/D-158** | Reglas operativas de corrida | Monitor y códigos de falla (§1.3, §2.3) |
| **D-159** | LLM sólo persiste IDs de desafíos | Gate G-CHALLENGE (§5) |
| **D-161** | Tres agregados y preview fijado por token | Modal 2 pasos + token de un solo uso (§3) |
| **PAR-14** | `MAE ≤ 5 ∧ error individual ≤ 10` | `maePass`/`maxErrorPass`/`passed` (§2.4, §4.2) |

### Fuentes consultadas

- `docs/03-capacidades-de-ia/golden-set-y-calibracion/{06,08,09,11}.md`.
- Código: `CalibrationActivationController.java`, `CalibrationRunController.java`,
  `CalibrationMigrationConfirmation.java`, `CalibrationActivationPreviewService.java`,
  `CalibrationActivationService.java`, `CalibrationWorkflowService.java`, `CalibrationRunService.java`,
  `CalibrationMetricsService.java`, `RealCalibrationExecutor.java`, `CalibrationMetrics.java`,
  `CalibrationStateMachine.java`, `CalibrationRunRepository.java`,
  `ChallengeCalibrationAssignmentRepository.java`, `ApiExceptionHandler.java`,
  `CalibrationProblemDetails.java`, `VersionedSkillsController.java`, `EvaluatorSkillRepository.java`,
  `WorkbenchCalibrationSeed.java`.
- Contratos: `docs/contracts/llm-service.openapi.yaml`.
