# moderacion-demo · Demo del moderador de chat (EP-08)

LAB local para ver y probar el moderador de `llm-service` de punta a punta. **No es un frontend productivo.**
Corre contra el perfil `demo` del servicio: las IAs son **simuladas** (sin API keys y sin gastar cuota) y la
pantalla lo avisa con el cartel `SIMULADO`.

Tiene tres pestañas:

| Pestaña | Qué hace |
|---|---|
| **Consola** | Hace de chat: manda un mensaje con su contexto y muestra el veredicto. Trae los 7 casos de la definición, el panel de IAs (modo de ruteo, orden, timeouts, breakers y caídas simuladas) y el historial de decisiones sin texto. |
| **Corpus** | Lista los casos con filtros y buscador; agrega, edita y elimina casos del set de calibración. El golden es de solo lectura. |
| **Política** | Respuestas guardadas de las IAs (completar pide confirmar la cantidad de llamadas), calibrar, guardar versiones, vista previa, activar y volver atrás. |

La pantalla no decide nada: muestra lo que responde `llm-service`, errores incluidos.

## Cómo se conecta

`Angular :4200 → proxy de desarrollo → gateway de laboratorio :8080 → llm-service`. Solo habla con
`/api/llm/moderation/**` (la consola) y `/api/llm/admin/moderation/**` (Corpus y Política). El navegador nunca
manda identidad: el gateway de laboratorio (`labs/infra/gateway/nginx.conf`) la inyecta, como lo hará el Gateway real.

## Ejecutar

1. Levantar el servicio con el perfil `demo` y el gateway (desde la raíz del repo):

   ```bash
   scripts/up.sh moderacion -- -d
   ```

2. Levantar la pantalla:

   ```bash
   cd labs/angular/moderacion-demo
   npm ci
   npm start          # ng serve, http://localhost:4200
   ```

3. Abrir `http://localhost:4200` y seguir el guion
   [`docs/02-arquitectura-y-plataforma/13-moderacion-guion-demo-panel.md`](../../docs/02-arquitectura-y-plataforma/13-moderacion-guion-demo-panel.md).

Otros comandos:

```bash
npm test           # pruebas unitarias (Vitest)
npm run build      # build
```

## Estructura

```
src/app/
  core/
    tracing.interceptor.ts      # X-Request-Id y traceparent (W3C Trace Context) en cada llamada
    idempotency.ts              # Idempotency-Key para las activaciones
  moderation/
    moderation-api.service.ts   # cliente de la consola (/api/llm/moderation)
    moderation-admin-api.service.ts  # cliente de Corpus y Política (/api/llm/admin/moderation)
    moderation-admin-problem.ts # errores RFC 7807 -> mensajes que el ADMIN puede usar
    moderation-cases.ts         # los 7 casos de la definición
    moderation-page/            # la pantalla y la barra de pestañas
    console-tabs/               # barra de pestañas con teclado
    corpus-tab/                 # pestaña Corpus
    policy-tab/                 # pestaña Política
```

## Qué recordar

- Las IAs simuladas son frases grabadas: contra el corpus real bloquean poco, así que el examen **nunca llega al
  90 %** y activar una política siempre pide una excepción motivada. Es esperable y es parte de la demo.
- Con la base vacía hace falta guardar la primera versión de la política por la API (Paso 0 del guion): la
  pantalla toma el mapa de categorías de la última versión guardada.
- No hay interruptor para usar IAs reales: usarlas gasta cuota y requiere aprobación del equipo.
- No colocar secretos reales en este directorio.
