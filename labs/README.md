# labs · Laboratorio local de `llm-service`

Todo lo que sirve para **probar y demostrar** `llm-service` en local vive acá. Nada de esta carpeta
se despliega en los servidores (`compose.server.yaml` no la usa) ni es el frontend final de la
plataforma (ese es el monolito Angular compartido, en su propio repo).

```text
labs/
├── angular/   apps Angular (npm install && npm start)
├── html/      demos HTML estáticas, servidas por Nginx desde un compose.*-demo.yaml
└── infra/     simuladores y configuración del laboratorio (no son front)
```

Las **rutas HTTP no cambian** con esta organización: `/api/llm/**`, `/demo/**`, `/lab/login`,
`/lab/logout` y los puertos de cada demo siguen iguales. Solo cambió dónde están los archivos.

## `angular/` — apps Angular

| Carpeta | Qué es | Cómo se levanta |
|---|---|---|
| [`llm-workbench/`](angular/llm-workbench/README.md) | Workbench docente de referencia (sesión de laboratorio, rúbricas, presets, golden sets, calibración) | `scripts/up.sh workbench` + `npm start` → `http://localhost:4200` |
| [`evaluador-interfaz/`](angular/evaluador-interfaz/README.md) | Demo del evaluador con componentes `@2026-p4-fe/ui` (US #7084) | `scripts/up.sh local evaluador-demo` (gateway `:8091`) + `npm start` |
| [`generador-interfaz/`](angular/generador-interfaz/README.md) | Demo del generador con componentes `@2026-p4-fe/ui` (HU #7085) | `scripts/up.sh local generador-demo` (gateway `:8092`) + `npm start` |
| [`RAG-interfaz/`](angular/RAG-interfaz/README.md) | Monitoreo de ingesta docente del RAG (HU #4008) | `scripts/up.sh local rag-demo` (gateway `:8094`, material sembrado) + `npm start` |
| [`moderacion-demo/`](angular/moderacion-demo/README.md) | Consola del moderador de chat (EP-08) | `scripts/up.sh moderacion` + `npm start` |
| [`ai-gateway-failover-demo/`](angular/ai-gateway-failover-demo/README.md) | Routing, failover y recuperación del AI Gateway (incluye su proveedor fake en Node) | `compose.failover-demo.yaml` + `npm run fake` + `npm start` |

Cada app es independiente (su propio `package.json` y `package-lock.json`). Las que usan
`@2026-p4-fe/ui` necesitan el `.npmrc` con acceso a GitHub Packages (ver su README).

## `html/` — demos HTML estáticas

| Carpeta | Overlay | URL |
|---|---|---|
| [`tutor-demo/`](html/tutor-demo/) | `compose.tutor-demo.yaml` | `http://localhost:8090` |
| [`evaluador-demo/`](html/evaluador-demo/README.md) | `compose.evaluador-demo.yaml` (incluye el puente HTTP→Kafka `bridge/`) | `http://localhost:8091` |
| [`generador-demo/`](html/generador-demo/) | `compose.generador-demo.yaml` (`material.json` también lo usan los tests del generador) | `http://localhost:8092` |
| [`consumo-ia-demo/`](html/consumo-ia-demo/) | `compose.consumo-ia-demo.yaml` (con datos sembrados) | `http://localhost:8093` |

Se levantan con `scripts/up.sh local <nombre-demo>`. Las de evaluador y generador ya tienen su
versión Angular en `angular/`; las HTML se mantienen hasta cerrar la revisión con UX.

## `infra/` — simuladores y configuración

| Carpeta | Qué es | Quién lo usa |
|---|---|---|
| [`fake-gateway/`](infra/fake-gateway/README.md) | Simulador de API Gateway (módulo Maven) | `compose.workbench.yaml`, demos |
| [`platform-fixtures/`](infra/platform-fixtures/README.md) | Usuarios, cursos, cohortes y M2M de prueba (módulo Maven) | `compose.workbench.yaml` (`include`) |
| [`vault/`](infra/vault/) | Política y bootstrap del Vault de desarrollo | `compose.yaml`, `VaultSecretStoreIT` |
| [`garage/`](infra/garage/) | Config de Garage (S3 local) | `compose.yaml` |
| [`gateway/`](infra/gateway/) | `nginx.conf` del gateway de la consola de moderación | `compose.moderacion.yaml` |
| [`courses/`](infra/courses/) | Expectativas de MockServer para cursos | `compose.evaluador-demo.yaml`, `compose.generador-demo.yaml`, `compose.rag-demo.yaml` |
| [`rag-gateway/`](infra/rag-gateway/default.conf.template) | Gateway Nginx de la demo RAG: inyecta `practice-service` + `llm.rag.query` y docente delegado | `compose.rag-demo.yaml` |

`fake-gateway` y `platform-fixtures` son módulos del reactor Maven raíz (`pom.xml`), así que
`./mvnw verify` los compila y prueba junto con `app`.

## Smoke de contrato

Con el perfil `workbench` levantado, `scripts/smoke-gateway-contract.sh` recorre el camino real
fake-gateway → llm-service (+ platform-fixtures): login por `POST /lab/login`, bearer M2M y un
endpoint por clase de autorización. Sale con 1 si algún caso falla.

```bash
FAKE_GATEWAY_HOST_PORT=18080 scripts/smoke-gateway-contract.sh
```
