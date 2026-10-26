# Demo del evaluador (laboratorio)

Overlay: `compose.evaluador-demo.yaml`. Arranque: `scripts/up.sh local evaluador-demo` → `http://localhost:8091`
(fake-gateway como única entrada; `platform-fixtures` sin puertos publicados).

## Pendiente conocido: puente Kafka sin ruta detrás del gateway

La demo necesita dos cosas que el navegador no puede hacer solo: publicar `ATTEMPT_CLOSED` en
`llm.events` y leer los eventos que produce llm-service. Eso lo hace `evaluador-bridge`
(`labs/html/evaluador-demo/bridge/Bridge.java`), un HTTP mínimo sobre `kafka-local`:

- `GET /health`, `POST /publish`, `GET /events?q=<uuid>` (puerto interno 8081).

**Estado actual:** el bridge no tiene ruta en el fake-gateway. `fake-gateway/src/main/resources/application.yml`
solo enruta `/api/users/public/auth/token`, `/api/course/**` y `/api/llm/**`, y el bridge no publica
puerto al host (`compose.evaluador-demo.yaml`). Por eso la página del evaluador **no puede publicar
eventos ni leerlos a través del gateway**: esa parte de la demo queda sin ruta.

**Qué NO se hizo:** no se inventó una ruta (`/api/...` o `/lab/...`) ni se agregó un proxy al gateway.
Exponer el bridge exige decidir su prefijo, su identidad (quién puede publicar en `llm.events`) y si
va como ruta del fake-gateway o como servicio aparte; esa decisión queda pendiente.

**Cómo se resuelve:** definir la ruta del bridge detrás del gateway (con cookie `fu_at` de un
docente o admin, o sin ruta si la demo se limita al flujo HTTP de llm-service), y luego migrar la
página `index.html` a esa ruta. Hasta entonces, la página no debe presentar la publicación Kafka
como funcionando contra el stack.
