# Reproceso administrativo de incidentes de skills

Se publica en el OpenAPI 3.13.0 `POST /api/llm/admin/skill-incidents/{incidentId}/reprocess`.
La operación requiere una sesión humana ADMIN, `Idempotency-Key`, `X-Request-Id` y
`traceparent`. El cuerpo identifica la versión de origen, el intento, el motivo y, si
corresponde, la versión destino. Un intento `RETRY_EXHAUSTED` conserva la regla D7:
la corrida queda `AWAITING_ORIGIN_RESEND` y el servicio no lo reencola localmente.
La vista por equipo de Tema 12 y el inventario de autorización describen el mismo contrato.

El `409` cubre el incidente no resuelto, la versión destino que no está disponible para
invocarse y la corrida de reproceso ya abierta; el `500` queda reservado para un fallo real
de despacho. La evidencia de implementación son las pruebas unitarias del controlador y del
mapeo RFC 7807, las de seguridad del contrato y la prueba de integración PostgreSQL que
reprocesa un incidente real de punta a punta, incluido el intento `RETRY_EXHAUSTED`.
