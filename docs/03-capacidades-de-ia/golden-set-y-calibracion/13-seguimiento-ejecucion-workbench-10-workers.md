# Seguimiento de Ejecución: Workbench Calibración y Subcalibración (10 Workers)

> **Servicio:** `llm-service` (Tema 07)
> **Directiva:** `/goal` — Ejecución de plan completo con 10 workers OpenCode, resolución de ambigüedades y verificación rigurosa.
> **Artefacto de Plan:** [plan_workbench_calibracion_subcalibracion.md](file:///Users/rcoleman/.gemini/antigravity-cli/brain/79e2a287-ec8b-4bc1-8cba-b16a1202ef81/plan_workbench_calibracion_subcalibracion.md)
> **Fecha de Inicio:** 2026-10-04
> **Estado General:** ✅ COMPLETADO CON ÉXITO (Todas las Olas 0, 1, 2 y 3 Verificadas)

---

## 1. Tablero de Control de Olas y Workers

| Ola | Worker | Rol | Descripción / Dominio | Estado | Pruebas Focalizadas | Evidencia / Handoff |
|---|---|---|---|---|---|---|
| **WAVE 0** | **A01** | `contrato` | Fundaciones, tooling Angular 21, modelos base, config | ✅ COMPLETADO | `api.models.spec.ts` + `tsc` + Vitest 100% | [U01-fundaciones.md](file:///Users/rcoleman/orca/workspaces/tpi-llm/fix-auditoria-decisiones-sprint1-grupo-a-skills-resiliencia/llm-workbench/handoffs/U01-fundaciones.md) |
| **WAVE 1** | **A02** | `contrato` | Dominio de Calibración, API service, Store, Fixtures semilla | ✅ COMPLETADO | `calibration-api.service.spec.ts` + 34 tests 100% | [U02-calibration-contract.md](file:///Users/rcoleman/orca/workspaces/tpi-llm/fix-auditoria-decisiones-sprint1-grupo-a-skills-resiliencia/llm-workbench/handoffs/U02-calibration-contract.md) |
| **WAVE 1** | **A03** | `frontend` | Runtime core: 5 Interceptores HTTP, Shell, MockRouter, UI base | ✅ COMPLETADO | 129 tests interceptores/shell/UI + ESLint | [U03-runtime-core.md](file:///Users/rcoleman/orca/workspaces/tpi-llm/fix-auditoria-decisiones-sprint1-grupo-a-skills-resiliencia/llm-workbench/handoffs/U03-runtime-core.md) |
| **WAVE 2** | **A04** | `frontend` | Wizard de Calibración Global (Rúbricas, GS, Tokens, POST 202) | ✅ COMPLETADO | `calibration-wizard.component.spec.ts` (14 tests) | Formulario Wizard + Validaciones |
| **WAVE 2** | **A05** | `frontend` | Monitor de Corrida y Métricas PAR-14 (MAE ≤ 5, Max ≤ 10) | ✅ COMPLETADO | `run-monitor.component.spec.ts` + PAR-14 | Monitor sin cancelar + Métricas |
| **WAVE 2** | **A06** | `frontend` | Activación en 2 Pasos (`/activate-preview` + `/activate`) y Activa | ✅ COMPLETADO | `activation-dialog.component.spec.ts` (15 tests) | Modal 2 pasos + 404 como null |
| **WAVE 2** | **A07** | `frontend` | Subcalibración Jerárquica, Draft, Rebase, Precondición D-07 | ✅ COMPLETADO | `hierarchical-calibration.component.spec.ts` | Editor diferencias + Conflictos |
| **WAVE 2** | **A08** | `frontend` | Listado de Corridas, Asignaciones (`/assignments`), Pendientes | ✅ COMPLETADO | `assignments-panel.component.spec.ts` | Tablas y paneles de historial |
| **WAVE 2** | **A09** | `pruebas` | Integración de Flujos (Mock-backed) + Test Harness | ✅ COMPLETADO | `calibration-flow.integration.spec.ts` + Integration Suite | 352 tests / 98.8% cobertura |
| **WAVE 3** | **A10** | `pruebas` | E2E Playwright, CI Workflow y Gate de Calidad Final (≥90%) | ✅ COMPLETADO | `playwright test` (6/6 passed en 8.3s) | [U10-quality-gate.md](file:///Users/rcoleman/orca/workspaces/tpi-llm/fix-auditoria-decisiones-sprint1-grupo-a-skills-resiliencia/llm-workbench/handoffs/U10-quality-gate.md) |

---

## 2. Matriz de Cobertura de Criterios de Aceptación

- [x] **AC-C1:** Modo Live/Mock conmutable en runtime sin recarga, indicador visible (`mock-backend.interceptor.ts`, `workbench-context-bar.component.ts`).
- [x] **AC-C2:** Toda request lleva `X-Request-Id` (UUID) y `traceparent` (W3C standard); eco en banner de error (`request-context.interceptor.ts`, `problem-banner.component.ts`).
- [x] **AC-C3:** `Idempotency-Key` en `POST /calibrations`, persistente en reintento, regenerable (`idempotency.interceptor.ts`, `calibration-wizard.component.ts`).
- [x] **AC-C4:** Manejo de RFC 7807 (`ProblemDetail`) diagnosticando por `code` sin fuga de datos sensibles (`problem-detail.interceptor.ts`, `problem-detail.model.ts`).
- [x] **AC-C5:** Wizard de calibración: Rúbrica y GS publicados, modelo elegido por servidor, presupuesto de tokens (D-153), POST 202 (`calibration-wizard.component.ts`).
- [x] **AC-C6:** Monitor: Polling progresivo, sin botón cancelar (D-155), timeline de estados (`run-monitor.component.ts`).
- [x] **AC-C7:** Métricas PAR-14: MAE ponderado final $\le 5$, Error individual $\le 10$, desglose por dimensión (`metrics-table.component.ts`).
- [x] **AC-C8:** Historial de corridas y agrupación de estabilidad (`stability-groups.component.ts`, `calibration-runs-list.component.ts`).
- [x] **AC-C9:** Activación en 2 pasos: `/activate-preview` $\rightarrow$ `/activate`, gestión de 409 por preview obsoleto (`activation-dialog.component.ts`).
- [x] **AC-C10:** Consulta `/active-calibration`: status 404 tratado como `null` ("sin calibración activa") sin banner de error (`active-calibration-panel.component.ts`).
- [x] **AC-C11:** Subcalibración jerárquica: Draft, Rebase, Reviews, respeto de Precondición D-07 (bloqueo si no hay activa) (`hierarchical-calibration.component.ts`).
- [x] **AC-C12:** Consulta y visualización de `/challenge-calibration-assignments` y `/pending-evaluations` (`assignments-panel.component.ts`, `pending-evaluations.component.ts`).
- [x] **AC-C13:** Fixtures offline reflejan semilla `WorkbenchCalibrationSeed` exacta (curso `2222...`, actor `1111...`) (`fixtures.calibration.ts`, `mock-router.ts`).
- [x] **AC-C14:** Gate de Calidad Final: TypeScript `strict`, ESLint limpio, Vitest $\ge 90\%$ cobertura (98.82% alcanzado), compilación prod en 0.98s, Playwright 6/6 pasando (`U10-quality-gate.md`).

---

# 4. Auditoría de Botones y Funciones (3 Agentes Paralelos)

A pedido del usuario, se ejecutó una auditoría exhaustiva con 3 agentes especializados para certificar que el Workbench cuenta con todas las funciones y botones requeridos por el dominio y las decisiones arquitecturales (ADR / D-xxx), y que carece estrictamente de botones o controles prohibidos.

- **Auditor 1:** Calibración Global y Monitoreo (`scratch/audit_outputs/audit_agent_1_global.md`)
- **Auditor 2:** Subcalibración Jerárquica y Rebase (`scratch/audit_outputs/audit_agent_2_hierarchical.md`)
- **Auditor 3:** Shell, Navegación, Asignaciones e Identidad (`scratch/audit_outputs/audit_agent_3_shell.md`)

### A. Botones Prohibidos (100% Ausentes — Cumplimiento Estricto)
- 🚫 **Sin botón cancelar** en el monitor de calibración (Regla D-155: backend no soporta transición de cancelación).
- 🚫 **Sin botón reintentar** en el monitor de calibración (Regla D-156: no hay reintento automático sobre corrida fallida).
- 🚫 **Sin selector de modelo de lenguaje** en el Wizard de Calibración (el modelo es fijado exclusivamente por el servidor según la asignación de plataforma).
- 🚫 **Sin botones destructivos** de base de datos (DROP, DELETE, TRUNCATE) — la BD es sagrada.
- 🚫 **Sin inputs de API Key** ni almacenamiento de credenciales en `localStorage`.

### B. Botones y Funciones Requeridas Implementadas y Verificadas
- ✅ **Wizard Global:** Navegación en 4 pasos, selección de recursos publicados, cálculo de presupuesto de tokens (D-153), y botón `Iniciar Calibración` con `Idempotency-Key` (POST 202).
- ✅ **Monitor de Corrida:** Polling en vivo, timeline visual de estados, métricas PAR-14 accesibles con botón `Ver métricas PAR-14`.
- ✅ **Activación en 2 Pasos:** `Generar preview` (`POST /activate-preview`) $\rightarrow$ `Confirmar activación` (`POST /activate`) con mitigación de 409 por preview obsoleto.
- ✅ **Subcalibración Jerárquica:** Precondición D-07 (bloqueo total si `activeCalibration == null`), edición de pesos de dimensiones con validación de suma 100%, guardado de borrador (`PUT /draft`), rebase (`POST /rebase`) y resolución fila por fila de conflictos (`Adoptar Base` / `Mantener Override`).
- ✅ **Navegación Completa:** Pestañas superiores (Calibración Global, Subcalibración Jerárquica, Historial de Corridas, Asignaciones & Pendientes) con sincronización activa.
- ✅ **Asignaciones & Pendientes:** Página dedicada montando tabla de régimen por desafío (`/challenge-calibration-assignments`) y cola de entregas bloqueadas (`/pending-evaluations`).
- ✅ **Barra de Contexto:** Conmutador en caliente LIVE/MOCK con badge de estado y propagación de W3C Trace Context (`traceparent`) y `X-Request-Id`.

---

## 5. Evidencia del Gate de Calidad Final Post-Remediación

Ejecutado desde la raíz de `labs/angular/llm-workbench/`:

```bash
# 1. Typecheck estricto
npx tsc -p tsconfig.app.json --noEmit
# Resultado: EXIT 0 (0 errores)

# 2. Análisis estático ESLint
npm run lint
# Resultado: EXIT 0 (0 errores, 0 advertencias)

# 3. Compilación de Producción
npm run build -- --configuration=production
# Resultado: EXIT 0 (dist/llm-workbench generado, Initial total 314.95 kB, chunks lazy por página)

# 4. Suite Completa Vitest con Cobertura V8
npm test -- --coverage
# Resultado: EXIT 0
# - 44/44 test files pasados (100%)
# - 358/358 pruebas unitarias e integración pasadas (100%)
# - Cobertura global:
#   * Statements: 98.69%
#   * Branches:   93.56%
#   * Functions:  99.24%
#   * Lines:      98.68% (Umbral requerido: ≥ 90%)

# 5. Suite End-to-End con Playwright
npx playwright test
# Resultado: EXIT 0 (6/6 tests pasando en 9.8s)
```
