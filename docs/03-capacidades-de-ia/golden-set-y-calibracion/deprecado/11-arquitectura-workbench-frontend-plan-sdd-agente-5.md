# Agente 5 — Arquitectura del Frontend Workbench y Plan de Implementación SDD

> **Rol:** Agente 5 de OpenCode — Arquitectura del Workbench Frontend y Plan de Implementación SDD.
> **Objeto:** diseñar la arquitectura completa del **FRONTEND WORKBENCH** de `llm-service` y estructurar
> el **PLAN DE IMPLEMENTACIÓN SDD** (Specification-Driven Development, directivas de
> `project-us-orchestrator`) para probar y operar el backend de Calibración (Rúbricas, Golden Sets,
> Skills, Calibración y Shadow/Modelos).
> **Rama de trabajo:** `fix/auditoria-decisiones-sprint1/grupo-a-skills-resiliencia`.
> **Fecha:** 2026-10-04.
> **Organización:** sigue `project-us-orchestrator` (`SKILL.md` + `decomposition.md`,
> `worker-roles.md`, `scheduler.md`, `sdd-artifacts.md`, `tpi-llm.md`).

## Índice

1. [Punto de partida y restricciones duras](#1-punto-de-partida-y-restricciones-duras)
2. [Arquitectura del Frontend Workbench](#2-arquitectura-del-frontend-workbench)
   - 2.1 Estructura de carpetas
   - 2.2 Componentes standalone y shell
   - 2.3 Routing
   - 2.4 Servicios HTTP tipados estricto
   - 2.5 Gestión de estado con Signals/`computed`
   - 2.6 Interceptores de seguridad y correlación
3. [Modos de ejecución: Live y Seed/Mock](#3-modos-de-ejecución-live-y-seedmock)
4. [Mapa de navegación y vistas del Workbench (5 tabs)](#4-mapa-de-navegación-y-vistas-del-workbench-5-tabs)
5. [Plan de Implementación SDD](#5-plan-de-implementación-sdd)
   - 5.1 Historia de Usuario y criterios de aceptación
   - 5.2 Partición en Unidades de Trabajo (contrato primero)
   - 5.3 Grafo de dependencias (DAG), carriles y camino crítico
   - 5.4 Tablas de trazabilidad
   - 5.5 Gates previstos y preguntas al usuario
   - 5.6 Estrategia de verificación y Quality Gate
6. [Anexos: contrato HTTP consumido, divergencias y hallazgos](#6-anexos)

---

## 1. Punto de partida y restricciones duras

### 1.1 Hecho fundacional

En este checkout **no existe el frontend**. `find . -name package.json` no devuelve nada; no hay
`labs/angular/llm-workbench/`. El reporte hermano `docs/03-capacidades-de-ia/golden-set-y-calibracion/10-reporte-workbench-golden-sets-agente-2.md:26-28`
lo confirma: *"No existe una GUI en este checkout. El README referencia `labs/angular/llm-workbench/` (Angular 21
de referencia), pero la carpeta no está presente en esta rama."*

Por lo tanto la arquitectura de §2–§4 **diseña una aplicación Angular 21 nueva**, `labs/angular/llm-workbench`,
que vive en su propio repositorio/carpeta y consume `/api/llm` de `llm-service`. No se toca `pom.xml`,
ni Flyway, ni `docs/contracts/**` (el backend es la fuente de verdad y se consume tal cual).

### 1.2 Contrato y stack reales (verificados en este checkout)

| Hecho | Evidencia (`archivo:línea`) |
|---|---|
| Prefijo privado `app.api.private-path: /api/llm`; puerto `8086` | `app/src/main/resources/application.yml:180,2` |
| El servicio **no valida JWT**: la identidad sale de headers `X-*` del Gateway | `SecurityConfig.java:15`, `GatewayIdentityFilter.java:20-22` |
| Correlación: `X-Request-Id` se preserva o se genera; `traceparent` W3C se propaga al MDC | `RequestCorrelationFilter.java:64-78` |
| Modo workbench: bypass de identidad con `ROLE_WORKBENCH` + roles PROFESSOR/ADMIN/MS + scopes de golden-set/rubric-template/tutor/rag | `GatewayIdentityFilter.java:104-124` |
| Flags de modo: `llm.workbench.enabled` (default `false`) y `llm.workbench.user-id` (default `1111…`) | `GatewayIdentityFilter.java:44-49` |
| CORS de workbench (solo perfil `workbench`): origenes 4200 LAN/Tailscale; métodos GET/POST/PATCH/DELETE/OPTIONS; headers `Content-Type, Idempotency-Key, X-Request-Id, traceparent` | `WorkbenchCorsConfiguration.java:28-36` |
| `app.api.private-path` = `/api/llm` | `application-workbench.yml` + `application.yml:180` |
| Semilla local idempotente: curso `2222…`, actor `1111…`, plantilla `1000…0002`, 3 rúbricas y 3 Golden Sets publicados | `WorkbenchCalibrationSeed.java:22-27,70-98` |
| `compose.workbench.yaml` está **referenciado pero ausente** en esta rama | `scripts/up.sh:9,59-61`; `ls compose.workbench.yaml` → no existe |
| Suite previa de `labs/angular/llm-workbench` (vitest 4 + jsdom): 23/26 verde, 3 fallos preexistentes ajenos | `docs/registro/2026-09-24-fallos-preexistentes-suite-workbench.md:12-19` |
| `Idempotency-Key` obligatorio en exactamente 4 mutaciones: imports, calibrations, shadow-runs, `PUT /model-assignments/{function}` | mapeo de endpoints §6.1 |
| `If-Match` (revisión optimista) obligatorio en `PATCH` de rúbricas/plantillas/overlays | ídem §6.1 |

### 1.3 Estándares de Frontend obligatorios (AGENTS.md §4.A)

- Componentes **100% standalone**, cero `NgModule`.
- Control de flujo nativo `@if`/`@else`/`@for (… ; track …)`/`@switch`/`@let`. Prohibido `*ngIf`/`*ngFor`.
- **Signals first**: `signal()`, `computed()`, `linkedSignal()`, `input()`/`input.required()`/`output()`.
- Inyección funcional con `inject()`; `ChangeDetectionStrategy.OnPush` en todo componente.
- `templateUrl` y `styleUrl` separados; `template`/`styles` inline solo para átomos < 3 líneas.
- Errores HTTP como **RFC 7807 `ProblemDetail`** (consumo; el emisor es el backend).
- Cobertura mínima **90%** y `--strict` de TypeScript.

### 1.4 Límites que aplican a este diseño

- No se modifican contratos OpenAPI/AsyncAPI, migraciones, `AGENTS.md`, `.github/` ni `.code_quality/`.
- El push siempre lo hace una persona; este reporte no commitea ni empuja.
- Ante una contradicción contrato ↔ implementación (§6.2) se consume el **comportamiento real del
  backend** y se reporta; no se "arregla" el contrato.

---

## 2. Arquitectura del Frontend Workbench

### 2.1 Estructura de carpetas

Aplicación standalone, **package-by-feature** (cada tab es una feature autocontenida), con un núcleo
`core/` transversal y un `shared/` de UI reutilizable.

```
labs/angular/llm-workbench/
├─ angular.json                         # builder: @angular/build (app) + @angular/build:unit-test (vitest)
├─ package.json
├─ tsconfig.json  tsconfig.app.json  tsconfig.spec.json     # "strict": true, noUncheckedIndexedAccess
├─ proxy.conf.json                      # /api/llm -> http://localhost:8086 (o gateway)
├─ vitest.config.ts                     # cobertura v8, thresholds 90%
├─ eslint.config.js
├─ playwright.config.ts
├─ src/
│  ├─ main.ts
│  ├─ index.html
│  ├─ styles.scss
│  ├─ environments/
│  │   ├─ environment.ts                # production
│  │   └─ environment.workbench.ts      # baseUrl /api/llm, dataSource por defecto 'mock'|'live'
│  ├─ app/
│  │   ├─ app.config.ts                 # provideRouter, provideHttpClient(withInterceptors([...]))
│  │   ├─ app.routes.ts
│  │   ├─ app.component.ts|html|scss     # solo <router-outlet>
│  │   ├─ core/
│  │   │   ├─ config/
│  │   │   │   ├─ workbench-config.ts    # WORKBENCH_DEFAULTS (courseId, actorId, serviceId…)
│  │   │   │   └─ data-source.token.ts   # InjectionToken<DataSourceMode>('LIVE'|'MOCK')
│  │   │   ├─ context/
│  │   │   │   ├─ workbench-context.store.ts   # signals: mode, courseId, userId, roles, scopes, lang
│  │   │   │   └─ workbench-context-bar.component.ts|html|scss
│  │   │   ├─ http/
│  │   │   │   ├─ problem-detail.model.ts      # RFC 7807 tipado
│  │   │   │   ├─ request-context.interceptor.ts
│  │   │   │   ├─ identity.interceptor.ts
│  │   │   │   ├─ idempotency.interceptor.ts
│  │   │   │   ├─ problem-detail.interceptor.ts
│  │   │   │   └─ mock-backend.interceptor.ts
│  │   │   ├─ auth/
│  │   │   │   ├─ session.store.ts             # JWT en memoria (LIVE), signal; nunca localStorage
│  │   │   │   └─ identity-headers.ts          # builder de headers X-*
│  │   │   ├─ util/
│  │   │   │   ├─ trace-context.ts             # generateTraceparent(), traceSessionId()
│  │   │   │   ├─ uuid.ts
│  │   │   │   └─ poll-run.ts                  # pollUntilTerminal<T>()
│  │   │   └─ ui/
│  │   │       ├─ problem-banner.component.*   # muestra status/detail/code/requestId
│  │   │       ├─ status-badge.component.*
│  │   │       ├─ empty-state.component.*
│  │   │       ├─ loading-overlay.component.*
│  │   │       └─ confirm-dialog.component.*
│  │   ├─ shared/
│  │   │   ├─ ui/ (tabs, table, accordion, drawer, json-view, markdown-view)
│  │   │   ├─ pipes/ (dimensionLabel, runState, dateEs)
│  │   │   └─ models/ (api.models.ts generado del OpenAPI; enums compartidos)
│  │   ├─ data/
│  │   │   └─ mock/
│  │   │       ├─ fixtures.seed.ts             # datos de WorkbenchCalibrationSeed
│  │   │       ├─ fixtures.golden-set.ts       # interacciones elegibles e-1111/e-2222, sintéticos
│  │   │       └─ mock-router.ts               # matcher path+método -> fixture / ProblemDetail
│  │   └─ features/
│  │       ├─ shell/  workbench-shell.component.ts|html|scss
│  │       ├─ rubrics/            (Tab 1)
│  │       ├─ golden-sets/        (Tab 2)
│  │       ├─ skills/             (Tab 3)
│  │       ├─ calibration/        (Tab 4)
│  │       └─ shadow-models/      (Tab 5)
│  └─ test/
│      ├─ setup-vitest.ts
│      └─ http-testing.ts             # provideHttpClientTesting + runHttpTest
└─ e2e/
   ├─ rubrics.spec.ts  golden-sets.spec.ts  skills.spec.ts  calibration.spec.ts  shadow.spec.ts
   └─ fixtures/workbench.ts
```

Cada feature usa **el mismo molde** (contrato primero):

```
features/<feature>/
├─ models/<feature>.models.ts        # tipos de dominio del frontend (espejo de DTOs)
├─ data-access/<feature>-api.service.ts   # HttpClient tipado, sin estado
├─ data-access/<feature>-store.ts         # estado con signals/computed, expone comandos
├─ feature/<feature>-page.component.*     # página raíz del tab (OnPush)
├─ ui/<subcomponente>.component.*         # subcomponentes standalone
└─ <feature>.routes.ts                    # rutas lazy del tab
```

### 2.2 Componentes standalone y shell

- `WorkbenchShellComponent`: layout de 5 tabs + barra de contexto global; hospeda
  `<router-outlet>`; `OnPush`.
- `WorkbenchContextBarComponent`: edita `mode` (LIVE/MOCK), `courseId`, actor delegado, idioma; en
  MOCK indica con un badge "datos semilla". Un `effect()` sincroniza el `courseId` con el store.
- Cada componente de UI es `standalone: true`, `changeDetection: OnPush`, usa `input()`,
  `output()` y `inject()`; los `<script>`/HTML crudo nunca se renderizan (Markdown sanitizado, §4.3).
- Ejemplo (patrón obligatorio):

```ts
@Component({
  selector: 'wb-rubric-editor',
  standalone: true,
  imports: [ReactiveFormsModule, StatusBadgeComponent],
  templateUrl: './rubric-editor.component.html',
  styleUrl: './rubric-editor.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RubricEditorComponent {
  private readonly store = inject(RubricsStore);
  readonly version = input.required<RubricVersion>();
  readonly saved = output<RubricVersion>();
  readonly saving = this.store.saving;              // Signal<boolean>
  readonly problem = this.store.problem;            // Signal<ProblemDetail | null>
  save(draft: RubricInput): void {
    this.store.saveDraft(this.version().id, draft, this.version().revision)
      .subscribe(v => this.saved.emit(v));
  }
}
```

### 2.3 Routing

Rutas lazy por tab; árbol de rutas funcional (`loadComponent` / `loadChildren`). El `courseId` es un
parámetro de contexto que viaja por el store y por la URL (deep-link de trabajo).

```ts
export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'workbench/rubrics' },
  {
    path: 'workbench',
    component: WorkbenchShellComponent,
    children: [
      { path: 'rubrics',    loadChildren: () => import('./features/rubrics/rubrics.routes').then(m => m.RUBRICS_ROUTES) },
      { path: 'golden-sets',loadChildren: () => import('./features/golden-sets/golden-sets.routes').then(m => m.GOLDEN_SETS_ROUTES) },
      { path: 'skills',     loadChildren: () => import('./features/skills/skills.routes').then(m => m.SKILLS_ROUTES) },
      { path: 'calibration',loadChildren: () => import('./features/calibration/calibration.routes').then(m => m.CALIBRATION_ROUTES) },
      { path: 'shadow',     loadChildren: () => import('./features/shadow-models/shadow-models.routes').then(m => m.SHADOW_MODELS_ROUTES) },
      { path: '', pathMatch: 'full', redirectTo: 'rubrics' },
    ],
  },
  { path: '**', redirectTo: 'workbench/rubrics' },
];
```

Rutas hijas por feature (ejemplos):

- `rubrics/rubrics.routes.ts`: `templates`, `courses/:courseId/rubrics`, `courses/:courseId/rubrics/:versionId`,
  `courses/:courseId/challenges/:challengeId/overlay`, `…/overlay/:versionId/effective`.
- `golden-sets/…`: `courses/:courseId/sets`, `…/sets/:versionId`, `…/imports/:batchId`,
  `…/interactions`, `…/proposals`.
- `skills/…`: `catalog`, `skills/:skillKey`, `skills/:skillKey/versions/:versionId`,
  `courses/:courseId/attachments`, `courses/:courseId/usage`.
- `calibration/…`: `courses/:courseId/runs`, `…/runs/:runId`, `…/runs/:runId/activate`,
  `…/active`, `…/hierarchical/:challengeId`.
- `shadow-models/…`: `courses/:courseId/shadow-runs`, `…/shadow-runs/:runId`, `admin/models`,
  `admin/credentials`, `model-assignments`.

Guardas funcionales: `requireCourse(courseId)` (redirige a contexto si falta), `requireLiveMode`
para pantallas admin (`/admin/**` no tiene fixture completo) y `requireMockSeed` opcional.

### 2.4 Servicios HTTP con tipado estricto

- Un servicio `*ApiService` por feature, `@Injectable({ providedIn: 'root' })`, sin estado, con
  métodos que devuelven `Observable<T>` (HttpClient). Los tipos salen de `api.models.ts`, espejo del
  OpenAPI (`docs/contracts/llm-service.openapi.yaml`), con campos en **camelCase** (así los emite
  Jackson por defecto; el JSON de contractos nuevos es snake_case solo donde el backend lo define).
- Un `*Store` por feature, `providedIn: 'root'`, con estado en signals y comandos que orquestan el
  API service y el manejo de `ProblemDetail`.
- Funciones auxiliares de URL con el `courseId` del contexto; nunca hardcodear `2222…` salvo en los
  defaults de `workbench-config.ts`.

Interfaces representativas (una por tab; contratos exactos en §6.1):

```ts
// rubrics/data-access/rubrics-api.service.ts
export interface RubricsApi {
  listTemplates(): Observable<RubricTemplatePage>;                       // GET /api/llm/rubric-templates
  listCourseRubrics(courseId: string): Observable<RubricPage>;           // GET .../courses/{courseId}/rubrics
  createFromTemplate(courseId: string, body: CreateFromTemplateRequest): Observable<RubricVersion>;
  getRubric(courseId: string, versionId: string): Observable<RubricVersion>;
  saveRubric(courseId: string, versionId: string, body: RubricInput, revision: number): Observable<RubricVersion>; // If-Match
  nextVersion(courseId: string, versionId: string): Observable<RubricVersion>;
  publishRubric(courseId: string, versionId: string): Observable<void>;
  listCourseOverlays(courseId: string): Observable<CourseOverlayPage>;   // GET .../rubric-overlays
  listChallengeOverlays(courseId: string, challengeId: string): Observable<ChallengeOverlayPage>;
  createChallengeOverlay(courseId: string, challengeId: string, body: CreateOverlayRequest): Observable<ChallengeOverlayVersion>;
  saveChallengeOverlay(courseId: string, challengeId: string, versionId: string, body: OverlayInput, revision: number): Observable<ChallengeOverlayVersion>;
  effectiveProfile(courseId: string, challengeId: string, versionId: string): Observable<EffectiveProfileResponse>;
}
```

```ts
// golden-sets/data-access/golden-sets-api.service.ts
export interface GoldenSetsApi {
  list(courseId: string): Observable<GoldenSetPage>;
  createDraft(courseId: string, body: CreateGoldenSetDraft): Observable<CourseGoldenSetVersion>;
  copyFromBase(courseId: string, baseVersionId: string): Observable<CourseGoldenSetVersion>;
  detail(courseId: string, versionId: string): Observable<GoldenSetDetail>;
  addCase(courseId: string, versionId: string, body: GoldenSetCaseInput): Observable<GoldenSetCaseSummary>;
  updateCase(courseId: string, versionId: string, caseId: string, body: GoldenSetCaseInput): Observable<GoldenSetCaseSummary>;
  publish(courseId: string, versionId: string): Observable<void>;
  nextVersion(courseId: string, versionId: string): Observable<CourseGoldenSetVersion>;
  delete(courseId: string, versionId: string): Observable<void>;
  createImport(courseId: string, body: ImportRequest, idempotencyKey: string): Observable<ImportBatch>;
  validateImport(courseId: string, batchId: string): Observable<ImportBatch>;
  patchRow(courseId: string, batchId: string, rowNumber: number, body: JsonValue): Observable<void>;
  commitImport(courseId: string, batchId: string): Observable<void>;
  listEligible(courseId: string): Observable<EligibleInteractionPage>;
  anonymizePreview(courseId: string, interactionId: string): Observable<JsonValue>;
  proposeSynthetic(courseId: string, count: number): Observable<SyntheticProposalResult>;
  listUpdateProposals(courseId: string): Observable<GoldenSetUpdateProposal[]>;
}
```

```ts
// skills/data-access/skills-api.service.ts
export interface SkillsApi {
  catalog(query: CatalogQuery): Observable<CatalogEntry[]>;             // GET /evaluator-skill-catalog
  createSkill(body: CreateSkillRequest): Observable<SkillVersionResponse>;   // POST /evaluator-skills
  listVersions(skillKey: string): Observable<SkillVersionResponse[]>;
  createVersion(skillKey: string, body: CreateSkillVersionRequest): Observable<SkillVersionResponse>;
  getContent(skillVersionId: string): Observable<SkillVersionResponse>;
  updateMetadata(skillKey: string, body: UpdateSkillMetadataRequest): Observable<SkillVersionResponse>;
  setVisibility(skillKey: string, body: SkillVisibilityRequest): Observable<SkillVersionResponse>;
  transition(skillVersionId: string, body: SkillTransitionRequest): Observable<SkillVersionResponse>;
  clone(skillVersionId: string, body: CloneSkillRequest): Observable<SkillVersionResponse>;
  addFavorite(skillVersionId: string): Observable<void>;
  removeFavorite(skillVersionId: string): Observable<void>;
  migrateFavorites(skillKey: string, from: string, to: string): Observable<void>;
  listTags(scope: string, courseCohortId?: string): Observable<SkillTagResponse[]>;
  promoteTag(body: PromoteSkillTagRequest): Observable<SkillTagResponse>;
  reorder(courseId: string, body: SkillOrderRequest): Observable<void>;
  attach(courseId: string, body: SkillAttachmentRequest): Observable<SkillVersionResponse[]>;
  usage(courseId: string, query: UsageQuery): Observable<SkillUsageResponse[]>;
  replace(skillVersionId: string, body: SkillReplacementRequest): Observable<SkillVersionResponse>;
  estimateContext(model: string, body: Record<string, string>): Observable<ContextBudgetEstimateResponse>;
}
```

```ts
// calibration/data-access/calibration-api.service.ts
export interface CalibrationApi {
  listRuns(courseId: string): Observable<CalibrationPage>;
  stabilityGroups(courseId: string): Observable<StabilityPage>;
  startRun(courseId: string, body: CalibrationRunRequest, idempotencyKey: string): Observable<Run>;   // 202
  getRun(courseId: string, runId: string): Observable<Run>;
  activatePreview(courseId: string, runId: string): Observable<ActivationPreview>;
  activate(courseId: string, runId: string, body: ActivationInput): Observable<ActiveCalibration>;
  activeCalibration(courseId: string): Observable<ActiveCalibration | null>;   // 404 => null
  metrics(courseId: string, runId: string): Observable<CalibrationMetricsResponse>;
  assignments(courseId: string): Observable<AssignmentPage>;
  pendingEvaluations(courseId: string): Observable<PendingEvaluationPage>;
  createChallengeCalibration(courseId: string, body: ChallengeCalibrationRequest): Observable<ChallengeOverlay>;
  saveChallengeDraft(courseId: string, challengeId: string, body: ChallengeCalibrationDraftRequest): Observable<ChallengeOverlay>;
  rebaseChallenge(courseId: string, challengeId: string, body: RebaseRequest): Observable<ChallengeOverlay>;
  challengeReviews(courseId: string, challengeId: string): Observable<ChallengeOverlay>;
}
```

```ts
// shadow-models/data-access/shadow-api.service.ts
export interface ShadowApi {
  listShadowRuns(courseId: string): Observable<ShadowRunPage>;
  startShadowRun(courseId: string, body: ShadowRunRequest, idempotencyKey: string): Observable<ShadowRun>; // 202
  getShadowRun(courseId: string, runId: string): Observable<ShadowRun>;
  courseDeployments(courseId: string): Observable<ModelDeploymentPage>;
  listProviders(): Observable<ProviderPage>;                          // admin
  listCredentials(): Observable<CredentialPage>;
  createCredential(body: CreateCredential): Observable<CredentialSummary>;
  deleteCredential(id: string): Observable<void>;
  discoverModels(id: string): Observable<ModelPage>;
  testModel(id: string, body: CreateDeployment): Observable<ChatResponse>;
  listEvaluatorModels(): Observable<DeploymentPage>;
  activeEvaluatorModel(): Observable<Deployment | null>;
  calibrationTarget(): Observable<Deployment | null>;
  chat(deploymentId: string, body: ChatRequest): Observable<ChatResponse>;
  activateModel(deploymentId: string): Observable<Deployment>;
  selectForCalibration(deploymentId: string): Observable<Deployment>;
  modelUsage(deploymentId: string): Observable<Usage>;
  getAssignment(fn: ModelFunction): Observable<Assignment>;
  putAssignment(fn: ModelFunction, body: Assignment, idempotencyKey: string): Observable<Assignment>;
}
```

### 2.5 Gestión de estado con Signals/`computed`

Patrón uniforme, sin librería externa de estado:

- **Estado remoto de lectura** con `httpResource()` (Angular 21) para GETs: expone
  `value()/status()/error()`; una capa `computed()` deriva el view-model.
- **Estado de dominio editable** con `signal()` + `linkedSignal()`: al seleccionar una rúbrica/GS se
  deriva un borrador editable que se resetea cuando cambia la selección.
- **Derivados** con `computed()`: validaciones (rango de scores 0–100, suma de pesos 100, 3–5 casos
  para publicar, `withinLimit` de tokens), habilitación de botones y conteos.
- **Efectos** con `effect()` solo para: persistir el contexto (courseId/modo) en `sessionStorage`,
  disparar el **polling** de una corrida y disparar el `problem-detail.interceptor` → banner.
- **Polling de corridas**: `pollRun()` usa `timer(0, 1500).pipe(switchMap(() => getRun(...)), takeWhile(!terminal))`;
  se detiene en `PASSED`/`FAILED` (estados terminales, `08-maquina-de-estados…:57-64`). El modo MOCK
  avanza el estado de forma determinista para poder probar la UI.

Ejemplo de store:

```ts
@Injectable({ providedIn: 'root' })
export class CalibrationStore {
  private readonly api = inject(CalibrationApiService);
  private readonly ctx = inject(WorkbenchContextStore);

  readonly runs = httpResource<CalibrationPage>(() => `${this.api.base(this.ctx.courseId())}/calibrations`, { defaultValue: { items: [] } });
  readonly selectedRunId = signal<string | null>(null);
  readonly progress = computed(() => this.runs.value().items.find(r => r.id === this.selectedRunId()) ?? null);
  readonly canActivate = computed(() => this.progress()?.state === 'PASSED');
  readonly cancelling = computed(() => false);      // D-155: no hay cancelación manual
}
```

### 2.6 Interceptores de seguridad y correlación

Se registran en `app.config.ts` con `provideHttpClient(withInterceptors([...]))`. Orden recomendado
(se ejecuta de arriba hacia abajo en request, invertido en response):

```ts
provideHttpClient(withInterceptors([
  requestContextInterceptor,     // 1. X-Request-Id + traceparent (siempre)
  identityInterceptor,           // 2. Authorization / X-* (solo LIVE)
  idempotencyInterceptor,        // 3. Idempotency-Key (solo mutaciones de la whitelist)
  mockBackendInterceptor,        // 4. corta en MOCK devolviendo fixtures (antes de la red)
  problemDetailInterceptor,      // 5. normaliza errores RFC 7807 (response)
]))
```

**`requestContextInterceptor`** (LIVE y MOCK):
- Lee/crea un `traceparent` por *trace session* de navegación
  (`00-<32hex traceId>-<16hex spanId>-01`) y un span nuevo por request; guarda el `traceId` en un
  signal para mostrarlo en el banner.
- Adjunta `X-Request-Id`: uuid v4 por request; si el request viene marcado como *retry* de una
  submission, reutiliza el mismo `X-Request-Id` (correlación de reintento). El backend lo preserva o
  genera uno (`RequestCorrelationFilter.java:64-68`).
- Siempre se envían ambos headers: están en la lista permitida por el CORS de workbench
  (`WorkbenchCorsConfiguration.java:36`).

**`identityInterceptor`** (solo `mode === 'LIVE'`):
- `Authorization: Bearer <jwt>` desde `SessionStore` (memoria, nunca `localStorage`; el JWT lo valida
  el Gateway, no `llm-service`).
- Headers de identidad de plataforma para el Gateway: `X-Principal-Type: service`,
  `X-Service-Id: admin-service`, `X-Service-Scopes: llm.golden-set.manage,llm.rubric-template.manage`,
  `X-User-Id: <actorId>`, `X-User-Roles: PROFESSOR,ADMIN` (humano). `X-Delegated-User` y `X-Teacher-Course-Ids`
  ya no existen (2026-10-10): la pertenencia docente se consulta a Cursos con `client_credentials`
  (`GET /api/course/course-cohorts/{id}/membership?user_id=`).
  (En modo **workbench bypass** — `llm.workbench.enabled=true` — el backend resuelve identidad por
  `ROLE_WORKBENCH` sin headers; ver §3 y el gate G-4.)
- Nunca loguea el token ni `expectedSolution`/contenido de skills.

**`idempotencyInterceptor`** (LIVE y MOCK):
- Mantiene un `Map<submissionId, key>`; genera `Idempotency-Key` (uuid v4) solo si el método es de la
  whitelist y el request declara `context.idempotent = true`:
  - `POST /api/llm/courses/{id}/golden-set-imports`
  - `POST /api/llm/courses/{id}/calibrations`
  - `POST /api/llm/courses/{id}/shadow-runs`
  - `PUT /api/llm/model-assignments/{function}`
- Reutiliza el mismo key en reintentos del mismo formulario; botón **"nuevo key"** para forzar el
  camino de conflicto (422 en import por `UNIQUE(course_id, idempotency_key)`; ver §6.2).
- No agrega el header en el resto de mutaciones (el backend lo ignora, `10-reporte…agente-2.md:610-612`).

**`mockBackendInterceptor`** (solo `mode === 'MOCK'`):
- Intercepta las rutas conocidas y devuelve fixtures sembrados o `ProblemDetail` configurables; no
  sale a la red. Simula latencia (`delay`) y estados de corrida progresivos.

**`problemDetailInterceptor`** (ambos modos):
- Normaliza cualquier `HttpErrorResponse` a `ProblemDetail` con `status`, `detail`, `instance`,
  `requestId`, `code`, `error`, `missing_references` (si vienen). Escribe en un
  `ProblemStore` global (signal) que alimenta `ProblemBannerComponent`.
- No re-lanza stacktraces; el copy es el `detail` del backend, sin inventar mensajes.

```ts
export interface ProblemDetail {
  type?: string; title?: string; status: number; detail?: string; instance?: string;
  requestId?: string; code?: string; error?: string; missing_references?: string[];
}
```

---

## 3. Modos de ejecución: Live y Seed/Mock

El Workbench expone un conmutador en la barra de contexto, persistido en `sessionStorage`. **No
requiere rebuild**: el `DataSourceMode` vive en un `InjectionToken` (`data-source.token.ts`) y el
`mockBackendInterceptor` decide en runtime.

| Dimensión | **Modo Live** | **Modo Seed/Mock** |
|---|---|---|
| Backend | `llm-service` real vía proxy `/api/llm` → Gateway/8086 | Ninguno; fixtures en memoria |
| Perfil backend | producción/plataforma | `workbench` (`llm.workbench.enabled=true`, CORS, seed) |
| Identidad | `Bearer` + headers `X-*` del Gateway | bypass `ROLE_WORKBENCH` o headers mockeados |
| Datos | reales del curso | semilla `WorkbenchCalibrationSeed` |
| Corridas | asíncronas reales (poll real) | estados simulados deterministas |
| Uso | E2E de contrato, smoke de plataforma | desarrollo de UI, demo, tests unitarios |
| Reset | — | botón "re-sembrar" (rehidrata fixtures) |

### 3.1 Datos semilla (WorkbenchCalibrationSeed)

Constantes exactas que el modo Mock usa y que el modo Live encuentra ya sembradas
(`WorkbenchCalibrationSeed.java:22-37,70-98`):

| Rol | Valor |
|---|---|
| Curso demo (`courseId`) | `22222222-2222-2222-2222-222222222222` (`:23`) |
| Actor/docente demo (`X-User-Id`) | `11111111-1111-1111-1111-111111111111` (`:25`) |
| Plantilla de rúbrica origen | `10000000-0000-0000-0000-000000000002` (`:27`) |
| Rúbricas publicadas del curso | `Exigente`, `Normal`, `Permisiva` (`:70-74`) |
| Golden Sets publicados | `Golden Set · Predominio excelente` `[90,90,90,60,25]`; `Golden Set · Distribución equilibrada` `[90,90,60,60,25]`; `Golden Set · Predominio regular` `[90,60,60,60,25]` (`:76-87`) |
| Scores de perfil | excellent=90, regular=60, poor=25 (`:33-37`) |
| Casos | 5 por set, transcript de 2 turnos `student`/`assistant`, `challengeContext = {challenge:"Caso demo N"}`, `referenceScores` con las 5 dimensiones (`:101-146`) |

Fixtures adicionales documentadas por el reporte hermano (fixtures en memoria del backend, no en BD):

| Recurso | Valores |
|---|---|
| Interacciones elegibles | `e1111111-1111-1111-1111-111111111111` ("Pilas con arreglos", `ch-pila-01`), `e2222222-2222-2222-2222-222222222222` ("Árboles binarios de búsqueda", `ch-tree-02`) (`10-reporte…agente-2.md:322-325`) |
| Anonimización | `[REDACTED_EMAIL]`, `[REDACTED_ID]`, `[REDACTED_PHONE]` + borrado de claves PII (`…:371-374`) |
| Sintéticos | 3 plantillas rotativas `ch-rec-01`, `ch-sort-02`, `ch-hash-03`; `author="Generador Asistido / LLM"`, `reviewState="DRAFT"` (`…:351-355`) |

### 3.2 Cómo se levanta el entorno

```bash
# backend + frontend + mocks (objetivo de scripts/up.sh; ver gate G-1)
./scripts/up.sh workbench          # UI en http://localhost:4200  (producto docente)
./scripts/up.sh workbench debug    # + puertos de BD/management
# el workbench se sirve con proxy /api/llm -> llm-service:8086
```

> **Brecha de infraestructura detectada:** `scripts/up.sh:59-61` agrega `compose.workbench.yaml`,
> pero ese archivo **no existe** en esta rama. El plan lo trata como gate G-1 (§5.5).

---

## 4. Mapa de navegación y vistas del Workbench (5 tabs)

```
WorkbenchShell
├─ ContextBar: [Modo: Live|Mock] [Curso ▾ 2222…] [Actor ▾ 1111…] [Idioma ES|EN] [trace id]
├─ Tab 1  Rúbricas & Overlays Studio
├─ Tab 2  Golden Set Lab
├─ Tab 3  Evaluator Skills Hub
├─ Tab 4  Calibration Cockpit
└─ Tab 5  Shadow Runs & Model Management
```

### Tab 1 — Rúbricas & Overlays Studio

**Objetivo:** gestionar plantillas, rúbricas de curso, overlays de desafío y ver el perfil efectivo.

| Sub-vista | Endpoints | DTO/observaciones |
|---|---|---|
| Catálogo de plantillas | `GET /api/llm/rubric-templates` (solo PUBLISHED) | `TemplatePage {items: RubricVersion[]}` |
| Admin de plantillas | `GET/POST /api/llm/admin/rubric-templates`, `PATCH /{id}` (**If-Match**), `publish`, `next-version` | scope `llm.rubric-template.manage` |
| Rúbricas de curso | `GET /courses/{courseId}/rubrics`, `GET /{versionId}`, `POST {templateVersionId,name}`, `PATCH /{versionId}` (**If-Match**), `next-version`, `publish` | 5 dimensiones fijas `AUTONOMY, CLARITY, PROGRESSION, COMPLIANCE, EFFICIENCY`; pesos suman 100 (`02-especificacion…:43-52`) |
| Lista de overlays de curso | `GET /courses/{courseId}/rubric-overlays` | `CourseOverlayPage` |
| Overlays de desafío | `GET/POST /courses/{courseId}/challenges/{challengeId}/rubric-overlay`, `GET/PATCH /{versionId}` (**If-Match**), `publish`, `next-version` | `CreateOverlayRequest {name, baselineVersionId}`; `DimensionCustomInput` |
| Perfil efectivo | `GET …/rubric-overlay/{versionId}/effective` | `EffectiveProfileResponse {dimensions:[{key,label,criterion,anchors,weight,origin}]}` |

UI: editor de dimensiones con sliders/inputs de peso + validación `sum(weight)==100`, diff
heredado vs overlay (D-08/D-51/D-56), badges de estado `DRAFT/PUBLISHED/SUPERSEDED`, manejo de
**409 revisión obsoleta** (`If-Match`).

### Tab 2 — Golden Set Lab

**Objetivo:** ciclo completo de Golden Sets, casos con chat, importación batch, minería real y sintéticos.

| Sub-vista | Endpoints | Observaciones |
|---|---|---|
| Gestión de sets | `GET /courses/{courseId}/golden-sets`, `POST` (`{name}`), `POST /copy-from-base/{baseVersionId}`, `GET /{versionId}`, `next-version`, `DELETE /{versionId}` | `DRAFT→PUBLISHED→SUPERSEDED`; borrar solo DRAFT sin uso (`10-reporte…:132-145`) |
| Publicar | `POST /{versionId}/publish` | exige **3–5 casos**; 409 si no; 404/409 |
| Editor de casos con chat | `POST /{versionId}/cases`, `PATCH /{versionId}/cases/{caseId}` | visor de transcript STUDENT/TUTOR (+ normalizar `student/assistant`); scores 5 dims 0–100 |
| Importador batch (wizard 4 fases) | `POST /golden-set-imports` (**Idempotency-Key**), `POST /{batchId}/validate`, `PATCH /{batchId}/rows/{rowNumber}`, `POST /{batchId}/commit` | estados `DRAFT→VALIDATING→READY|FAILED→COMMITTED`; errores por fila `invalid-json/transcript/context-or-author/referenceScores` |
| Minería de interacciones | `GET /eligible-interactions`, `POST /{interactionId}/anonymize-preview` | diff lado a lado crudo vs anonimizado; 404 si id desconocido |
| Casos sintéticos | `POST /synthetic-golden-set-cases` | 202 + `state:"COMPLETED"` sincrónico; no persiste hasta aceptar |
| Propuestas de base | `GET /golden-set-update-proposals` | array plano (divergencia §6.2) |

### Tab 3 — Evaluator Skills Hub

**Objetivo:** catálogo, editor Markdown con sanitización, estimador de tokens, tags y attachments.

| Sub-vista | Endpoints | Observaciones |
|---|---|---|
| Catálogo | `GET /evaluator-skill-catalog?courseCohortId&text&tag&visibility&state&authorId`; legacy `GET /evaluator-skills?tag=` | `CatalogEntry`; búsqueda por nombre/descripción/tags |
| CRUD + versiones | `POST /evaluator-skills`, `GET/POST /{skillKey}/versions`, `GET /evaluator-skill-versions/{id}/content` | edición crea **nueva versión** (nunca sobreescribe) |
| Metadatos/visibilidad | `PATCH /{skillKey}`, `PATCH /{skillKey}/visibility` | D-154: metadata sin nueva versión |
| Transiciones | `POST /evaluator-skill-versions/{id}/transitions` | `{target, reason}` |
| Clonado | `POST /evaluator-skill-versions/{id}/clones` | clon nace privado (D-121) |
| Favoritos | `POST/DELETE /{id}/favorite`, `GET /evaluator-skills/favorites`, `POST /{skillKey}/favorites/migrate` | favorito fijado a **versión exacta** (D-06) |
| Tags | `GET /evaluator-skill-tags?scope&courseCohortId`, `POST /evaluator-skill-tags/promote` | central vs custom (D-125) |
| Orden y attachments | `PUT /courses/{courseId}/evaluator-skill-catalog/order`, `POST /courses/{courseId}/evaluator-skill-attachments` | el orden integra el snapshot inmutable (D-42) |
| Uso e impacto | `GET /courses/{courseId}/evaluator-skill-usage` | activo vs histórico (D-143); paginado opcional `limit` (def. 100, máx. 500) y `offset` |
| Reemplazo | `POST /evaluator-skill-versions/{id}/replacements` | reemplazo explícito post-falla |
| Estimador de tokens | `POST /evaluator-skill-context/estimate?model` | `{estimatedTokens, limitTokens, components, withinLimit, exactTokenizer}` |
| Sanitización | server-side: `400 SKILL_CONTENT_REJECTED`, `413 SKILL_CONTENT_TOO_LARGE` | render Markdown seguro: sin imágenes, sin links externos, sin HTML, bloques de código literales (D-129..D-131) |

UI: editor Markdown con `preview` sanitizado, panel de errores de sanitización sin eco del payload,
medidor de tokens en tiempo real que advierte antes de iniciar (D-153).

### Tab 4 — Calibration Cockpit

**Objetivo:** wizard de calibración, monitor de corridas, métricas por dimensión, preview y activación.

| Sub-vista | Endpoints | Observaciones |
|---|---|---|
| Wizard | `POST /courses/{courseId}/calibrations` (**Idempotency-Key**) `{rubricVersionId, goldenSetVersionId}` → **202** | candidato de modelo lo elige el server; el caller no puede override |
| Monitor | `GET /courses/{courseId}/calibrations/{runId}` (poll) | `QUEUED→RUNNING→PASSED|FAILED`; **sin cancelación** (D-155), **sin retry automático** (D-156); muestra `failureCode/failureDetail` |
| Lista y estabilidad | `GET /calibrations`, `GET /calibrations/stability-groups` | `StabilityGroup {maeSpread, runs[]}` |
| Métricas por dimensión | `GET /calibrations/{runId}/metrics` | `CalibrationMetric {caseId, subcriterionId, humanScore, modelScore, absoluteError, threshold}` |
| Activación | `POST /{runId}/activate-preview` → `{previewToken, migrableChallengeIds, lockedChallengeIds}`; `POST /{runId}/activate {previewToken, challengeIds}` | token fija el preview; **409** si quedó obsoleto (sin migración parcial) |
| Estado activo | `GET /courses/{courseId}/active-calibration` (404 = sin activa) | tratar 404 como `null`, robustez documentada (`evaluator-shell` gap) |
| Asignaciones / diferidos | `GET /challenge-calibration-assignments`, `GET /pending-evaluations` | `PendingEvaluation` |
| Subcalibración jerárquica | `POST /challenge-calibrations`, `PUT /{challengeId}/draft`, `POST /{challengeId}/rebase`, `GET /{challengeId}/reviews`, `GET /calibrations/{runId}/metrics` | precondición D-07; rebase conflictos bloquean corrida (D-74) |

UI: wizard con selección unificada de recursos (rúbrica + GS + skills), preview del perfil efectivo
y estimación de tokens antes de iniciar; timeline de estados; tarjetas de métricas MAE final (≤5) y
error individual máximo (≤10); modal de activación con lista migrable/bloqueada.

### Tab 5 — Shadow Runs & Model Management

**Objetivo:** comparación shadow y administración de credenciales/modelos.

| Sub-vista | Endpoints | Observaciones |
|---|---|---|
| Shadow runs | `GET /courses/{courseId}/shadow-runs`, `POST` (**Idempotency-Key**) `{candidateRubricVersionId, source, goldenSetVersionId?, sampleSize?, divergenceThreshold?}` → 202, `GET /{runId}` | `QUEUED→RUNNING→COMPLETED|FAILED`; métricas `mae, bias, maxDivergence, shareOverThreshold, baselineMaeVsHuman, candidateMaeVsHuman, mostDivergent, recommendation` |
| Deployments del curso | `GET /courses/{courseId}/model-deployments` | seleccionable por el docente |
| Admin credenciales | `GET /admin/providers`, `GET/POST /admin/provider-credentials`, `DELETE /{id}`, `POST /{id}/discover-models`, `POST /{id}/test-model` | `secrets` write-only, nunca se muestran |
| Evaluator models | `GET /admin/evaluator-models`, `/active`, `/calibration-target`, `/events` (SSE), `POST /{id}/chat`, `/chat/stream` (SSE), `/activate`, `/select-for-calibration`, `GET /{id}/usage`, `DELETE /{id}` | SSE con `EventSource`; test de chat y consumo |
| Asignación de función | `GET/PUT /model-assignments/{function}` (**Idempotency-Key**) | `ModelFunction` enum |

UI: comparador baseline vs candidata (tabla + badges de recomendación), editor de credenciales con
`secrets` enmascarados, test de conexión/chat, panel de uso de tokens.

---

## 5. Plan de Implementación SDD

> Estructura conforme a `project-us-orchestrator/references/decomposition.md` y
> `sdd-artifacts.md`. Como no hay US de Taiga para el workbench, se define **una US interna** con
> tareas marco `T-WB-*` equivalentes; no se marca nada en Taiga y no hay `git push`.

### 5.1 Historia de Usuario y criterios de aceptación

**US-WB-1 — Workbench de operación del backend de Calibración**

> Como integrante del equipo de Evaluación LLM, quiero un Workbench Angular que ejecute en dos modos
> (Live y Seed/Mock) las cinco capacidades del backend (Rúbricas/Overlays, Golden Sets, Skills,
> Calibración y Shadow/Modelos), para probar de punta a punta los flujos 2xx/4xx/5xx sin depender del
> resto de la plataforma y dejar evidencia verificable de cada endpoint.

**Fuera de alcance**

- No se modifica el backend, contratos OpenAPI/AsyncAPI, migraciones ni `pom.xml`.
- No se implementan vistas de alumno, moderación, RAG, tutor ni plantillas de evaluación (presets).
- No se implementa cancelación de corridas (D-155) ni reintento automático (D-156).
- No se persiste el JWT fuera de memoria; no se automatiza `git push`.
- No se corrigen los 3 fallos preexistentes de `summary-page`/`evaluator-shell` como parte de esta US
  (se reportan como trabajo descubierto, §5.5).

**Criterios de aceptación (AC-n)**

| AC | Criterio | Origen |
|---|---|---|
| **AC-1** | El Workbench arranca en modo **Live** contra `/api/llm` (proxy al Gateway/8086) y en modo **Seed/Mock** con fixtures en memoria, conmutables en runtime sin rebuild y con indicador visible del modo. | Requisito de operación; `WorkbenchCalibrationSeed` |
| **AC-2** | Toda request lleva `X-Request-Id` (uuid) y `traceparent` W3C; el `requestId` devuelto en el `ProblemDetail` se muestra en el banner de errores. | `RequestCorrelationFilter.java:64-78` |
| **AC-3** | Las cuatro mutaciones idempotentes (imports, calibrations, shadow-runs, `PUT /model-assignments/{fn}`) envían `Idempotency-Key` estable entre reintentos de un mismo envío, regenerable manualmente. | mapeo §6.1; `10-reporte…:236,405` |
| **AC-4** | En Live el Workbench adjunta identidad (Bearer y/o headers `X-*`); 401/403 y el resto de 4xx/5xx se muestran como RFC 7807 sin inventar copy ni filtrar stacktraces; se cubre el flujo exitoso y los errores de validación/servidor. | `AGENTS.md §4.B`; `SecurityConfig.java:49-76` |
| **AC-5** | Tab Rúbricas: listar plantillas y rúbricas de curso, crear desde plantilla, editar borrador con `If-Match` sobre `revision`, `next-version` y `publish`; la UI maneja **409** por revisión obsoleta y **403** de autorización. | `RubricController.java:60-134` |
| **AC-6** | Tab Rúbricas: gestionar overlays de curso y de desafío (con `baselineVersionId`), editar dimensiones custom y renderizar el **perfil efectivo** antes de publicar/correr. | `ChallengeRubricOverlayController.java:57-166` |
| **AC-7** | Tab Golden Set: ciclo de vida completo (crear, copiar de base, detalle, agregar/editar caso, publicar 3–5, nueva versión, borrar DRAFT sin uso) con badges `DRAFT/PUBLISHED/SUPERSEDED` y errores de negocio 409/422/404. | `CourseGoldenSetController.java`; `10-reporte…:87-145` |
| **AC-8** | Tab Golden Set: visor de chat renderiza `STUDENT/TUTOR` (y normaliza `student/assistant`) y el formulario puntúa las 5 dimensiones en 0–100 con validación cliente y servidor. | `GoldenSetCaseInput`; `10-reporte…:171-180` |
| **AC-9** | Tab Golden Set: wizard de importación de 4 fases con errores por fila, revalidación de lotes `FAILED` y commit solo cuando el lote está `READY`. | `GoldenSetImportController.java`; `10-reporte…:234-291` |
| **AC-10** | Tab Golden Set: lista de interacciones elegibles con `anonymize-preview` (diff), generador de sintéticos (manejo de 202/`COMPLETED`) y bandeja de propuestas de actualización. | `EligibleInteractionsController`, `SyntheticGoldenSetController`, `GoldenSetUpdateProposalController` |
| **AC-11** | Tab Skills: catálogo con búsqueda/filtro/orden, alta de skill Markdown, versiones, obtención de contenido, visibilidad/metadata, transiciones, clon y favoritos por versión exacta con migración. | `VersionedSkillsController.java:116-396` |
| **AC-12** | Tab Skills: la UI refleja la sanitización server-side (`400 SKILL_CONTENT_REJECTED`, `413 SKILL_CONTENT_TOO_LARGE`) y renderiza Markdown seguro (sin imágenes, sin links externos, sin HTML embebido, bloques de código literales). | `04-seguridad-y-gobierno-de-skills`; D-128..D-131 |
| **AC-13** | Tab Skills: estimación de tokens del contexto en tiempo real que se actualiza al cambiar selección y advierte antes de iniciar; muestra `withinLimit`. | `VersionedSkillsController.java:202`; D-153 |
| **AC-14** | Tab Skills: tags (catálogo vs custom, promoción), attachments/orden por curso, historial de uso y reemplazo explícito tras corrida fallida. | `VersionedSkillsController.java:149-396` |
| **AC-15** | Tab Calibration: wizard selecciona rúbrica publicada + Golden Set publicado (modelo candidato server-selected), envía `Idempotency-Key`, y muestra `QUEUED→RUNNING→PASSED/FAILED` **sin** botón de cancelar y **sin** retry automático, con código de causa. | `CalibrationRunController`; D-155/D-156 |
| **AC-16** | Tab Calibration: monitor con progreso y métricas PAR-14 (`maeFinal ≤ 5`, `maxIndividualError ≤ 10`) por dimensión/subcriterio; activación por `activate-preview`+`activate` con lista migrable/bloqueada y **409** de preview obsoleto. | `CalibrationActivationController`; §6 anexo PAR-14 |
| **AC-17** | Tab Calibration: subcalibración jerárquica (create/draft/rebase/reviews/metrics) + paneles de `active-calibration`, assignments y pending-evaluations, tratando el 404 de activa como "sin calibración". | `HierarchicalCalibrationController`, `CourseEvaluationStatusController` |
| **AC-18** | Tab Shadow: crear corrida con `Idempotency-Key`, seguir estado y renderizar el resumen (mae, bias, maxDivergence, shareOverThreshold, recomendación) y los casos más divergentes. | `ShadowRunController.java:46-82` |
| **AC-19** | Tab Modelos: catálogo admin (providers, credenciales create/delete, discover-models, test-model), evaluator-models (list/active/calibration-target/events SSE/chat/usage/activate/select-for-calibration), deployments por curso y asignación de función; **nunca** se muestran `secrets`. | `ProviderCredentialController.java:164-437` |
| **AC-20** | Quality gate: `lint`, `tsc --noEmit` estricto, cobertura unitaria **≥90%**, `build --configuration=production` y **E2E Playwright** contra el perfil `workbench` (con casos 2xx/4xx/5xx) en verde. | `AGENTS.md §4.A/§6.B` |

### 5.2 Partición en Unidades de Trabajo (contrato primero)

Tareas marco (equivalen a las tareas de Taiga; no existen en Taiga):

| Tarea | Objetivo | Criterio |
|---|---|---|
| **T-WB-00** | Fundaciones: scaffold, tipos, core, shell, modo Mock/Live | AC-1..AC-4 |
| **T-WB-01** | Tab 1 Rúbricas & Overlays Studio | AC-5, AC-6 |
| **T-WB-02** | Tab 2 Golden Set Lab | AC-7..AC-10 |
| **T-WB-03** | Tab 3 Evaluator Skills Hub | AC-11..AC-14 |
| **T-WB-04** | Tab 4 Calibration Cockpit | AC-15..AC-17 |
| **T-WB-05** | Tab 5 Shadow & Model Management | AC-18, AC-19 |
| **T-WB-06** | E2E y gate de calidad | AC-20 |

Cada tab se parte con el corte **contrato primero** (`.a` modelos+servicios+store, `.b`/`.b2`
componentes/templates, `.c` pruebas), según `decomposition.md:32-44`.

| ID | Tarea | Rol | Objetivo | Depende de | AC | Prueba focalizada |
|---|---|---|---|---|---|---|
| **U00.a** | T-WB-00 | contrato | Scaffold Angular 21, `strict`, modelos compartidos, tokens/config, interfaces de servicios, fixtures semilla | — | AC-1,AC-2 | `npm run build` + `contracts.models.spec.ts` |
| **U00.b** | T-WB-00 | frontend | Interceptores (contexto/identidad/idempotencia/mock/problem), `ContextStore`, banner RFC 7807, polling util | U00.a | AC-1..AC-4 | `request-context.interceptor.spec.ts`, `idempotency.interceptor.spec.ts` |
| **U00.c** | T-WB-00 | pruebas | Tests de core (interceptores, store, mock-router) | U00.a | AC-1..AC-4 | `core/**/*.spec.ts` |
| **U01.a** | T-WB-01 | contrato | Modelos + `RubricsApiService` + `RubricsStore` | U00.a | AC-5,AC-6 | `rubrics-api.service.spec.ts` |
| **U01.b** | T-WB-01 | frontend | UI plantillas + editor de rúbrica de curso (If-Match) | U01.a | AC-5 | `rubric-editor.component.spec.ts` |
| **U01.b2** | T-WB-01 | frontend | UI overlays de desafío + perfil efectivo | U01.a | AC-6 | `overlay-editor.component.spec.ts` |
| **U01.c** | T-WB-01 | pruebas | Tests de tab Rúbricas | U01.a | AC-5,AC-6 | `rubrics/*.spec.ts` |
| **U02.a** | T-WB-02 | contrato | Modelos + `GoldenSetsApiService` + `GoldenSetsStore` | U00.a | AC-7..AC-10 | `golden-sets-api.service.spec.ts` |
| **U02.b** | T-WB-02 | frontend | UI sets + editor de caso con chat | U02.a | AC-7,AC-8 | `golden-set-detail.component.spec.ts` |
| **U02.b2** | T-WB-02 | frontend | UI import wizard + minería + sintéticos + propuestas | U02.a | AC-9,AC-10 | `import-wizard.component.spec.ts` |
| **U02.c** | T-WB-02 | pruebas | Tests de tab Golden Set | U02.a | AC-7..AC-10 | `golden-sets/*.spec.ts` |
| **U03.a** | T-WB-03 | contrato | Modelos + `SkillsApiService` + `SkillsStore` | U00.a | AC-11..AC-14 | `skills-api.service.spec.ts` |
| **U03.b** | T-WB-03 | frontend | UI catálogo + editor Markdown + sanitización + estimador tokens | U03.a | AC-11..AC-13 | `skill-editor.component.spec.ts` |
| **U03.b2** | T-WB-03 | frontend | UI tags + attachments/orden + uso + reemplazo | U03.a | AC-14 | `skill-attachments.component.spec.ts` |
| **U03.c** | T-WB-03 | pruebas | Tests de tab Skills | U03.a | AC-11..AC-14 | `skills/*.spec.ts` |
| **U04.a** | T-WB-04 | contrato | Modelos + `CalibrationApiService` + `CalibrationStore` + polling | U00.a | AC-15..AC-17 | `calibration-api.service.spec.ts` |
| **U04.b** | T-WB-04 | frontend | UI wizard + monitor + métricas + activación | U04.a | AC-15,AC-16 | `calibration-monitor.component.spec.ts` |
| **U04.b2** | T-WB-04 | frontend | UI subcalibración jerárquica + assignments + pending | U04.a | AC-17 | `hierarchical-calibration.component.spec.ts` |
| **U04.c** | T-WB-04 | pruebas | Tests de tab Calibration | U04.a | AC-15..AC-17 | `calibration/*.spec.ts` |
| **U05.a** | T-WB-05 | contrato | Modelos + `ShadowApiService` + `ModelsStore` + SSE | U00.a | AC-18,AC-19 | `shadow-api.service.spec.ts` |
| **U05.b** | T-WB-05 | frontend | UI comparador shadow + recomendación | U05.a | AC-18 | `shadow-comparison.component.spec.ts` |
| **U05.b2** | T-WB-05 | frontend | UI credenciales/modelos/chat/uso/asignación | U05.a | AC-19 | `model-management.component.spec.ts` |
| **U05.c** | T-WB-05 | pruebas | Tests de tab Shadow/Modelos | U05.a | AC-18,AC-19 | `shadow-models/*.spec.ts` |
| **U06.a** | T-WB-06 | pruebas | E2E Playwright contra perfil `workbench` (2xx/4xx/5xx) | U01..U05.b | AC-1..AC-20 | `e2e/*.spec.ts` |
| **U06.b** | T-WB-06 | pruebas | Config de cobertura/CI + `tsc`/lint/build gate | U00.b | AC-20 | `vitest.config.ts`, `.github/workflows/frontend.yml` |

**Particiones y fusiones**

| Tarea | Decisión | Motivo |
|---|---|---|
| T-WB-02 (Golden Sets) | Partida en `.a`/`.b`/`.b2`/`.c` | Sets+casos y wizard de import son superficies grandes e independientes de archivo |
| T-WB-04 (Calibration) | `.a`/`.b`/`.b2`/`.c` | Monitor/activación vs subcalibración jerárquica no comparten archivos |
| T-WB-00 core | No se fusiona con ningún tab | Archivos centrales (`core/**`, `app.config.ts`, `app.routes.ts`) con **único dueño** (`decomposition.md:74-85`) |
| Todas las features | Unidades por feature con carpetas disjuntas | Garantiza paralelismo sin pisar archivos |

### 5.3 Grafo de dependencias (DAG), carriles y camino crítico

```
                       U00.a (scaffold + modelos + fixtures + interfaces)
                         │
        ┌────────────────┼───────────────────────────────┐
        │                │                               │
      U00.b            U01.a  U02.a  U03.a  U04.a  U05.a  U00.c
        │                │      │      │      │      │
        │        ┌───────┼──────┼──────┼──────┼──────┼──────┐
        │     U01.b  U02.b  U03.b  U04.b  U05.b  (cada .a → .b, .b2, .c)
        │     U01.b2 U02.b2 U03.b2 U04.b2 U05.b2
        │     U01.c  U02.c  U03.c  U04.c  U05.c
        │                │
        └────────────► U06.b
                         │
   U01.b,U01.b2,U02.b,U02.b2,U03.b,U03.b2,U04.b,U04.b2,U05.b,U05.b2 ─► U06.a (E2E)
```

Lectura por carriles (se ejecutan en paralelo, tope 3 workers):

- **Carril A (fundaciones):** `U00.a → U00.b`, `U00.c`, `U06.b`.
- **Carril B (rúbricas + calibración):** `U01.*`, `U04.*` (comparten el concepto de perfil efectivo
  pero **no archivos**).
- **Carril C (golden sets + shadow/modelos):** `U02.*`, `U05.*`.
- **Carril D (skills):** `U03.*`.
- **Carril E (verificación):** `U06.a` (depende de todos los `.b`).

**Camino crítico:** `U00.a → U04.a → U04.b → U06.a` (el Cockpit concentra más lógica asíncrona:
polling + activación con preview token). La segunda ruta más larga es `U00.a → U02.a → U02.b2 → U06.a`.

**Cuello de botella:** `U00.a`. Todo el grafo lo espera; por eso se corta como contrato primero,
corta y validable (compila + expone tipos y fixtures).

**Paralelismo inicial:** tras validar `U00.a` quedan listas 5 unidades `.a` (una por tab) más `U00.c`;
con tope 3 se despachan primero `U04.a` (camino crítico), `U01.a` y `U02.a`, y el resto apenas hay
lugar (`scheduler.md:38-58`).

### 5.4 Tablas de trazabilidad

#### 5.4.1 Criterio → unidades → prueba → evidencia

| AC | Unidades | Prueba | Evidencia |
|---|---|---|---|
| AC-1 | U00.a, U00.b, U00.c | `core/http/mock-backend.interceptor.spec.ts` | modo conmutado sin rebuild; fixture devuelto |
| AC-2 | U00.b, U00.c | `core/http/request-context.interceptor.spec.ts` | `X-Request-Id`+`traceparent` presentes; `requestId` en banner |
| AC-3 | U00.b, U00.c | `core/http/idempotency.interceptor.spec.ts` | key estable en retry; whitelist de 4 rutas |
| AC-4 | U00.b, U00.c, U06.a | `core/http/problem-detail.interceptor.spec.ts` + `e2e/authorization.spec.ts` | 401/403/409 renderizados; sin stacktrace |
| AC-5 | U01.a, U01.b, U01.c | `rubric-editor.component.spec.ts` | `If-Match` enviado; 409 revisión obsoleta mostrado |
| AC-6 | U01.a, U01.b2, U01.c | `overlay-editor.component.spec.ts` | `baselineVersionId` + `effective` renderizado |
| AC-7 | U02.a, U02.b, U02.c | `golden-set-detail.component.spec.ts` | badges de estado; publish 3–5; errores 409/422 |
| AC-8 | U02.a, U02.b, U02.c | `case-editor.component.spec.ts` | roles normalizados; scores 0–100 |
| AC-9 | U02.a, U02.b2, U02.c | `import-wizard.component.spec.ts` | 4 fases; fila inválida; commit bloqueado |
| AC-10 | U02.a, U02.b2, U02.c | `interactions.component.spec.ts` | diff de anonimización; 202 sintético; propuestas |
| AC-11 | U03.a, U03.b, U03.c | `skill-editor.component.spec.ts` | versiones/clon/favorito exacto |
| AC-12 | U03.a, U03.b, U03.c | `markdown-view.spec.ts` | imágenes/links/HTML rechazados; código literal |
| AC-13 | U03.a, U03.b, U03.c | `token-estimator.component.spec.ts` | recomputa al cambiar; `withinLimit` |
| AC-14 | U03.a, U03.b2, U03.c | `skill-attachments.component.spec.ts` | orden persistido; uso histórico; reemplazo |
| AC-15 | U04.a, U04.b, U04.c | `calibration-monitor.component.spec.ts` | polling a terminal; sin botón cancelar |
| AC-16 | U04.a, U04.b, U04.c | `activation-dialog.component.spec.ts` | preview token; migrable/bloqueada; 409 |
| AC-17 | U04.a, U04.b2, U04.c | `hierarchical-calibration.component.spec.ts` | 404 de activa = null; rebase |
| AC-18 | U05.a, U05.b, U05.c | `shadow-comparison.component.spec.ts` | métricas + recomendación; Idempotency-Key |
| AC-19 | U05.a, U05.b2, U05.c | `model-management.component.spec.ts` | `secrets` nunca renderizados; SSE/chat |
| AC-20 | U06.a, U06.b | `e2e/*.spec.ts` + `vitest --coverage` | gate completo verde; cobertura ≥90% |

#### 5.4.2 Tarea → unidades

| Tarea | Unidades | Estado |
|---|---|---|
| T-WB-00 | U00.a, U00.b, U00.c | todas cubiertas |
| T-WB-01 | U01.a, U01.b, U01.b2, U01.c | todas cubiertas |
| T-WB-02 | U02.a, U02.b, U02.b2, U02.c | todas cubiertas |
| T-WB-03 | U03.a, U03.b, U03.b2, U03.c | todas cubiertas |
| T-WB-04 | U04.a, U04.b, U04.b2, U04.c | todas cubiertas |
| T-WB-05 | U05.a, U05.b, U05.b2, U05.c | todas cubiertas |
| T-WB-06 | U06.a, U06.b | todas cubiertas |

#### 5.4.3 Unidad → archivos (propiedad exclusiva)

| Unidad | Archivos (exactos) |
|---|---|
| U00.a | `package.json`, `angular.json`, `tsconfig*.json`, `proxy.conf.json`, `src/main.ts`, `src/index.html`, `src/environments/*`, `src/app/app.config.ts`, `src/app/app.routes.ts`, `src/app/app.component.*`, `src/app/shared/models/api.models.ts`, `src/app/core/config/*`, `src/app/data/mock/fixtures.seed.ts`, `src/app/data/mock/fixtures.golden-set.ts` |
| U00.b | `src/app/core/http/*.interceptor.ts`, `src/app/core/http/problem-detail.model.ts`, `src/app/core/context/*`, `src/app/core/auth/*`, `src/app/core/util/*`, `src/app/core/ui/*`, `src/app/features/shell/*`, `src/app/data/mock/mock-router.ts` |
| U00.c | `src/app/core/**/*.spec.ts`, `src/test/**` |
| U01.a | `src/app/features/rubrics/models/*`, `…/data-access/rubrics-api.service.ts`, `…/data-access/rubrics-store.ts` |
| U01.b | `…/rubrics/feature/rubric-*.component.*`, `…/rubrics/ui/template-*.component.*` |
| U01.b2 | `…/rubrics/feature/overlay-*.component.*`, `…/rubrics/ui/effective-profile.component.*` |
| U01.c | `…/rubrics/**/*.spec.ts` |
| U02.a | `src/app/features/golden-sets/models/*`, `…/data-access/golden-sets-api.service.ts`, `…/data-access/golden-sets-store.ts` |
| U02.b | `…/golden-sets/feature/golden-set-*.component.*`, `…/ui/case-editor.component.*`, `…/ui/transcript-chat.component.*` |
| U02.b2 | `…/golden-sets/feature/import-wizard.component.*`, `…/ui/row-errors.component.*`, `…/ui/eligible-interactions.component.*`, `…/ui/synthetic-generator.component.*`, `…/ui/update-proposals.component.*` |
| U02.c | `…/golden-sets/**/*.spec.ts` |
| U03.a | `src/app/features/skills/models/*`, `…/data-access/skills-api.service.ts`, `…/data-access/skills-store.ts` |
| U03.b | `…/skills/feature/skill-catalog.component.*`, `…/ui/skill-editor.component.*`, `…/ui/markdown-view.component.*`, `…/ui/token-estimator.component.*` |
| U03.b2 | `…/skills/ui/tag-manager.component.*`, `…/ui/attachment-list.component.*`, `…/ui/usage-history.component.*`, `…/ui/skill-replacement.component.*` |
| U03.c | `…/skills/**/*.spec.ts` |
| U04.a | `src/app/features/calibration/models/*`, `…/data-access/calibration-api.service.ts`, `…/data-access/calibration-store.ts` |
| U04.b | `…/calibration/feature/calibration-wizard.component.*`, `…/ui/run-monitor.component.*`, `…/ui/metrics-table.component.*`, `…/ui/activation-dialog.component.*` |
| U04.b2 | `…/calibration/feature/hierarchical-calibration.component.*`, `…/ui/assignments-panel.component.*`, `…/ui/pending-evaluations.component.*` |
| U04.c | `…/calibration/**/*.spec.ts` |
| U05.a | `src/app/features/shadow-models/models/*`, `…/data-access/shadow-api.service.ts`, `…/data-access/models-store.ts`, `…/data-access/sse.ts` |
| U05.b | `…/shadow-models/feature/shadow-runs.component.*`, `…/ui/shadow-comparison.component.*` |
| U05.b2 | `…/shadow-models/feature/model-management.component.*`, `…/ui/credential-form.component.*`, `…/ui/model-chat.component.*` |
| U05.c | `…/shadow-models/**/*.spec.ts` |
| U06.a | `e2e/*.spec.ts`, `e2e/fixtures/*`, `playwright.config.ts` |
| U06.b | `vitest.config.ts`, `eslint.config.js`, `.github/workflows/frontend.yml` (repo frontend) |

> Ningún archivo aparece en dos unidades que puedan correr a la vez; `core/**` y `app.config.ts`/
> `app.routes.ts` tienen dueño único (`U00.*`), y `vitest.config.ts`/`playwright.config.ts` quedan en
> `U06.b`/`U06.a` (`decomposition.md:74-85`).

### 5.5 Gates previstos y preguntas al usuario

| Gate | Bloquea a | Pregunta concreta |
|---|---|---|
| **G-1** Infra workbench | Todo E2E Live | ¿Se crea `compose.workbench.yaml` + `proxy.conf.json` (frontend + gateway-mock + courses-mock) o el Workbench corre con `ng serve` + proxy directo a `llm-service:8086`? El archivo está referenciado y ausente (`scripts/up.sh:59-61`). |
| **G-2** Dependencias frontend | U00.a | ¿Se aprueban Angular 21 + Vitest + Playwright + `ngx-markdown`/gráficos? `AGENTS.md §3` exige consultar nuevas dependencias. |
| **G-3** Contrato ↔ implementación | U02.*, U03.*, U05.* | Ante divergencias (§6.2), ¿el Workbench consume el **comportamiento real** del backend o espera una corrección de contrato? Propuesta: consumir comportamiento real y reportar. |
| **G-4** Identidad de workbench | U00.b, U06.a | ¿El modo Live usa el bypass `llm.workbench.enabled=true` (sin headers, más simple con el CORS actual) o el Workbench envía headers `X-*`/Bearer (requiere que el Gateway los agregue o que se amplíe el CORS)? El CORS actual solo permite `Content-Type, Idempotency-Key, X-Request-Id, traceparent`. |
| **G-5** Endpoints admin en Mock | U05.b2 | ¿Se acepta que `/admin/**` sea **solo Live** (fixtures Mock incompletos) o se pide diseñar fixtures admin? |
| **G-6** Fallos preexistentes | Fuera de US | ¿Se incluyen como unidades de corrección `F1` (robustez 404 de `evaluator-shell`) y `F2` (alinear `summary-page.spec.ts`), o quedan del equipo dueño? `AGENTS.md §3.4` ordena reportar, no refactorizar. |

### 5.6 Estrategia de verificación y Quality Gate

**Comandos del gate (se ejecutan en el repo del frontend, no en `llm-service`):**

```bash
npm ci
npx tsc -p tsconfig.app.json --noEmit          # strict
npm run lint                                   # ESLint + Angular ESLint
npm test -- --coverage --coverage.thresholds.lines=90    # Vitest (jsdom)
npm run build -- --configuration=production
npx playwright install --with-deps && npm run e2e        # contra perfil workbench
git diff --check
```

**Criterios de aceptación del gate:**

1. `tsc --noEmit` sin errores (strict, `noUncheckedIndexedAccess`).
2. Cobertura unitaria **≥90%** (líneas/branches) medida con `@vitest/coverage-v8`.
3. `build --configuration=production` sin errores ni warnings bloqueantes.
4. E2E Playwright: por cada tab, un camino **2xx** y al menos un **4xx** de negocio (401/403/409/422)
   y un **5xx** simulado (Mock) mostrando el banner sin congelar la UI (`AGENTS.md §5.3`).
5. Evidencia por AC con `archivo:línea`, comando y salida.

**Manejo de errores E2E por escenario** (obligatorio, `AGENTS.md §5`):

- Éxito: crear borrador de GS → agregar 3 casos → publicar → nueva versión → correr calibración → activar.
- Validación: publicar GS con 2 casos (409); puntajes fuera de rango (422); `If-Match` obsoleto (409).
- Servidor/red: apagar backend en Mock/Live y verificar banner + no pérdida de estado del formulario.
- Idempotencia: reenviar el mismo `Idempotency-Key` y observar el 422 documentado (§6.2).
- Autorización: sin scope (401) y docente de otro curso (403).

**Verificación independiente (rol `verificador`, `worker-roles.md:24-32`):**
se verifica el diff de las unidades de **contrato** (U00.a y todos los `.a`), el core de seguridad
(U00.b) y cualquier diff que exceda lo previsto. El resto alcanza con la validación del coordinador.

**Cierre:** `/revisar-pr` completo y limpio con `preflight --local` + `project-pr-review` sobre la rama
del frontend; tope 2 rondas de corrección (`project-us-orchestrator/SKILL.md:180-198`).

---

## 6. Anexos

### 6.1 Contrato HTTP consumido (superficie completa)

Base `app.api.private-path = /api/llm`. `IK` = `Idempotency-Key` requerido; `IM` = `If-Match`
requerido; `SSE` = stream.

| Tab | Método | Path | Request | Respuesta |
|---|---|---|---|---|
| 1 | GET | `/rubric-templates` | — | `TemplatePage` |
| 1 | GET | `/admin/rubric-templates` | — | `TemplatePage` |
| 1 | POST | `/admin/rubric-templates` | `RubricInput` | 201 `RubricVersion` |
| 1 | PATCH | `/admin/rubric-templates/{id}` | `RubricInput` + IM | `RubricVersion` |
| 1 | POST | `/admin/rubric-templates/{id}/publish` | — | `void` |
| 1 | POST | `/admin/rubric-templates/{id}/next-version` | — | 201 `RubricVersion` |
| 1 | GET | `/courses/{courseId}/rubrics` | — | `RubricPage` |
| 1 | GET | `/courses/{courseId}/rubrics/{versionId}` | — | `RubricVersion` |
| 1 | POST | `/courses/{courseId}/rubrics` | `{templateVersionId,name}` | 201 `RubricVersion` |
| 1 | PATCH | `/courses/{courseId}/rubrics/{versionId}` | `RubricInput` + IM | `RubricVersion` |
| 1 | POST | `/courses/{courseId}/rubrics/{versionId}/next-version` | — | 201 `RubricVersion` |
| 1 | POST | `/courses/{courseId}/rubrics/{versionId}/publish` | — | 204 |
| 1 | GET | `/courses/{courseId}/rubric-overlays` | — | `CourseOverlayPage` |
| 1 | GET | `/courses/{courseId}/challenges/{challengeId}/rubric-overlay` | — | `ChallengeOverlayPage` |
| 1 | GET | `…/rubric-overlay/{versionId}` | — | `ChallengeOverlayVersion` |
| 1 | POST | `…/rubric-overlay` | `{name,baselineVersionId}` | 201 `ChallengeOverlayVersion` |
| 1 | PATCH | `…/rubric-overlay/{versionId}` | `OverlayInput` + IM | `ChallengeOverlayVersion` |
| 1 | POST | `…/rubric-overlay/{versionId}/publish` | — | 204 |
| 1 | POST | `…/rubric-overlay/{versionId}/next-version` | — | 201 `ChallengeOverlayVersion` |
| 1 | GET | `…/rubric-overlay/{versionId}/effective` | — | `EffectiveProfileResponse` |
| 2 | POST | `/courses/{courseId}/golden-sets/copy-from-base/{baseVersionId}` | — | 201 `CourseGoldenSetVersion` |
| 2 | GET | `/courses/{courseId}/golden-sets` | — | `GoldenSetPage` |
| 2 | POST | `/courses/{courseId}/golden-sets` | `{name}` | 201 `CourseGoldenSetVersion` |
| 2 | POST | `…/golden-sets/{versionId}/cases` | `GoldenSetCaseInput` | 201 `GoldenSetCaseSummary` |
| 2 | GET | `…/golden-sets/{versionId}` | — | `GoldenSetDetail` |
| 2 | PATCH | `…/golden-sets/{versionId}/cases/{caseId}` | `GoldenSetCaseInput` | 200 `GoldenSetCaseSummary` |
| 2 | POST | `…/golden-sets/{versionId}/publish` | — | 200 |
| 2 | POST | `…/golden-sets/{versionId}/next-version` | — | 201 `CourseGoldenSetVersion` |
| 2 | DELETE | `…/golden-sets/{versionId}` | — | 204 |
| 2 | POST | `/courses/{courseId}/golden-set-imports` | `ImportRequest` + IK | 201 `ImportBatch` |
| 2 | POST | `…/golden-set-imports/{batchId}/validate` | — | `ImportBatch` |
| 2 | PATCH | `…/golden-set-imports/{batchId}/rows/{rowNumber}` | `Json` | 200 (contrato 204) |
| 2 | POST | `…/golden-set-imports/{batchId}/commit` | — | 201 |
| 2 | GET | `/courses/{courseId}/golden-set-update-proposals` | — | `GoldenSetUpdateProposal[]` |
| 2 | GET | `/courses/{courseId}/eligible-interactions` | — | `EligibleInteractionPage` |
| 2 | POST | `…/eligible-interactions/{interactionId}/anonymize-preview` | — | `Json` (200) |
| 2 | POST | `/courses/{courseId}/synthetic-golden-set-cases` | `{count?}` | 202 `SyntheticProposalResult` |
| 3 | GET | `/evaluator-skill-catalog` | query | `CatalogEntry[]` |
| 3 | GET | `/evaluator-skills` (legacy) | `?tag` | `EvaluatorSkillResponse[]` |
| 3 | POST | `/evaluator-skills` | `CreateSkillRequest` | 201 `SkillVersionResponse` |
| 3 | GET | `/evaluator-skills/{skillKey}/versions` | — | `SkillVersionResponse[]` |
| 3 | POST | `/evaluator-skills/{skillKey}/versions` | `CreateSkillVersionRequest` | 201 |
| 3 | PATCH | `/evaluator-skills/{skillKey}` | `UpdateSkillMetadataRequest` | `SkillVersionResponse` |
| 3 | PATCH | `/evaluator-skills/{skillKey}/visibility` | `SkillVisibilityRequest` | `SkillVersionResponse` |
| 3 | POST | `/evaluator-skill-versions/{id}/transitions` | `SkillTransitionRequest` | `SkillVersionResponse` |
| 3 | POST | `/evaluator-skill-versions/{id}/clones` | `CloneSkillRequest` | 201 |
| 3 | POST | `/evaluator-skill-versions/{id}/favorite` | — | 204 |
| 3 | DELETE | `/evaluator-skill-versions/{id}/favorite` | — | 204 |
| 3 | GET | `/evaluator-skills/favorites` | — | `SkillFavoriteView[]` |
| 3 | POST | `/evaluator-skills/{skillKey}/favorites/migrate` | query from/to | 204 |
| 3 | GET | `/evaluator-skill-tags` | query | `SkillTagResponse[]` |
| 3 | POST | `/evaluator-skill-tags/promote` | `PromoteSkillTagRequest` | `SkillTagResponse` |
| 3 | PUT | `/courses/{courseId}/evaluator-skill-catalog/order` | `SkillOrderRequest` | 204 |
| 3 | POST | `/courses/{courseId}/evaluator-skill-attachments` | `SkillAttachmentRequest` | `SkillVersionResponse[]` |
| 3 | GET | `/courses/{courseId}/evaluator-skill-usage` | query (`limit`, `offset` opcionales) | `SkillUsageResponse[]` |
| 3 | POST | `/evaluator-skill-versions/{id}/replacements` | `SkillReplacementRequest` | 201 |
| 3 | POST | `/evaluator-skill-context/estimate` | query `model` + map | `ContextBudgetEstimateResponse` |
| 4 | GET | `/courses/{courseId}/calibrations` | — | `CalibrationPage` |
| 4 | GET | `/courses/{courseId}/calibrations/stability-groups` | — | `StabilityPage` |
| 4 | POST | `/courses/{courseId}/calibrations` | `{rubricVersionId,goldenSetVersionId}` + IK | 202 `Run` |
| 4 | GET | `/courses/{courseId}/calibrations/{runId}` | — | `Run` |
| 4 | POST | `…/calibrations/{runId}/activate-preview` | — | `ActivationPreview` |
| 4 | POST | `…/calibrations/{runId}/activate` | `{previewToken,challengeIds}` | `ActiveCalibration` |
| 4 | GET | `/courses/{courseId}/active-calibration` | — | `ActiveCalibration` / 404 |
| 4 | GET | `/courses/{courseId}/challenge-calibration-assignments` | — | `AssignmentPage` |
| 4 | GET | `/courses/{courseId}/pending-evaluations` | — | `PendingEvaluationPage` |
| 4 | GET | `/courses/{courseId}/model-deployments` | — | `ModelDeploymentPage` |
| 4 | POST | `/courses/{courseCohorteId}/challenge-calibrations` | `ChallengeCalibrationRequest` | `ChallengeOverlay` |
| 4 | PUT | `…/challenge-calibrations/{challengeId}/draft` | `ChallengeCalibrationDraftRequest` | `ChallengeOverlay` |
| 4 | POST | `…/challenge-calibrations/{challengeId}/rebase` | `RebaseRequest` | `ChallengeOverlay` |
| 4 | GET | `…/challenge-calibrations/{challengeId}/reviews` | — | `ChallengeOverlay` |
| 4 | GET | `…/calibrations/{runId}/metrics` | — | `CalibrationMetricsResponse` |
| 5 | GET | `/courses/{courseId}/shadow-runs` | — | `Page` |
| 5 | POST | `/courses/{courseId}/shadow-runs` | `Request` + IK | 202 `ShadowRun` |
| 5 | GET | `/courses/{courseId}/shadow-runs/{runId}` | — | `ShadowRun` |
| 5 | GET | `/admin/providers` | — | `ProviderPage` |
| 5 | GET | `/admin/provider-credentials` | — | `CredentialPage` |
| 5 | POST | `/admin/provider-credentials` | `CreateCredential` | `CredentialSummary` |
| 5 | DELETE | `/admin/provider-credentials/{id}` | — | `void` |
| 5 | POST | `/admin/provider-credentials/{id}/discover-models` | — | `ModelPage` |
| 5 | POST | `/admin/provider-credentials/{id}/test-model` | `CreateDeployment` | `ChatResponse` |
| 5 | POST | `/admin/provider-credentials/{id}/deployments` | `CreateDeployment` | `Deployment` |
| 5 | GET | `/admin/evaluator-models` | — | `DeploymentPage` |
| 5 | GET | `/admin/evaluator-models/active` | — | `Deployment?` |
| 5 | GET | `/admin/evaluator-models/calibration-target` | — | `Deployment?` |
| 5 | GET | `/admin/evaluator-models/events` | — | SSE |
| 5 | POST | `/admin/evaluator-models/{id}/chat` | `ChatRequest` | `ChatResponse` |
| 5 | POST | `/admin/evaluator-models/{id}/chat/stream` | `ChatRequest` | SSE |
| 5 | POST | `/admin/evaluator-models/{id}/activate` | — | `Deployment` |
| 5 | DELETE | `/admin/evaluator-models/{id}` | — | `void` |
| 5 | POST | `/admin/evaluator-models/{id}/select-for-calibration` | — | `Deployment` |
| 5 | GET | `/admin/evaluator-models/{id}/usage` | — | `Usage` |
| 5 | GET/PUT | `/model-assignments/{function}` | `Assignment` + IK | `Assignment` |

### 6.2 Divergencias contrato ↔ implementación a tolerar (no "arreglar")

Del reporte hermano `10-reporte…agente-2.md:590-627` y del mapeo de controladores; el Workbench debe
consumir el comportamiento real:

1. `GET /golden-sets/{versionId}` devuelve `GoldenSetDetail` sin `challengeContext`, `metadata`,
   `author`, `reviewState` ni `scoreJustifications` por caso.
2. `POST /golden-sets` ignora `copyFromBaseVersionId` (la copia tiene ruta propia).
3. `CourseGoldenSetVersion` devuelto en create/copy/next-version no incluye `name` ni `cases`.
4. `publish` responde 200 sin body; `commit` responde 201 sin body.
5. `PATCH row` de import: contrato 204, implementación 200.
6. `Idempotency-Key` real solo en `POST /golden-set-imports` (y las otras 3 mutaciones clave).
7. Replay de import con la misma clave lanza `DuplicateKeyException` → **422** (no devuelve el lote).
8. `GET /golden-set-update-proposals` devuelve array plano, no `{items}`.
9. Roles de transcript: contrato `STUDENT/TUTOR`; semilla usa `student/assistant`; el importador exige
   `STUDENT/TUTOR`.
10. `SUPERSEDED` documentado, sin transición observada en el código de curso.
11. Interacciones elegibles y sintéticos son **fixtures en memoria** (2 interacciones, 3 plantillas).
12. `GET /golden-sets` declara `page/size` pero no pagina.
13. Más de un error de negocio se mapea a **422** (no 400); la UI debe leer `detail`/`code` sin asumir
    un único formato.

### 6.3 PAR-14 y métricas de calibración (referencia para Tab 4)

```
error_dimension(c,d) = abs(score_modelo(c,d) - score_humano(c,d))
final(c)             = Σ score(c,d) * peso(d) / 100
error_final(c)       = abs(final_modelo(c) - final_humano(c))
MAE_final            = promedio(error_final(c))
max_error_individual = max(error_dimension(c,d))
```
`PASSED` ⇔ `MAE_final ≤ 5` **y** `max_error_individual ≤ 10`. La UI muestra MAE final, max individual
y el desglose por dimensión/subcriterio (`CalibrationMetric`), nunca un promedio por dimensión como
sustituto del máximo individual.

### 6.4 Trabajo descubierto (sin tarea), sujeto a decisión

| ID | Origen | Descripción | Tratamiento |
|---|---|---|---|
| F1 | `docs/registro/2026-09-24-fallos-preexistentes-suite-workbench.md:34-45` | `evaluator-shell` revienta con 404 de `active-calibration` (leer `error().status===404` como "sin calibración"). Gap real de robustez. | `AC-17` ya exige tratarlo; incluir la corrección en `U04.b2` si la pantalla se reutiliza, si no unidad `F1` con gate G-6. |
| F2 | `…:21-32` | `summary-page.spec.ts` desactualizada contra el flujo v2. | Unidad `F2` (solo tests) separada, con gate G-6. |
| F3 | `scripts/up.sh:59-61` | `compose.workbench.yaml` ausente. | Gate G-1. |
| F4 | `.github/workflows` | No hay workflow de frontend en este repo (no aplica aquí). | `U06.b` crea el workflow en el repo del frontend. |

### 6.5 Fuentes consultadas

- `project-us-orchestrator/SKILL.md` + `references/{decomposition,scheduler,worker-roles,sdd-artifacts,tpi-llm}.md`.
- `AGENTS.md` (§3 límites, §4 estándares, §5 verificación, §6 git/PR/gate).
- `docs/03-capacidades-de-ia/golden-set-y-calibracion/{01,02,03,04,05,06,07,08,09,10}.md`.
- `docs/04-seguridad-datos-y-cumplimiento/04-seguridad-y-gobierno-de-skills.md`.
- `docs/registro/2026-09-24-fallos-preexistentes-suite-workbench.md`.
- `docs/contracts/llm-service.openapi.yaml`.
- Código: controladores `app/src/main/java/.../llm/adapter/in/web/**`, `shadow/api/ShadowRunController.java`,
  `configuration/{WorkbenchCalibrationSeed,WorkbenchCorsConfiguration,GatewayIdentityFilter,RequestCorrelationFilter}.java`,
  `application.yml`, `application-workbench.yml`.

---

## 7. Resumen ejecutivo

- **Qué se construye:** una app Angular 21 standalone, `labs/angular/llm-workbench`, que ejecuta la superficie
  completa de Calibración (`/api/llm`) en dos modos conmutables: **Live** (proxy al Gateway/8086) y
  **Seed/Mock** (fixtures de `WorkbenchCalibrationSeed`).
- **Arquitectura:** package-by-feature, 5 tabs lazy, componentes standalone OnPush con Signals,
  servicios HTTP tipados + stores de signals, y 5 interceptores funcionales (contexto/traza,
  identidad, idempotencia, mock, RFC 7807).
- **Plan SDD:** 1 US (US-WB-1) con **20 criterios de aceptación**, 7 tareas marco y **26 unidades**
  cortadas "contrato primero" (`.a` modelos/servicios/store → `.b`/`.b2` UI → `.c` pruebas), con DAG,
  carriles, camino crítico y 3 tablas de trazabilidad.
- **Paralelismo:** tras `U00.a` arrancan en paralelo las 5 unidades de contrato; el cuello es `U00.a`
  y el camino crítico `U00.a → U04.a → U04.b → U06.a`.
- **Gate:** `tsc` estricto + lint + cobertura Vitest **≥90%** + build producción + E2E Playwright
  contra el perfil workbench, cubriendo 2xx/4xx/5xx.
- **Decisiones pendientes (gates):** infra `compose.workbench.yaml` (G-1), dependencias frontend
  (G-2), divergencias contrato↔implementación (G-3), esquema de identidad Live (G-4), admin solo
  Live (G-5) y fallos preexistentes (G-6).
