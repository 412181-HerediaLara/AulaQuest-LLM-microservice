# llm-workbench

Workbench Angular 21 del Tema 07 (sesión de laboratorio, cohortes, rúbricas, presets, golden sets y calibración).

## Requisitos

- Node.js compatible con Angular 21.
- Dependencias instaladas con `npm install` (no hay `package-lock.json` versionado en esta carpeta).

## Instalación del UI kit privado

Este Workbench depende del paquete de componentes `@2026-p4-fe/ui`, publicado en **GitHub Packages** como paquete **privado**. `npm install` falla con un 404 de registro si no tenés configurado el acceso, porque el paquete no está en el registro público de npm.

Antes de `npm install`:

1. **Acceso a la organización:** tu cuenta de GitHub debe pertenecer a la organización `2026-P4-FE` (quien publica y posee el paquete). Sin membresía, el token no puede leer el paquete aunque tenga el permiso correcto.
2. **Personal Access Token (classic):** creá un token de GitHub con el permiso `read:packages`. Exportalo en el entorno como `NPM_TOKEN` antes de instalar:

   ```bash
   export NPM_TOKEN=<tu_token_con_permiso_read:packages>
   npm install
   ```

3. La configuración del registro para el scope `@2026-p4-fe` debe apuntar a GitHub Packages (`https://npm.pkg.github.com`). Si el repo no trae esa configuración en un `.npmrc`, agregala vos (o configurá el registro con `npm config`) usando `NPM_TOKEN` como credencial; nunca dejes el token escrito en el repo.

El detalle de publicación, versiones y uso de los componentes está en el README del kit: <https://github.com/2026-P4-FE/2026-PIV-TPI-UI-KIT>.

> Esta sección no incluye ningún token ni credencial real: `NPM_TOKEN` se provee por variable de entorno, fuera del repositorio.

## Scripts disponibles

| Comando | Qué hace |
| --- | --- |
| `npm start` | Levanta el dev server con proxy al fake Gateway (`ng serve`, puerto 4200 por defecto). Requiere el stack `workbench` para iniciar sesión como persona de laboratorio. |
| `npm run build` | Build por defecto (configuración `production`). |
| `npx ng build --configuration=production` | Build de producción explícito. |
| `npm run e2e` | Playwright E2E (`playwright test`), ver sección Pruebas. |

## Lint

El lint de TypeScript y templates Angular se ejecuta con `npm run lint`. La configuración usa ESLint flat config, las reglas recomendadas de typescript-eslint y @angular-eslint, y sus dependencias se fijan en `package.json`.

## Pruebas

### Unitarias

Comando:

```bash
npx ng test --watch=false
```

Resultado observado (2026-10-10): `Test Files 21 passed (21)`, `Tests 155 passed (155)`.

`jsdom@26.1.0` está fijado en `devDependencies`, así que las pruebas son reproducibles desde un checkout limpio.

### E2E (Playwright)

El `playwright.config.ts` levanta `ng serve` en el puerto 4200 y reutiliza un servidor existente fuera de CI. Para no tocar un `ng serve` que ya esté en 4200, fijar `WB_E2E_PORT` (ver sección *Puerto configurable* más abajo). Smoke y `lab-session` son mocks/stubs del gateway y no requieren el backend real.

```bash
WB_E2E_PORT=4300 npx playwright test -c playwright.config.ts e2e/lab-session.spec.ts
```

Resultado observado (2026-10-10, puerto 4300): `6 passed` (lab-session).

### E2E live (backend real)

`e2e/lab-live.spec.ts` corre contra el stack real, sin mocks de red (salvo el 503 simulado del caso (f)). Config propia: `playwright.live.config.ts`.

Requisitos:

- Backend `llm-service` levantado con el perfil `workbench` y el fake gateway publicado en `http://127.0.0.1:18080`. En esta sesión el stack es el proyecto compose `w9smoke` (`docker ps` muestra `w9smoke-fake-gateway-1` con `127.0.0.1:18080->8080`). El archivo `compose.workbench.yaml` mencionado en el plan **no existe** en el worktree: no se documenta un comando que no está en el repo.
- Personas de laboratorio: `admin-plataforma`, `profesor`, `gestor-academico`, `profesor-solo-lectura` (login `POST /lab/login {personaId}`, cookie HttpOnly `fu_at`).
- Cohorte sembrada usada por los casos: `00000000-0000-4000-8000-000000000201` (PRG1 2026-1).
- Puerto del front: `4300`. El `webServer` de la config levanta `ng serve --port 4300 --proxy-config proxy.lab.conf.mjs` por su cuenta (`reuseExistingServer: false`); no reutiliza ningún `ng serve` que ya esté corriendo.

```bash
npx playwright test -c playwright.live.config.ts
```

Resultado observado (2026-10-10): `7 passed`, 0 `fixme`, exit 0 (3 corridas seguidas verdes).

Casos que crean datos: **(b)** crea un borrador `e2e-live-test-<timestamp>`, verifica que aparezca en el listado y lo borra en un `finally`. Si el borrado falla, el set queda en la cohorte con ese prefijo y se puede eliminar a mano.

#### Nota del Origin en el proxy de pruebas

`proxy.lab.conf.mjs` (sólo lo usa `playwright.live.config.ts`) **reescribe el header `Origin`** de las peticiones proxeadas a `/api` y `/lab` a `http://localhost:4200`.

- Motivo: el E2E corre en `http://localhost:4300` porque el `:4200` es del desarrollo del usuario. El perfil `workbench` del backend (`WorkbenchCorsConfiguration`) sólo permite CORS desde `http://localhost:4200`, `http://192.168.0.250:4200` y `http://100.68.49.115:4200`. Sin la reescritura, cada POST del navegador vuelve como `403 {"detail":"Invalid CORS request"}` antes de llegar a la autorización.
- Es un artificio del entorno de prueba: simula el origen permitido y no toca el backend ni su allowlist.
- No afecta a producción: en la plataforma real el front y la API son mismo origen detrás del API Gateway, sin CORS.
- Verificación manual: `POST` con `Origin: http://localhost:4300` a través del proxy devuelve el 403 de dominio `"El actor no tiene permisos de escritura en este curso"`, igual que con `Origin: http://localhost:4200` directo al backend.

#### Notas de diseño de los casos

- (f) navega directo a `/calibration/courses/<cohorte>/history`. El enlace `/calibration` lleva al wizard, que no consulta `calibration-history`. La ruta fija el curso del contexto con `courseFromRouteGuard` (`src/app/features/calibration/course-from-route.guard.ts`), así que la página consulta la cohorte de la URL y no el curso por defecto.
- El `addInitScript` del spec limpia el contexto de sesión sólo la primera vez (bandera `wb.e2e.initialized`). Si se limpiara en cada navegación, un deep link perdería la cohorte elegida.
- Las limpiezas de datos usan el prefijo `e2e-live-`.

### Puerto configurable para E2E generales

`playwright.config.ts` (smoke y `lab-session`) usa `http://localhost:4200` por defecto y reutiliza un `ng serve` existente fuera de CI. Para correrlo sin tocar el 4200 del desarrollo:

```bash
WB_E2E_PORT=4300 npx playwright test -c playwright.config.ts e2e/workbench.smoke.spec.ts e2e/lab-session.spec.ts
```

Resultado observado (2026-10-10, puerto 4300): `10 passed`.

## Verificación antes de cerrar un cambio

```bash
npx tsc -p tsconfig.app.json --noEmit
npx tsc -p tsconfig.spec.json --noEmit
npm run lint
npx ng test --watch=false
npx ng build --configuration=production
npx playwright test -c playwright.live.config.ts
WB_E2E_PORT=4300 npx playwright test -c playwright.config.ts e2e/workbench.smoke.spec.ts e2e/lab-session.spec.ts
```
