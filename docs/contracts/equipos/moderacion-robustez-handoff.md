# Moderación — handoff compatible para Chat, Comunidad y Back Office

## Contrato conservado

No se requiere una PR simultánea de consumidores para leer los mensajes de este incremento. Esta afirmación está comprobada a nivel DTO para Chat; los E2E de despliegue siguen pendientes. Se conservan las rutas, métodos, scopes, enums, campos obligatorios, nulabilidad, envelope, snake_case, topics y claves Kafka.

POST /api/llm/moderation/v1/decisions requiere el principal de servicio y scope llm.moderation.decide ya existentes. El API Gateway sigue siendo la entrada autorizada; no se agregan headers obligatorios. Request anterior:

```json
{"idempotency_key":"4bfaf34a-31e7-4b8e-bbbc-b41084e99626","candidate":"texto candidato","course_cohort_id":"6355a8f0-9ea1-438b-870a-29bcc912b252","sender_id":"b90b533b-d421-45bf-a310-a4f248a8bf0d","context":[]}
```

Los límites existentes son candidato 4096, clave 255 y contexto hasta tres mensajes de 512 caracteres. El curso puede omitirse en el contexto de staff sin curso contemplado por el contrato. La validación y seguridad conservan los errores ProblemDetail anteriores.

Respuesta con los seis campos anteriores y un diagnóstico opcional:

```json
{"decision":"PENDING","severity":null,"category":null,"decision_id":"827667b5-659f-41c9-b3f5-2fe36db6dd45","classifier_used":null,"latency_ms":2100,"diagnostic_code":"TIMEOUT"}
```

El consumidor sigue decidiendo por decision: ALLOW publica según su lógica vigente; BLOCK retiene y aplica su circuito humano; PENDING espera resolución o expiración. No debe publicar por la presencia o ausencia de diagnostic_code.

## Kafka

Topic llm.events; key = message_id, mismo idempotency_key del request. Nombres MODERATION_DECISION_RESOLVED y MODERATION_DECISION_EXPIRED. Envelope, event_version e identidad no cambian. Payloads nuevos:

```json
{"message_id":"4bfaf34a-31e7-4b8e-bbbc-b41084e99626","decision":"ALLOW","severity":"LOW","category":null,"decision_id":"827667b5-659f-41c9-b3f5-2fe36db6dd45","resolved_at":"2026-10-24T12:00:00Z","diagnostic_code":"NO_AI"}
```

```json
{"message_id":"4bfaf34a-31e7-4b8e-bbbc-b41084e99626","decision_id":"827667b5-659f-41c9-b3f5-2fe36db6dd45","expired_at":"2026-10-24T12:00:00Z","diagnostic_code":"RETRIES_EXHAUSTED"}
```

diagnostic_code puede faltar. Los listeners anteriores ignoran propiedades desconocidas. Conservar deduplicación por event_id y correlación por message_id; decision_id puede cambiar entre PENDING y resolución. EXPIRED utiliza la revisión manual que Chat ya implementa, no introduce un nuevo estado. La reversión sigue entrando por chat.events y ahora debe corresponder al message_id de la decisión; una asociación incorrecta es un evento inválido, no una reversión válida.

## Cambios funcionales corregidos y mejoras opcionales

Se preservan decisiones válidas, umbrales, categorías, política NO_AI y cuota interna. Una respuesta malformada, modo UNKNOWN o agotamiento técnico sin evidencia ya no se convierte en aprobación. Se retiene con PENDING y el EXPIRED existente si no se recupera. Esto corrige un defecto; no promete equivalencia de resultados incorrectos.

Un frontend futuro puede mostrar un mensaje operativo más preciso con el diagnóstico. No tiene que hacerlo para continuar funcionando. No mostrar mensajes del proveedor, texto sensible ni categorías reservadas al alumno. No usar el diagnóstico como motivo sustantivo de sanción.

## Matriz de compatibilidad

| Consumidor | Contrato anterior | Cambio introducido | Compatibilidad comprobada | Test / evidencia | Resultado | Acción externa requerida |
|---|---|---|---|---|---|---|
| Chat/Notificaciones HTTP | DTO b448ab3dcc7027833aa910a3632f2746802de5ee | diagnostic_code opcional | deserialización DTO real anterior, todos los veredictos | ModerationConsumerCompatibilityTest | Compatible a nivel contrato | Ninguna obligatoria; E2E pendiente |
| Chat listener RESOLVED | mismo SHA; seis campos payload | campo opcional | DTO real con payload del publicador | actualPublisherProducesPayloadReadableByPreviousListener | Compatible a nivel contrato | Ninguna obligatoria; E2E pendiente |
| Chat listener EXPIRED | mismo SHA; tres campos payload | campo opcional | DTO real con JSON extendido e histórico | previousListenersConsumeExtendedAndHistoricalPayloads | Compatible a nivel DTO | Ninguna obligatoria; E2E pendiente |
| Chat replay/request/scopes | contrato vigente | no se altera forma | regresiones de candidato/seguridad/replay | ModerationCandidateScenariosTest, CandidateDecisionServiceTest | Ver resultado del gate | Ninguna obligatoria |
| Comunidad | repo 2c13444ed2bf30ee4909309db06581d4fa9c36c2; AGENT_MENTION_RESOLVED | ninguno sobre ese evento | inspección, sin ejecución externa | DTO del evento sin cambios | Sin cambio contractual; E2E no comprobado | Ninguna adaptación; validar E2E |
| Agente interno | ModerationDecisionPort | parser, contexto y M1 internos | pruebas de servicio existentes | ModerationDecisionServiceTest, ContextualModerationClientAdapterTest | Ver resultado del gate | Ninguna |
| Back Office | repo 58936030d8a5654dfe9d75488eb5b46911dbfecf; admin/modelos | fingerprint interno, sin DTO nuevo requerido | inspección estática y tests admin backend | ModerationPolicy/Preview IT | Sin cambio de DTO; E2E no comprobado | Ninguna adaptación; repetir preview si cambió configuración |
| Frontend actual | clientes tipados de modelos/estado | ninguno requerido | inspección de clientes, sin navegador externo | contratos admin preservados | E2E visual no comprobado | Ninguna adaptación; validación visual pendiente |

El gate final es parte de la entrega: una fila con evidencia estática no equivale a integración desplegada probada.

## Checklist de validación externa opcional

- Request anterior con token legítimo, mismo alcance y delegación.
- ALLOW/BLOCK válidos mantienen la experiencia vigente.
- PENDING seguido de RESOLVED se correlaciona por message_id.
- PENDING seguido de EXPIRED activa revisión existente.
- Reentrega Kafka no duplica efectos.
- El frontend ignora diagnostic_code y continúa funcionando.
- Fallo técnico recuperable no publica contenido automáticamente.

Estas validaciones no implican cambios obligatorios de código consumidor.
