# Auditoría de proveedores de IA y eventos para el historial de Back Office (2026-11-20)

Origen: [issue 511](https://github.com/2026-P4-BE/tpi-llm/issues/511), pedida por Back Office (Tema 12).

## Decisión anterior

- Agregar y corregir el saldo de una key ya se auditaban en `llm.audit_events`, dentro de la misma transacción que
  el movimiento (`FundsBookkeeping`).
- Alta, edición, rotación de la clave y baja de un proveedor no dejaban auditoría ni tenían transacción. La baja ni
  siquiera recibía quién la pedía.
- Nada de esto se publicaba: Back Office no tenía cómo mostrarlo en su historial.

## Motivo

- Back Office necesita mostrar esas seis operaciones en su historial de auditoría, sin leer nuestra base.
- La issue asumía que los proveedores globales no tienen organización. Ya no es así: desde el aislamiento por
  organización (PR 439, 444 y 454) cada key `GLOBAL` pertenece a una, así que el `organization_id` existe.
- Back Office ya registra por su cuenta `LLM_CREDENTIAL_CREATED` y `LLM_CREDENTIAL_DELETED` desde su fachada. Dos
  fuentes para el mismo hecho se pueden contar dos veces: esa decisión es de Tema 12.

## Regla vigente

1. **Auditoría en origen, siempre.** Alta, edición, rotación y baja dejan una fila en `llm.audit_events`
   (`resource_type = 'provider-credential'`, acciones `provider-credential.created`, `.updated`, `.secret-rotated` y
   `.disabled`) con actor, momento del hecho, curso y organización. El cambio en la base, su fila y su evento van en
   una sola transacción (`ProviderAdminAuditTrail`). Las llamadas al Vault siguen afuera, en un orden que no rompe
   nada si esa transacción falla: al rotar, la key nueva se guarda antes y la base sigue apuntando a la versión
   anterior hasta confirmar; al quitar, la key se borra recién después de confirmada la baja (si el Vault no
   responde ahí, la baja queda y el log pide borrar la key a mano).
2. **Qué no se audita.** Una edición que no cambia nada responde igual y no escribe. Un rechazo (404, 409, clave que
   el proveedor no acepta) no deja fila. La repetición de un pedido de saldo con la misma `Idempotency-Key` tampoco.
3. **Datos seguros.** Ni la auditoría ni el evento llevan el secreto, su máscara, la referencia al Vault, su versión
   ni un hash. De la configuración solo se guardan los nombres de las claves que cambiaron: sus valores pueden traer
   una URL con credenciales. `ProviderAdminFact` no tiene ningún campo donde eso pueda entrar.
4. **Eventos propuestos y apagados.** `PROVIDER_CREDENTIAL_CREATED`, `_UPDATED`, `_SECRET_ROTATED`, `_DISABLED`,
   `_FUNDS_TOPPED_UP` y `_FUNDS_SET` van por el outbox a `llm.events`, con `credential_id` como clave y la
   organización de la credencial en el sobre. El `event_id` es determinista por hecho. Salen solo con
   `llm.credentials.audit-events.enabled=true` (`LLM_CREDENTIALS_AUDIT_EVENTS_ENABLED`), apagado por defecto: el
   contrato sigue como `proposed` hasta el acuerdo escrito de Tema 12.
5. **Alcance de la emisión.** Se emiten las keys de la organización y las de un curso. Las personales de un docente
   ("Mis keys") quedan solo en nuestra auditoría. La carga de saldo legada por proveedor (sin key) no emite evento.

## Fuentes

- Código: `ProviderAdminFact`, `ProviderAdminAuditTrail`, `ProviderAdminAuditPort`, `ProviderAdminEventPort`,
  `ProviderCredentialAuditOutboxAdapter`, `ProviderCredentialAuditPayload`, `NoOpProviderAdminEvents`,
  `AuditRepository.append`, `ProviderCredentialService.create`, `ProviderCredentialAdminService` (`update`, `rotate`,
  `remove` y sus variantes personales) y `FundsBookkeeping.commitKeyMovement`.
- Sin migración: `llm.audit_events` ya tenía `id`, `occurred_at`, `course_id` y `organization_id`. Sin dependencias
  nuevas. Sin cambio de OpenAPI.

## Documentos corregidos

- [`llm-service.asyncapi.yaml`](../contracts/llm-service.asyncapi.yaml) 9.25.0 → 9.26.0: operación
  `publishProviderCredentialAudit` (`proposed`), mensaje `ProviderCredentialAudited` y esquema
  `ProviderCredentialAuditEvent`.
- [`tema-12-backoffice-admin.md`](../contracts/equipos/tema-12-backoffice-admin.md): §4.1 (propuesto) y puntos
  abiertos 7 a 10.
- [`KAFKA_EVENT_STANDARD.md`](../contracts/KAFKA_EVENT_STANDARD.md): fila en §4 y clave en §6.

## Pendiente con Tema 12

1. Qué fuente queda para alta y baja, para no contar dos veces.
2. Nombres de los seis tipos, y si `DISABLED` les sirve (es una deshabilitación, no un borrado).
3. Alcance: organización y curso sí, personales no.
4. Actor: enviamos `user_id` y tipo; nombre y rol los resuelve Back Office.
5. Historia previa: los movimientos de saldo anteriores se pueden reemitir; el resto no tiene registro.

Con esas respuestas el contrato pasa a acordado y se enciende el flag.

## Evidencia de prueba

- `ProviderAdminFactTest`, `ProviderAdminAuditTrailTest`, `ProviderAdminEventsFlagTest`.
- `ProviderCredentialAuditOutboxAdapterTest` (Postgres real): fila del outbox, `event_id` estable, cuerpo conforme al
  AsyncAPI, fila de auditoría y rollback conjunto si el evento no se puede encolar.
- `ProviderCredentialAuditEventsIT` (flag encendido, por HTTP): las seis operaciones dejan un evento por hecho; la
  edición sin cambios, los rechazos y la repetición de un pedido no dejan nada; una key personal se audita y no se
  publica; el adaptador exige la transacción del cambio.
- `ProviderCredentialAdminIT` (flag apagado): la auditoría se escribe y el outbox queda sin eventos de credenciales.
