# Cable HTTP en `snake_case`: migración completa de la ronda HTTP — 2026-10-04

Registro de la migración a `snake_case` de todo lo que entra y sale de `llm-service` por HTTP
(plan `snake-case-wire`). Esta ronda es **solo HTTP**: los eventos Kafka y la cola/outbox quedan
explícitamente fuera y pendientes.

## Decisión anterior

El JSON de la API viajaba en `camelCase` (salvo `generation-requests`, que ya usaba
`@JsonNaming(SnakeCaseStrategy)`), mientras la base de datos y los `JSONB` internos usaban
`snake_case`. El contrato HTTP no coincidía con el formato del resto de las capas y el front tenía
que mapear nombres en cada consumo.

## Decisión vigente

Todo el cable HTTP viaja en **`snake_case`**; el interior del servicio sigue en **`camelCase`**. La
forma es el formato estándar de la plataforma para contratos nuevos y el que documentan el OpenAPI
(`llm-service.openapi.yaml` **3.0.0**) y el OpenAPI de moderación
(`llm-service-v1-moderacion.openapi.yaml` **2.0.0**), ambos con su sección de cambio incompatible.

## Regla vigente

1. **Mecanismo:** `@JsonProperty("snake_case")` **explícito** en cada componente multi-palabra del
   DTO de frontera. **Prohibido** `@JsonNaming`, la estrategia global de Jackson y `@JsonAlias`: solo
   se acepta `snake_case` en el cable.
2. **DTO de frontera:** lo que se enlazaba o devolvía como tipo interno (`domain/`, `application/`,
   `adapter/out/persistence/` o un `provider-*`) pasa por un DTO en `adapter/in/web/dto/<feature>/`
   (o `<módulo>/api/dto/`) con `static from(...)` / `toCommand()`. Los records anidados del controller
   se anotan en su lugar.
3. **Query params** con `@RequestParam("snake_case")`. **Path params y headers** (`X-Request-Id`,
   `traceparent`, `Idempotency-Key`, `If-Match`) no cambian.
4. **Puntos ciegos** (`Map`, `ObjectNode`/`JsonNode`, SSE, extensiones de `ProblemDetail`) se renombran
   a mano en el origen y se fijan con pruebas de claves exactas.
5. `domain/`, `application/`, persistencia, `JSONB` internos y base de datos **no** cambian de formato
   ni de firma.
6. Valores de enum, claves que son DATO (`challengeContext`, `AUTONOMY`, claves de mapas dinámicos),
   clientes salientes a terceros y prompts del LLM no se tocan.

## Alcance pendiente

La decisión del usuario (2026-10-04, Fase 4) deja **fuera de esta ronda** y sin renombrar el cable de
**eventos Kafka**: `docs/contracts/llm-service.asyncapi.yaml`, la cola/outbox (`event_outbox`,
`EventOutboxRelay`, `KafkaEventProducer`, `messaging/**`),
`moderation/infrastructure/messaging/**`, los consumidores de eventos y el `POST` saliente a
`notifications-service` (`ModerationNotificationClient`).

## Fuentes

- Plan `snake-case-wire` y sus especificaciones de unidad (`D:\TUP-TP\orquestacion\snake-case-wire\specs\`).
- Reportes por unidad `D:\TUP-TP\orquestacion\snake-case-wire\reports\U*.md` y `F1*.md`.
- Contratos ya migrados: `docs/contracts/llm-service.openapi.yaml`,
  `docs/contracts/llm-service-v1-moderacion.openapi.yaml` y
  `app/src/test/resources/contract-example/theory-question-set.example.json`.

## Documentos corregidos

- `docs/contracts/adendas/snake-case-wire.md` (**nuevo**): tabla `superficie | nombre anterior |
  nombre nuevo | origen` para el front y los demás equipos.
- `docs/02-arquitectura-y-plataforma/04-estructura-del-backend.md` (§4.1 y nueva §4.2): la regla de
  DTO de frontera y `@JsonProperty` explícito; ya no dice `camelCase` para `/api/llm/**`.
- `docs/01-vision-alcance-y-entrega/03-entregas/ejemplo-contrato-preguntas-teoricas-tema-04.md`:
  claves del ejemplo alineadas a `snake_case` con `theory-question-set.example.json`.

## Fuera de este registro

No se modificó `docs/00-gobierno-y-evolucion/`, ni `AGENTS.md`, `CLAUDE.md`, `.code_quality/`,
`.github/`, migraciones Flyway, `pom.xml`, OpenAPI/AsyncAPI (los migró otra unidad del plan) ni el RAG
o el AI Gateway.

## Responsable

Equipo de `llm-service` (unidad `U41` del plan `snake-case-wire`).

## Evidencia de prueba

- `./mvnw -q clean compile -pl app -am` sin errores en el worktree de la unidad (esta unidad es
  documental: no agrega ni corre pruebas Java).
- Verificación de que la columna `nombre nuevo` de la adenda no contiene `camelCase`
  (`0` violaciones sobre 204 filas), con cada fila apuntando al contrato o al `archivo:línea` de la
  anotación `@JsonProperty`.
