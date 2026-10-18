# generador-interfaz · Demo del Generador en Angular con componentes reutilizables (HU #7085)

Laboratorio local de la interfaz del generador de evaluaciones de `llm-service` (Tema 07). 
Reemplaza la demo monolítica de `labs/html/generador-demo/index.html` con componentes standalone reutilizables diseñados para integración en microfrontends y consumo por parte del equipo de UX.

## Stack

- **Angular 22** (Standalone components, Signals, `OnPush`, zoneless).
- **`@2026-p4-fe/ui`** — librería oficial de componentes del TPI 2026 (GitHub Packages).
- Consume `llm-service` a través del API Gateway (`/api/llm/**` y `/demo/**`). En desarrollo, `proxy.conf.json` redirige `/api/llm/**` y `/demo/**` al Gateway simulado de la demo del generador (`http://localhost:8092`, `compose.generador-demo.yaml`).

## Convivencia con la demo anterior
El archivo `labs/html/generador-demo/index.html` se mantiene temporalmente activo en el repositorio durante la etapa de revisión para permitir la comparación funcional directa con UX y evaluadores. Se retirará formalmente una vez que esta versión Angular esté consolidada en `develop`.

## Trazabilidad distribuida (W3C Trace Context)
El interceptor `tracingInterceptor` inyecta automáticamente cabeceras `X-Request-Id` (UUID) y `traceparent` (`00-{traceId}-{spanId}-01`). Si la aplicación se ejecuta dentro de un microfrontend shell que expone `document.traceparent`, el interceptor lo adopta para correlacionar los traces con la aplicación contenedora.

## Requisitos y autenticación

`@2026-p4-fe/ui` es un paquete privado publicado en **GitHub Packages**. Configurá el token una vez (requiere pertenecer a la organización `2026-P4-FE` con permiso `read:packages`):

```bash
export NPM_TOKEN=<tu_token_con_permiso_read:packages>
npm install
```

O configurá `~/.npmrc` manualmente. El archivo `.npmrc` del repositorio usa `${NPM_TOKEN}`, asegurando que ningún secreto se commitee.

## Levantar el backend de la demo

La app no trae backend propio: usa el Gateway simulado de `compose.generador-demo.yaml` (Nginx en
`127.0.0.1:8092`), que inyecta las identidades de servicio (`/demo/admin/**` para aprovisionar el modelo y
`/demo/generador/**` para pedir y revisar) y reenvía a `llm-service` con el proveedor fake, el material de
ejemplo y el `courses-mock`. Desde la raíz del repo:

```bash
scripts/up.sh local generador-demo -- -d --build
```

Cuando `http://localhost:8092/api/llm/public/ping` responde, arrancá la app (sección siguiente) y abrí
`http://localhost:4200`. La cohorte por defecto (`77777777-7777-7777-7777-777777777777`) es la del material de
ejemplo (`labs/html/generador-demo/material.json`) y en el `courses-mock` el usuario delegado es `PROFESSOR`,
el único rol que opera el generador. El aprovisionamiento asigna `fake-generator` a la función `generator`.

Para bajar todo: `scripts/down.sh local generador-demo`.

## Ejecutar

```bash
npm install
npm start          # ng serve, http://localhost:4200
npm test           # unit tests (Vitest)
npm run build      # build de producción
```

## Estructura de la aplicación

```
src/app/
  models/generator.models.ts                   # Contratos DTO snake_case del backend y ProblemDetail
  services/generator.service.ts                # Cliente HTTP tipado para /api/llm y /demo
  services/tracing.interceptor.ts              # Interceptor W3C traceparent y X-Request-Id
  components/
    problem-detail-callout/                    # Banner accesible de error RFC 7807
    generator-health-bar/                      # Header con ping de salud y estado del modelo
    generator-setup-card/                      # Aprovisionamiento del despliegue fake-generator
    generation-request-form/                   # Formulario de parámetros de evaluación teórica
    generation-request-history/                # Listado de solicitudes previas
    generation-status-card/                    # Monitoreo reactivo del estado del job (polling)
    draft-version-bar/                         # Control de versiones y acciones globales del borrador
    draft-question-card/                       # Tarjeta de pregunta con edición y regeneración
    generator-dashboard/                       # Dashboard integrador de la demo
```
