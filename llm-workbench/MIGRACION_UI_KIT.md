# Migración del Workbench al UI kit (`@2026-p4-fe/ui`)

Rama: `feature/workbench-migracion-ui-kit` (worktree `../workbench-migracion-ui-kit`, creada desde `fix/auditoria-decisiones-sprint1/grupo-a-skills-resiliencia`; `origin/develop` no contiene el workbench).
Referencias: FE `2026-P4-FE/2026-PIV-TPI-FE` (AGENTS.md, `docs/design/SKILL.md`, `docs/skills/*`) y kit `2026-P4-FE/2026-PIV-TPI-UI-KIT` (v0.7.1).
Copias locales de consulta: ver scratchpad de la sesión (`fe/`, `kit/`, `kit-api.txt` con inputs/outputs de cada `Generic*`).

## Decisiones del usuario
- Angular 22 + `@2026-p4-fe/ui ^0.7.1` + zoneless: AUTORIZADO.
- Alcance: SOLO capa visual (sin Transloco, SignalStore, LoggerService ni renombrar a inglés; textos de UI siguen en español).
- Rama nueva; no tocar los cambios Java sin commitear de la otra rama.

## Reglas (del AGENTS.md del FE, aplicables a lo visual)
- Componentes genéricos SOLO de `@2026-p4-fe/ui` (`GenericButton`, `GenericBadge`, `GenericCard`, `GenericModal`, `GenericSpinner`, `GenericEmptyState`, `GenericSelect`, `GenericInput`, `GenericTable`, `GenericTabs`, `GenericStepper`, `GenericCallout`...). Si falta uno: componer lo más cercano y dejar `// TODO(ui-kit#N)`; proponer issue en el repo del kit, NO crear copia local.
- Colores/espaciados desde tokens `--tpi-*` / variables del kit. Sin hex/rgb, sin `::ng-deep`, sin Tailwind ni clases utilitarias globales.
- Estilos de componente en `.css` plano (no `.scss`); `templateUrl`/`styleUrl` separados; `@if/@for/@switch`; `input()/output()`; `inject()`; OnPush; signals `readonly`.
- Accesibilidad WCAG 2.2 AA: sin `<div (click)>`, `aria-label` en controles solo-icono, `:focus-visible`, color no es el único indicador.
- Modales solo si no hay alternativa (página → drawer → inline); contenido denso con `GenericDisclosure`; listas con `GenericViewToggle` + `GenericPagination` cuando aplique.
- No correr `ng build`; verificar con lint + tests (`npm run lint`, `npm test`).
- Commits Conventional en inglés, SIN `Co-Authored-By`, sin push (CLAUDE.md del repo).
- No tocar contratos OpenAPI, BD, ni lógica de stores/servicios.

## Checklist

### Fase 0 — Preparación
- [x] Worktree + rama `feature/workbench-migracion-ui-kit`
- [x] `package.json`: Angular 22, `@2026-p4-fe/ui`, sin `zone.js`; lockfile partiendo del del FE (bug de arborist con vitest)
- [x] `main.ts` sin `zone.js`; `app.config.ts` zoneless + `ThemeService`/`AppearanceService`
- [x] `styles.scss` → `styles.css` con tokens del kit; `angular.json` actualizado
- [x] `index.html` con fuentes/script de apariencia del FE

### Fase 1 — Shell (hecho por el coordinador, falta verificar compilación)
- [x] `core/layout/`: sidebar (rail), topbar, bottom-nav, nav-icon-sprite, navigation
- [x] `features/shell/` reescrito (rail + topbar + franja de contexto + bottom-nav)
- [x] `workbench-context-bar` con `GenericBadge/Select/Callout/Button`
- [x] `lab-session-picker` con `GenericSelect` (mantener `id="wb-lab-session-selector"`)
- [x] `tsconfig*.json` / `eslint.config.js` compatibles con TS 6 y angular-eslint 22
- [x] Compila y arranca (`npm run lint`, `npm test` sin romper specs existentes)

### Fase 2 — `core/ui` → kit (eliminar duplicados)
- [x] `empty-state` → `GenericEmptyState`
- [x] `status-badge` → `GenericBadge` (mapa estado→tone)
- [x] `stepper` → `GenericStepper`
- [x] `loading-overlay` → `GenericSpinner`/`GenericSkeleton`
- [x] `problem-banner` → `GenericCallout` (mantener `role=alert`, requestId, referencias faltantes)
- [x] `confirm-dialog` → `GenericModal` + 2 `GenericButton`
- [x] Borrar los `core/ui/*` locales sin uso y sus `.scss`; actualizar imports

### Fase 3 — Features (un worker por feature; cada uno: plantillas, estilos `.css`, specs que dependan de clases/selectores)
- [x] `calibration/feature` (wizard, runs-list, run-detail, assignments, hierarchical)
- [x] `calibration/ui` (≈20 componentes)
- [x] `golden-sets`
- [x] `rubrics` + `rubric-packs`
- [x] `presets`
- [x] `skills`
- [x] `shadow-models`

### Fase 4 — Cierre
- [x] Cero `.scss`, cero hex/rgb en `.css`, cero `btn`/`form-control`/`wb-*` de UI genérica (grep)
- [x] `npm run lint` verde; `npm test` verde
- [~] e2e Playwright: smoke 4/4 verde en MOCK; lab-live y lab-session actualizados pero NO ejecutados (requieren backend/lab). Ajustar selectores (`e2e/*.spec.ts`) y `WORKBENCH_UI_CHECKLIST.md`
- [ ] Revisión de accesibilidad (teclado, `aria-*`, foco visible, contraste en tema claro/oscuro y apariencias arcade/sober)
- [ ] Capturas antes/después; README del workbench actualizado
- [ ] Listar componentes faltantes en el kit (issues propuestos, sin crearlos sin permiso)
- [x] Commit(s) locales por fase; sin push

## Orquestación (Orca, Run `run_39dc6635aa66`, workers Codex en este worktree)
| Worker | Zona | Dispatch | Estado |
|---|---|---|---|
| W1 | fundación: compila/lint/tests, `core/**`, lab-session | ctx_9703d87dfde1 | hecho y verificado |
| W2 | `calibration/feature` | ctx_83abee7006da | hecho y verificado |
| W3 | `calibration/ui` | ctx_99ee3dc3a238 | hecho y verificado |
| W4 | `golden-sets` | ctx_e7faf692822b | hecho y verificado |
| W5 | `rubrics` + `rubric-packs` | ctx_266afc3567fa | hecho y verificado |
| W6 | `presets` | ctx_5566892759f9 | hecho y verificado |
| W7 | `skills` | ctx_27a53ffdc6f2 | hecho y verificado |
| W8 | `shadow-models` | ctx_9a450d26abe5 | en curso |

Pendiente del coordinador al cerrar: borrar wrappers `core/ui` sin uso (empty-state, stepper, loading-overlay, confirm-dialog), grep final, lint+tests globales, e2e, commits locales por fase.

## Estado final (coordinador)
Commits locales en la rama (sin push): `78db521d` (shell+core) y `83b1e926` (features).
Verificado: `npx ng lint` verde; `npx ng test --no-watch` 315/315; `ngc -p tsconfig.app.json --noEmit` sin errores (strictTemplates); e2e smoke 4/4 en MOCK; capturas desktop/mobile revisadas.
No se corrió `ng build`. No se ejecutaron lab-live/lab-session (necesitan backend), ni `/impeccable audit`, ni revisión manual de teclado/lector de pantalla.

### Huecos del kit (proponer issues en 2026-PIV-TPI-UI-KIT; NO creados)
- `GenericInput`: sin `min/max/step`, sin `list/datalist` (puntajes numéricos, sugerencias de URL base); no hay range.
- `GenericBadge`: sin tonos semánticos info/warning/running (se mapean a tonos cercanos).
- `GenericRadioGroup`: sin insignias/metadatos por opción (resource-selector).
- `GenericTable`: sin modificador de fila semántico; pagina por defecto (se fuerza pageSize); celdas ricas requieren cellTemplates.
- `GenericCallout`: sin role=note.
- Falta `GenericSidebar` (rail portado del FE con TODO(ui-kit#36)).
- Tablas ricas de calibración (historial, métricas, preview de perfil) siguen como <table> semántica con TODO(ui-kit).

### Pendiente / seguimiento
- [ ] Correr lab-live y lab-session contra el lab y ajustar selectores (los <select> ahora son GenericSelect)
- [ ] `/impeccable audit` + revisión manual de accesibilidad (teclado, lector de pantalla, 200% zoom)
- [ ] Actualizar README.md y WORKBENCH_UI_CHECKLIST.md del workbench
- [ ] Emojis sueltos (p. ej. 🔑 ⚙️ en Modelos) -> GenericIcon/íconos del sprite
- [ ] Decidir si se abren los issues del kit
