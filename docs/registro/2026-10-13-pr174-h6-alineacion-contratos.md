# Alineación de contratos de PR #174 (H6)

**Fecha:** 2026-10-13
**Decisión anterior:** OpenAPI 3.10.0 incluía cuotas del Gateway y `tags` para skills, pero tenía 44 operaciones que heredaban la seguridad global y rutas implementadas sin operación declarada; AsyncAPI solo mencionaba activaciones en prosa y no declaraba sus mensajes.
**Motivo:** Verificar los cambios de contrato de la rama contra los controladores, DTOs y el outbox Kafka.
**Regla vigente:** OpenAPI 3.11.0 es la referencia HTTP. Las 44 operaciones objetivo tienen seguridad local según el guard del controlador, se agregaron 13 operaciones privadas comprobadas, AsyncAPI 9.2.0 describe `CALIBRATION_ACTIVATED` y `CALIBRATION_SUSPENDED` en `llm.events` con payload snake_case, `event_id` propio y `activation_id` durable. Ambos eventos permanecen propuestos hasta que la implementación coincida.
**Fuentes:** OpenAPI y AsyncAPI canónicos; `OpenApiContractTest`; `VersionedSkillsController`; `GatewayUsageController`; `CalibrationActivationOutboxAdapter` y su test.
**Documentos corregidos:** AsyncAPI, README de contratos, vista Front End, contratos narrativos de skills/calibración y este registro.
**Documentos históricos relacionados:** Informe de revisión del PR #174, hallazgo H6; decisiones D4 y G6.
**Responsable:** Tema 07 — llm-service; la alineación del outbox requiere coordinación con el propietario de la implementación y Notificaciones.

## Cierre del alcance OpenAPI de este worker

- OpenAPI subió a **3.11.0**. Las 44 operaciones que heredaban la seguridad global ahora declaran `gatewayUser`, `gatewayService` o ambas alternativas; se contrastaron con los guards reales, incluyendo los caminos duales del controlador de proveedores/modelos. Las familias de moderation y generation conservan sus declaraciones `serviceJwt` fuera de este alcance.
- Se agregaron las 13 operaciones privadas verificadas en controladores: `POST /courses/{courseId}/calibration-drafts/{draftId}/runs`; `POST /courses/{courseId}/calibrations/{runId}/cancellation`; `GET /whoami`, `/internal` y `/jwks-status`; `GET /admin/gateway/usage` y `/admin/gateway/calls`; y las seis rutas RAG de muestra, retiro, chunks, imágenes, decodificación e indexación de diagramas.
- `GET /public/ping` se confirmó público en `GatewayDiagnosticsController` y queda fuera del contrato privado por indicación del coordinador.
- La familia `moderation` queda fuera del contrato de esta tarea; incluye `/moderation/**` y las rutas de consola demo.
- Los sufijos `/cases` y `/versions` del scanner no se agregaron: corresponden a subrutas de moderación o sus mappings base no fueron resueltos; el contrato vigente ya declara las rutas canónicas `/admin/moderation/**` donde corresponde.
- `POST /v1/agent/mentions` pertenece al contrato de agent mentions, fuera de `llm-service.openapi.yaml`.
- Las rutas `GET /students`, `PUT /students/{student_id}` y `POST /students/bulk` del scanner son falsos positivos: `CourseBudgetController` construye esas anotaciones con `BUDGET_PATH`, cuyo valor incluye `/courses/{course_cohort_id}/ai-budget`; esas operaciones ya están declaradas bajo esa ruta real en OpenAPI.

## Seguridad confirmada en las 44 operaciones previamente heredadas

Se declararon los esquemas por operación usando el guard de cada método. Los nueve handlers de proveedores/modelos que llaman al helper `authorize()` aceptan principal humano o de servicio; métodos de consulta M2M y de tutor, evaluaciones, RAG, telemetría y consumo declaran `gatewayService`; controles explícitamente humanos conservan `gatewayUser`. La matriz completa queda ejecutable en `docs/contracts/llm-service.openapi.yaml` y la cobertura estructural se verificó: cero operaciones sin seguridad local en el documento y cero esquemas distintos de `gatewayUser`/`gatewayService` entre las operaciones del alcance (las 44 corregidas y las 13 agregadas).


## Evidencia

- `python3` + PyYAML: parseo correcto sin claves duplicadas; se contaron 235 operaciones, todas con `security` local; las 44 corregidas y las 13 agregadas solo referencian los esquemas declarados `gatewayUser`/`gatewayService`; IDs de operación únicos.
- `git diff --check`: sin errores de whitespace.
- `./mvnw -pl app test -Dtest='OpenApiSecurityConsistencyTest,ContractCoherenceTest'`: no alcanzó Surefire; `testCompile` falla con 6 errores en `AnthropicProviderAdapterNormalizationTest`, `GeminiProviderAdapterNormalizationTest` y `OpenAiCompatibleProviderAdapterNormalizationTest`, que invocan constructores de adapters que ya solo aceptan `ObjectMapper`. Este trabajo se limitó a `docs/contracts`, por lo que no se modificaron tests/código para reparar ese bloqueo.

**Estado H6:** Seguridad por operación y 13 rutas privadas verificadas, implementadas y registradas en OpenAPI 3.11.0; tres hallazgos del scanner quedaron clasificados como público, falso positivo o contrato de otra familia. La validación JUnit focalizada no pudo compilar por seis errores preexistentes de construcción de providers en tests. El outbox D4 sigue como pendiente externo a este alcance y permanece propuesto.
