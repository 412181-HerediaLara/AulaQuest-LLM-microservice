# Manejo de errores de IA — contrato y handoff

Estado: incremento backend en rama; consultar la evidencia del HEAD y el estado de merge.
No acredita Gateway/Courses/Vault/Kafka desplegados ni aceptación de las pantallas.
Fuentes ejecutables: [OpenAPI](../llm-service.openapi.yaml) y
[AsyncAPI](../llm-service.asyncapi.yaml). Los contratos anteriores se conservan.

## Qué debe distinguir el consumidor

1. La disponibilidad económica se decide sobre el ledger USD canónico, no sobre el entero
   de Créditos ni los tokens que muestra una pantalla. Un disponible visible cero puede
   conservar una fracción, pero eso no garantiza que alcance para la solicitud.
2. Una cuota operativa, el saldo estudiantil, el rate limit del proveedor y sus fondos
   son recursos diferentes. No mostrar todos como «sin tokens».
3. Una reserva no es consumo definitivo; una llamada fallida puede haber producido costo.
   Una devolución HTTP no autoriza al cliente a liberar, recalcular o descontar Créditos.
4. Falta de fuentes RAG y abstención pedagógica pueden ser resultados válidos 200.
   No convertirlas en error de proveedor ni confundirlas con un rechazo económico.
5. Moderación, evaluación institucional, calibración, ingesta y tareas de plataforma no
   consumen el presupuesto individual por aparecer un alumno en el contexto físico.
6. Un profesor no dispone automáticamente de una wallet individual. La key USER,
   COURSE o GLOBAL identifica una credencial; no reemplaza las reglas de pagador/cohorte.

## Formato síncrono

Leer primero HTTP y luego `code` (catálogo común). `error` es la extensión histórica
específica del recorrido y se mantiene. No interpretar el texto de una excepción.
`params` y `errors` contienen datos estructurados; `request_id` y `traceparent`, cuando
existen, sirven para soporte. No registrar el pedido, la respuesta académica o una key.

Ejemplo sintético de rechazo estudiantil (sin importes ni datos de terceros):

```json
{
  "type": "urn:tpi:llm:problem:ai-balance-exhausted",
  "title": "Operación económica de IA no disponible",
  "status": 429,
  "detail": "No se autorizó una nueva operación de IA",
  "instance": "/api/llm/rag/chat",
  "error": "ai_balance_exhausted",
  "code": "LLM_AI_BALANCE_EXHAUSTED",
  "params": {},
  "errors": [],
  "timestamp": "2026-10-24T12:00:00Z",
  "request_id": "consulta-ejemplo"
}
```

`detail` es un mensaje de referencia seguro, no un texto obligatorio para la interfaz.
No exigir igualdad literal: usar los códigos y campos del contrato.

| Condición | HTTP / identificador existente | Acción sugerida y seguridad del reintento |
|---|---|---|
| Presupuesto insuficiente, inicial pendiente de bolsa o deuda | 429, `error=ai_balance_exhausted`, `code=LLM_AI_BALANCE_EXHAUSTED` | Informar capacidad insuficiente; consultar saldo/recarga. No bucle automático. La admisión bloqueada no debe despachar proveedores. |
| Sin precio/destino financieramente elegible | 503, `error=ai_pricing_unavailable` | Informar indisponibilidad y soporte; no recalcular con fallback genérico. |
| Frontera económica durable no disponible | 503, error económico del recorrido | Conservar identidad. Puede existir reserva/exposición; no cambiar la clave para forzar otra llamada. |
| Operación económica que no autoriza otro despacho | 409, `error=operation_unavailable`, `code=LLM_OPERATION_UNAVAILABLE` | Consultar el estado/replay original; no tratarlo como falta de saldo ni crear otra identidad para evitar el conflicto. |
| Cuota operativa del agente | Rechazo existente de cuota / `reason_code=quota_exceeded` | Esperar según intervalo orientativo; no confundir con recarga económica. |
| Rate limit/capacidad o agotamiento económico del proveedor, sin alternativa | 503, `error=provider_unavailable`, `code=SERVICE_UNAVAILABLE` | No pedir al alumno recargar su saldo como solución. Administración revisa credencial/capacidad. |
| Configuración o solicitud rechazada por proveedor | 422, `code=LLM_PROVIDER_REJECTED` | Revisar modelo/configuración con quien administra. No reenviar idénticamente de forma ciega. |
| Key propia del alumno rechazada | 424, `code=LLM_STUDENT_KEY`, `reason=STUDENT_KEY_INVALID, STUDENT_KEY_QUOTA o STUDENT_KEY_FAILED` | Pedirle al alumno que revise o reemplace su key. No es una falla de la plataforma. |
| Vault no disponible | 503, `error=secret_store_unavailable` | Esperar/soporte. Nunca solicitar que el alumno pegue una key. |
| Identidad ausente / rol o membresía inválidos | 401 / 403 según guard | Reautenticar o corregir autorización, sin ampliar permisos desde frontend. |
| Courses no confirma acceso | Error controlado de dependencia del recorrido | No asumir pertenencia por UUID ni mostrar datos cacheados de otro usuario. |
| Misma identidad con distinto contenido | 409/422 según contrato específico de operación | Corregir conflicto; no modificar silenciosamente el contenido durante replay. |
| Solicitud idempotente todavía pendiente | Código existente `LLM_REQUEST_IN_PROGRESS` | No iniciar otra operación equivalente con una clave nueva. Estado incierto requiere recuperación del servidor. |
| Entrada inválida | 400/422 según endpoint, `errors` cuando aplica | Resaltar campos y permitir corrección. |
| Persistencia/resultado incierto después de IA | 5xx controlado o job pendiente/unknown | No afirmar costo cero ni éxito. Consultar operación original; no repetir efectos irreversibles. |

La clasificación interna `ProviderFailureCategory` distingue INVALID_REQUEST,
INVALID_CONFIGURATION, ACCESS_DENIED, RESOURCE_NOT_FOUND, CAPACITY_LIMITED, TIMEOUT,
TRANSPORT_FAILURE, PROVIDER_FAILURE y UNKNOWN. No es un permiso para el frontend de
inventar retries: el Gateway conserva su política por categoría y decide sus candidatos.
Un 429 aislado no prueba fondos agotados. La suspensión económica utiliza evidencia
estructurada y afecta la credencial/revisión, no todas las keys de un proveedor.

### Diagnóstico de denegación de mutación y membresía

En endpoints de mutación sobre cursos/cohortes (`/api/llm/...`), cuando el actor no cuenta con permisos de escritura, la respuesta HTTP `403 Forbidden` (`ProblemDetail`) incorpora en su mapa `params` el motivo de rechazo (`reason`):

| `params.reason` | Diagnóstico del rechazo |
|---|---|
| `NO_COHORT_ROLE` | El actor no posee rol registrado en la cohorte dentro de Courses (o la membresía es nula/vacía). |
| `COHORT_NOT_ACTIVE` | La cohorte no está en estado activo o borrador (`ACTIVE`, `ACTIVO` o `DRAFT`). |
| `NO_READ_PERMISSION` | Courses informa explícitamente `can_read = false`. |
| `READ_ONLY_NO_WRITE` | El usuario posee rol docente pero Courses restringe la mutación con `can_write = false` (o `null`). |
| `ROLE_NOT_AUTHORIZED` | El rol del actor no pertenece a los roles con permiso de mutación (`TEACHER`, `DOCENTE`, `PROFESSOR`, `GESTOR`). |

`params.reason` solo está presente cuando Courses respondió la membresía y esta no habilita la mutación. Las 403 previas a esa consulta (curso, actor o usuario delegado ausentes) y la 403 "El actor no pertenece a la cohorte" (Courses respondió un 4xx no transitorio) no lo incluyen. En esta última el código HTTP devuelto por Courses no se expone en la respuesta, para no revelar si la cohorte existe: queda solo en el log interno.

## Inferencia práctica

Se preservan los códigos históricos `error` de inferencia y sus estados de operación.
Las respuestas de error agregan el formato común, sin cambiar `inference_id`, estados,
JSON de éxito ni semántica de cancelación. Rechazos temporales conservan 503 y
`Retry-After: 30`; `evaluator_disabled` conserva 409. Una falla 503 de dependencia
no se presenta como 401. Después de DISPATCHED, un timeout puede terminar en
OUTCOME_UNKNOWN y no se reenvía al proveedor automáticamente.

## Agente por eventos

`AGENT_MENTION_RESOLVED.status` no cambia. Se añade `reason_code` opcional:

| Resultado | Interpretación |
|---|---|
| ANSWERED | Respuesta con citas. |
| NO_SOURCE | Abstención por fuentes, no fallo técnico. |
| QUOTA_EXCEEDED + `ai_balance_exhausted` | Capacidad económica estudiantil insuficiente. |
| QUOTA_EXCEEDED + `quota_exceeded` | Cuota operativa del agente. |
| FAILED + `ai_pricing_unavailable` | Alternativas no cotizables con seguridad. |
| FAILED + `provider_unavailable` | Fallo técnico terminal registrado. |
| BLOCKED / DISCARDED | Consultar código existente de guardarraíl/autorización cuando consta. |
| Campo ausente o nuevo | Mantener manejo seguro de status; no fallar deserialización. |

El consumidor deduplica por `request_id` y filtra origen/contexto. Las fallas de
persistencia o propiedad transitorias se propagan para reentrega, no se confirman como
un FAILED ficticio. La publicación pasa por outbox: no promete entrega inmediata ni
exactly-once del broker. El cliente no debe publicar por su cuenta un evento de éxito.

## Carga, recuperación y soporte

- Mantener estado de carga por identidad de operación y deshabilitar doble envío accidental.
- Conservar la misma clave/contenido en reintentos permitidos por el endpoint.
- Diferenciar vacío, rechazo, pendiente, resultado válido sin evidencia y fallo terminal.
- No descontar Créditos en frontend ni sumar intentos físicos para reconstruir cargos.
- Mostrar correlación copiable a soporte, no detalles crudos de proveedor o stack traces.
- Para saldos, reservas, deuda y transparencia de roles, usar el
  [handoff de Créditos](handoff-integracion-creditos.md).

## Checklist de integración pendiente

- [ ] Gateway real conserva identidad, scopes, X-Request-Id y traceparent sin permitir suplantación.
- [ ] Courses confirma pertenencia y can_write según lectura/escritura.
- [ ] Frontend diferencia saldo estudiantil de cuota/facturación del proveedor.
- [ ] 429 económico no se oculta como respuesta pedagógica exitosa.
- [ ] 503 y pendientes no provocan reenvíos automáticos con nuevas identidades.
- [ ] Kafka entrega, deduplica y relaciona la resolución con el contexto original.
- [ ] Se comprueba un fallo real controlado en entorno integrado sin exponer secretos.
- [ ] Se registra SHA desplegado; las IT locales no se presentan como E2E real.


## BYOK: códigos y habilitación de proveedores

El tope por nivel usa `LLM_ASSISTANT_TOKEN_CAP_REACHED` (409). Las compuertas usan
`LLM_FUNCTION_DISABLED`, `LLM_FUNCTION_TEACHER_KEY_ONLY` y
`LLM_FUNCTION_MODERATOR_UNAVAILABLE` (409). El límite de operaciones de keys usa
`LLM_STUDENT_KEY_RATE_LIMITED` (429), con `Retry-After`. El contrato aprobado define
los campos de cada respuesta.

Gemini no está habilitado por defecto. Antes de habilitarlo, verificar manualmente con
una cuenta real: prueba de conexión exitosa, key inválida, cuota agotada, timeout y
respuesta del proveedor, sin registrar ni compartir la key; registrar la evidencia de
cada resultado y confirmar que el proveedor no expone secretos en errores.

La integración con Codex (`chatgpt-codex`, cuenta de ChatGPT del alumno) usa el mismo 424
`LLM_STUDENT_KEY` y las mismas razones: cuota y límites como `QUOTA`, credencial rechazada o
sin acceso como `INVALID` y el resto como `FAILED`; nunca lleva texto del proveedor. La
autorización de dispositivo responde 410 si su handle venció o es ajeno, y 502 si el
proveedor falla. También está apagado por defecto en `admitted-providers`.
