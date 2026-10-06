# RAG-interfaz · Monitoreo de ingesta docente (HU #4008)

Laboratorio local de la interfaz docente del `llm-service` (Tema 07). Muestra en tiempo real
los materiales indexados, el estado de la cola de ingesta, el reporte de calidad y permite
activar versiones (Shadow Indexing) y reintentar trabajos fallidos.

## Stack

- **Angular 22** (Standalone, Signals, `OnPush`, zoneless).
- **`@2026-p4-fe/ui`** — librería oficial de componentes del TPI 2026 (GitHub Packages).
- Consume `llm-service` vía `/api/llm/rag/**` (detrás del API Gateway corporativo). En
  desarrollo, `proxy.conf.json` redirige `/api/llm` al gateway del lab (`http://localhost:8080`).

## Requisitos y autenticación

`@2026-p4-fe/ui` es un paquete privado publicado en **GitHub Packages**. Configurá el token una
vez (requiere pertenecer a la organización `2026-P4-FE`):

```bash
export NPM_TOKEN=<tu_token_con_permiso_read:packages>
npm install
```

O configurá `~/.npmrc` manualmente (ver README del UI kit). El `.npmrc` del proyecto usa
`${NPM_TOKEN}`, así que el token **no** se commitea.

## Ejecutar

```bash
npm install
npm start          # ng serve, http://localhost:4200
npm test           # unit tests (Vitest)
npm run build      # build de producción
```

## Estructura

```
src/app/
  models/rag-dashboard.models.ts        # contratos snake_case del backend
  services/rag-dashboard.service.ts      # único cliente HTTP de /rag/**
  services/tracing.interceptor.ts        # X-Request-Id + traceparent (W3C)
  components/
    rag-dashboard/                       # cohorte, KPIs, tabla de materiales
    job-monitor/                         # cola de ingesta + reintento
    quality-report-modal/                # reporte de calidad (modal accesible)
```

## Contrato consumido

| Endpoint | Método | DTO |
|---|---|---|
| `/rag/documents?course_cohort_id=` | GET | `RagDocumentView[]` |
| `/rag/jobs?course_cohort_id=` | GET | `RagIngestionJobView[]` |
| `/rag/documents/{id}/quality-report` | GET | `RagQualityReport` |
| `/rag/documents/{id}/activate` | POST | `RagDocumentView` |
| `/rag/jobs/{id}/retry` | POST | `RagIngestionJobView` |

Los errores del backend son RFC 7807 (`application/problem+json`) y se muestran como banner
(`GenericCallout`) o toast.
