# B8 — Recuperar respaldo, entrega y cierre (G03)

Estado: procedimiento interno, candidato HTTP **NO APROBADO / DESHABILITADO**.
No habilita flags ni permisos. No autoriza comandos SQL manuales ni devolución de monedas.

Una reserva retiene capacidad; no promete entrega mientras su respaldo esté restringido.
`CLOSING` persiste si quedan reservas o capacidad congelada. El paso del tiempo no cancela nada.
`CLOSED` termina las ventas del cupo, pero no revoca derechos ya entregados.

## Diagnóstico y actores

El operador económico G03 autorizado diagnostica organización/cohorte, cupo, fuentes y órdenes
con los read models B7 (`CreditEconomyQueryPort`, `MarketCapacityPort.inspect`) y la consulta
B8 por `order_ref`, cuando el transporte esté ratificado. Registrar `X-Request-Id`, `traceparent`,
referencia de evidencia, versiones y responsable. Nunca registrar credenciales ni prompts.
Consultar `restricted_credits`, `reserved_credits`, `allocated_credits`, estado de cupo,
estado de orden y `delivery.backing_restricted`. `commitments_pending=false` no basta para cerrar:
puede quedar capacidad libre congelada.

Mercado controla la saga y la matrícula; Accounting certifica el estado monetario. G03 no puede
inferirlo desde `hold_id` o `paid=true`. Sin verificador aprobado, entrega/cancelación responden
503 y no mutan fondos. El procedimiento queda preparado, no probado entre equipos reales.

## Recuperar y reintentar

1. Suspender nuevas confirmaciones de débito desde Mercado si hay restricción. Si se solicita
   cierre B8, repetir la misma operación monótona: OPEN pasa a CLOSING, solo se libera capacidad
   libre y activa. Nunca usar reducción de un cupo abierto para simular cierre.
2. G03 obtiene una decisión económica explícita y evidencia durable. El actor humano necesita
   organización correcta y permisos efectivos; Mercado no recibe esta autoridad.
3. **Reactivación:** reutilizar `FundingBackingPort.change(Change)` con `state=ACTIVE`, fuente,
   credencial personal válida del mismo responsable/grupo económico, versiones de fuente/cohorte
   vigentes y contexto humano. `JdbcFundingBacking.lockReplacement` comprueba propiedad, política,
   revisión y disponibilidad. No basta cambiar el estado de un cupo.
4. **Sustitución institucional:** si no se puede rehabilitar la fuente, G03 decide financiar su
   obligación con `FundingBackingPort.substitute(Substitution)`: fuente restringida, monto USD
   exacto autorizado, versiones y evidencia. Reutiliza `CreditBackingSubstitution`, conserva
   compromisos y derechos, no crea otra compra del alumno. Ante conflicto de versión, releer y
   reevaluar; no repetir ciegamente con otro idempotency key.
5. Los comandos ya tienen las rutas B7 `/api/llm/v2/credits/courses/{course}/funding/backing`
   y `/funding/substitutions` en `CreditFundingController`. Exigen `llm.budget-admin.write` más
   `llm.funding-backing.write`, `Idempotency-Key`, evidencia y contexto humano autorizado mediante
   `CreditEconomyAuthorization`; están sujetos al rollout `llm.credits.http-enabled`. Su existencia
   no acredita permisos provisionados en Identity. No se agrega ninguna ruta ni se enciende aquí.
6. Recuperado el respaldo, Mercado reconsulta orden y evidencia monetaria. Si COMMITTED está
   verificado y coincide en todos los términos, reintenta entrega con el mismo order_ref/hold.
   Si RELEASED está verificado, cancela la reserva. Repetir cierre hasta CLOSED después de
   resolver órdenes y capacidad restringida. Verificar journal/reconciliación y una sola entrega.

## Cuadro de decisión

| Situación | G03 | Mercado / Accounting | Efecto permitido en LLM |
|---|---|---|---|
| Sin hold conocido | Conservar reserva | Buscar por order_ref en Accounting; contrato pendiente | 503 hasta evidencia terminal confiable; nunca asumir «no hubo pago» |
| HELD | Recuperar respaldo si procede | Mercado pide liberar o espera decisión; Accounting certifica | No entrega ni cancelación todavía (`payment_held`) |
| RELEASED verificado | Mantener trazabilidad | Mercado solicita cancelación | Libera reserva una vez; luego reintentar cierre |
| COMMITTED verificado y respaldo activo | Diagnosticar posición | Mercado solicita entrega | Entrega una vez; no cancelación ordinaria |
| COMMITTED + delivery_blocked | Reactivar o sustituir con aprobación | Mercado conserva orden pendiente; Accounting/Mercado evalúan compensación | Reserva intacta, sin liberación ni acreditación sin respaldo |
| Evidencia incompleta/distinta | No bajar controles | Accounting debe aportar vínculos auténticos | payment_evidence_mismatch / payment_unverifiable, sin efectos |
| Timeout / 503 / incertidumbre | Consultar estado durable | Mercado consulta por orden antes de acción incompatible | Conservar compromiso; replay idéntico seguro |
| Respaldo recuperado | Verificar fuentes/posiciones | Resolver según COMMITTED o RELEASED | Reintentar entrega/cancelación y después cierre |
| Respaldo irrecuperable, sin compensación acordada | Escalar decisión económica | Accounting/Mercado deben ratificar compensación real | Bloqueado: puede quedar CLOSING/RESERVED indefinidamente |
| Derecho ya entregado y luego congelado | Recuperar/sustituir respaldo | No cobrar de nuevo ni cancelar compra ordinaria | Remanente protegido intacto, uso restringido hasta recuperación |

Liberar un hold HELD no revierte COMMITTED. No se promete que COINS_REVERSAL cubra compras
directas: la respuesta de Mercado no lo verificó. No hay TTL LLM, timeout de limpieza ni
cancelación destructiva. Accounting informa, vía Mercado, TTL DIRECT_PURCHASE de 300 s por defecto
(60–86400 configurable); debe ratificar la semántica terminal y su búsqueda sin hold_id.

## Evidencia automatizada

`CreditMarketChannelIT` cubre congelación después de reservar, reactivación, sustitución,
derechos entregados restringidos, cierre con capacidad congelada, congelación antes de reserva,
cierre después de sustitución y carreras de reserva/entrega/cancelación/cierre. Usa PostgreSQL
real y Accounting **fake de test**. `CreditProvenanceIT` conserva las regresiones del núcleo B7;
sus fakes comerciales no acreditan aprobación de una operación monetaria real.
