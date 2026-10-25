# Moderación — diagnóstico y recuperación

Usar junto con el [cierre técnico](moderacion-cierre-tecnico.md) y el [handoff](../contracts/equipos/moderacion-robustez-handoff.md). Este runbook no autoriza ejecutar cambios en servidores ni editar decisiones append-only.

## Localizar una operación

Partir de idempotency_key/message_id, decision_id y X-Request-Id. Consultar la decisión vigente y su cadena supersedes_id, el trabajo de re-moderación y el outbox por esa clave. request_id y traceparent de la cola conservan la petición original para trabajos nuevos. Los históricos sin contexto usan una raíz técnica explícita; no se inventa el trace original.

El diagnóstico REST queda en degradation_reason de la decisión. El último fallo diferido queda en diagnostic_code de la cola. RETRIES_EXHAUSTED y TTL_EXPIRED son causas terminales; no reemplazan la causa anterior de la decisión inicial. No copiar candidate/context_json a tickets o logs.

## PENDING prolongado

1. Revisar estado, attempts, next_attempt_at, lease_until, claim_generation y diagnostic_code.
2. Si el lease sigue vigente, existe un dueño posible; no liberar manualmente ni reclasificar con otra clave.
3. Si venció, la siguiente pasada puede recuperarlo. El token anterior ya no puede confirmar.
4. UNKNOWN requiere revisar disponibilidad/dato de Cursos; no habilitar IA saltando la guarda.
5. TIMEOUT/PROVIDER_UNAVAILABLE/CIRCUIT_OPEN requieren revisar M1 y disponibilidad; no convertirlos en cuota interna.
6. QUOTA_EXHAUSTED es la política interna explícita. Un HTTP 429 externo es PROVIDER_RATE_LIMITED.
7. FAILED debe tener su EXPIRED en el outbox si existía una decisión PENDING. DONE debe apuntar al veredicto final; comprobar transacción y correlación.
8. Un resultado ya final no se sobrescribe. La revisión humana y apelación de Chat conservan sus flujos.

El lease predeterminado dura 60 s. El máximo de intentos y backoff provienen de configuración existente. La toma cuenta el intento aun si el proceso reinicia antes de resolver. El TTL usa llm.moderation.queue.ttl (PT24H); también invalida resultados tardíos, sin esperar al scheduler de expiración.

## Kafka detenido

Revisar relay/outbox, intentos y próxima ejecución, conectividad y autorización del broker. La decisión durable no implica entrega externa confirmada. No borrar filas para reactivar publicación. Al recuperarse el broker puede haber reentrega: conservar el mismo event_id y la deduplicación del consumidor. La key sigue siendo message_id. Revisar dead-letter de reversión cuando el mensaje no corresponde a la decisión; no contabilizar una reversión ajena como falso positivo.

## Costos y modelos

Separar alias funcional (omni-moderation/llama-guard) de provider/deployment/credential_id económicos. Consultar evidencia física por intento y dominio MODERATION. La presencia del usuario como atribución no lo convierte en pagador. Costos no conocidos y consumo parcial se investigan en el ledger compartido; no escribir costo cero para cerrar un incidente.

Si falta una credencial o Vault falla, seguir el runbook de Gateway existente. No imprimir secretos ni respuestas crudas. No completar corpus ni llamar proveedores reales sin autorización de gasto.

## Administración y métricas

Un cambio de modelo/configuración invalida la acreditación del examen para futuras activaciones: ejecutar preview con respuestas disponibles de esa configuración. Los exámenes anteriores siguen legibles; no editar sus fingerprints.

Completion tiene un lock de sesión dedicado; shutdown cancela jobs pendientes y cierra sus locks. Revisar sesiones/errores JDBC antes de repetir una operación que aparece en curso. No manipular pg_advisory_unlock desde una sesión ajena.

Los contadores unverified usan la etiqueta acotada course_cohort_id=all. El detalle por curso se consulta en persistencia, evitando una serie por UUID. Los endpoints de estadísticas de incidentes/apelaciones son legados: no representan el total de candidatos sociales actuales.

## Validaciones posteriores

Comprobar respuesta durable, fila final única, outbox y recepción deduplicada en Chat. Una prueba local no demuestra el E2E desplegado. Registrar escenario, SHA, comando, resultado y limitaciones sin contenido sensible.
