# RAG-interfaz · Monitoreo de ingesta docente (HU #4008)

Laboratorio local de la interfaz docente del `llm-service` (Tema 07). Muestra en tiempo real
los materiales indexados, el estado de la cola de ingesta, el reporte de calidad y permite
activar versiones (Shadow Indexing) y reintentar trabajos fallidos.

## Stack

- **Angular 22** (Standalone, Signals, `OnPush`, zoneless).
- **`@2026-p4-fe/ui`** — librería oficial de componentes del TPI 2026 (GitHub Packages).
- Consume `llm-service` vía `/api/llm/rag/**` (detrás del API Gateway corporativo). En
  desarrollo, `proxy.conf.json` redirige `/api/llm` al gateway de la demo RAG (`http://localhost:8094`,
  `compose.rag-demo.yaml`).

## Requisitos y autenticación

`@2026-p4-fe/ui` es un paquete privado publicado en **GitHub Packages**. Configurá el token una
vez (requiere pertenecer a la organización `2026-P4-FE`):

```bash
export NPM_TOKEN=<tu_token_con_permiso_read:packages>
npm install
```

O configurá `~/.npmrc` manualmente (ver README del UI kit). El `.npmrc` del proyecto usa
`${NPM_TOKEN}`, así que el token **no** se commitea.

## Levantar el backend de la demo

`/api/llm/rag/**` exige el servicio `practice-service` con scope `llm.rag.query` y un docente delegado de
la cohorte. Eso lo pone el gateway simulado de `compose.rag-demo.yaml`
([`labs/infra/rag-gateway`](../../infra/rag-gateway/default.conf.template), Nginx en `127.0.0.1:8094`),
junto con el `courses-mock` y un sembrado del documento de muestra. Desde la raíz del repo:

```bash
scripts/up.sh local rag-demo -- -d --build
```

El servicio `rag-demo-seed` ([`seed.sh`](../../infra/rag-gateway/seed.sh)) sube el material de muestra con
`POST /rag/documents/sample` solo si la cohorte no tiene material activo: relanzarlo no duplica y, si
retirás el material desde el tablero, el próximo `up` lo vuelve a sembrar. Para subir un PDF propio por el mismo gateway:

```bash
curl -X POST -H "Idempotency-Key: $(uuidgen)" -F "file=@apunte.pdf"   "http://localhost:8094/api/llm/rag/documents?course_cohort_id=22222222-2222-2222-2222-222222222222"
```

Después arrancá la app (sección siguiente), abrí `http://localhost:4200` e ingresá la cohorte
`22222222-2222-2222-2222-222222222222`. Para bajar todo: `scripts/down.sh local rag-demo`.

Qué vas a ver: el documento de muestra (y lo que subas) en **Materiales**, con su reporte de calidad y
la acción de activar versión. La **cola de ingesta** queda vacía con este sembrado: la subida directa
indexa en el momento y no pasa por la cola. Los trabajos (y el botón de reintentar) aparecen cuando el
material llega por el evento `COURSE_MATERIAL_PUBLISHED` de Cursos; para probarlo de punta a punta está
`scripts/e2e-ingesta-kafka.sh` (publica en el broker local del compose; necesita salida a YouTube).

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
