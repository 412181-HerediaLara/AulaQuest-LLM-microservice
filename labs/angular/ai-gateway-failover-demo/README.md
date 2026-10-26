# AI Gateway failover demo

LAB versionado para demostrar routing, failover y recuperación reales del `llm-service`; no es un frontend productivo.

## Arquitectura

`Angular :4200 → proxy de desarrollo → Nginx Docker :8080 → llm-service host :8086 → fake host :9090`.
PostgreSQL sigue en Docker. El perfil `local-demo` habilita `demo-a`, `demo-b` y `demo-c`; el fake queda en `127.0.0.1`, que cumple la restricción loopback del adapter porque `llm-service` y el fake corren en el host. Esto es distinto de Nginx: al correr en un contenedor, Nginx alcanza `llm-service` mediante `host.docker.internal`. El compose declara `host.docker.internal:host-gateway`, compatible con Docker Engine Linux reciente y Docker Desktop. Nginx descarta identidad del navegador e inyecta TUTOR o ADMIN según la ruta.

## Inicio

1. Levantar PostgreSQL local según `compose.debug.yaml` (no levantar el `llm-service` del compose).
2. En una terminal: `cd labs/angular/ai-gateway-failover-demo; npm ci; npm run fake`.
3. En otra: `docker compose -f compose.failover-demo.yaml up -d`.
4. Iniciar `llm-service` en host con `SPRING_PROFILES_ACTIVE=local-demo`, `LLM_KAFKA_ENABLED=false`, `EUREKA_CLIENT_ENABLED=false`, `DB_URL=jdbc:postgresql://localhost:5432/llm`, `DB_USER`, `DB_PASSWORD`, `LLM_CREDENTIALS_MASTER_KEY`, `LLM_COURSES_BASE_URL` y `LLM_COURSES_SERVICE_TOKEN` locales. Comando habitual: `./mvnw.cmd -pl app spring-boot:run`.
5. En otra terminal: `npm start`; abrir `http://localhost:4200` e inicializar el lab.

El botón de inicialización sólo crea las credenciales/deployments `demo-a/b/c` que no existan, configura TUTOR como A → B → C y reinicia el fake. Los presets cubren éxito, failover, agotamiento, timeout, breaker, recovery y EVALUATOR sin failover. Breaker/recovery preparan los fallos necesarios fuera de la solicitud demostrada; recovery espera el valor local-demo `LLM_LOCAL_DEMO_GATEWAY_BREAKER_OPEN_WAIT_S` (5 s por defecto), añade un margen breve y realiza probes acotados. Si se cambia ese valor de backend, actualizar `src/app/core/local-demo-config.ts` para conservar la demostración determinista. Para reiniciar el fake, volver a inicializar.

No colocar secretos reales en este directorio. Si Nginx no alcanza al backend host, verificar que Docker Desktop resuelva `host.docker.internal`.
