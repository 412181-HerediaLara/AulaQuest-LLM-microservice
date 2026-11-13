# B8 — Recuperar respaldo, entrega y cierre (G03)

Procedimiento para un entorno habilitado con autorización institucional. Consultar el [piloto de disposición B8](piloto-b8-finalidad.md) para el orden de integración, flags y pruebas.

Una reserva retiene capacidad; no promete entrega mientras su respaldo esté restringido.
`CLOSING` persiste si quedan reservas o capacidad congelada. El paso del tiempo no cancela nada.
`CLOSED` termina las ventas del cupo, pero no revoca derechos ya entregados.

## Diagnóstico y actores

El operador económico G03 autorizado diagnostica organización/cohorte, cupo, fuentes y órdenes
con las lecturas B7 (`CreditEconomyQueryPort`, `MarketCapacityPort.inspect`) y la consulta B8 por orden. Registrar `X-Request-Id`, `traceparent`,
referencia de evidencia, versiones y responsable. Nunca registrar credenciales ni prompts.
Consultar `restricted_credits`, `reserved_credits`, `allocated_credits`, estado de cupo,
estado de orden y `delivery.backing_restricted`. `commitments_pending=false` no basta para cerrar:
puede quedar capacidad libre congelada.

Mercado controla la saga y la matrícula; Accounting certifica el estado monetario. G03 no puede
inferirlo desde `hold_id` o `paid=true`. Sin verificador aprobado, entrega/cancelación responden
503 y no mutan fondos. El procedimiento queda preparado, no probado entre equipos reales.

## Corregir una definición de paquete equivocada

La definición la autoriza G03: Mercado solo compara `credits_quantity` con el paquete guardado.
`package_credits` permanece inmutable incluso en un pool OPEN sin órdenes ni reservas. No se
edita ni elimina el cupo, se reutiliza su oferta ni se cambia el trigger V211 para corregirlo.

1. Coordinar con Mercado la suspensión de ventas de la oferta equivocada. El operador G03
   inspecciona estado, versión, órdenes, reservas y respaldo en la organización/cohorte correctas;
   registra la incidencia y la definición aprobada, sin asumir que OPEN significa «sin compromisos».
2. Solicitar el cierre mediante la operación B8 existente
   `POST /api/llm/internal/v1/credit-market/pools/{capacity_pool_id}/closure-requests`
   (o el comando interno correspondiente, si el transporte sigue deshabilitado). No habilitar
   el canal para ejecutar este procedimiento. Con capacidad activa y sin compromisos, el cierre
   devuelve CLOSED y libera la capacidad una sola vez; repetirlo no vuelve a liberarla.
3. Si queda CLOSING, capacidad restringida u órdenes pendientes, seguir «Recuperar y reintentar»
   antes de dar el cierre por efectivo. No forzar estados, borrar reservas ni reasignar el mismo
   respaldo comprometido a otro cupo. Conservar versiones, referencias y liberación confirmada.
4. Tras confirmar CLOSED, G03 autoriza un **nuevo cupo con una nueva oferta estable de Mercado**:
   `MarketCapacityPort.configureCap` con la nueva referencia y versión inicial de creación, seguido
   de `bindPackage` con el nuevo tamaño aprobado y la versión vigente del nuevo cupo. Revalidar
   fondos disponibles y aprobación; el cierre no autoriza financiamiento adicional. Son los
   mecanismos internos existentes, no una nueva ruta de administración ni SQL manual.
5. Mercado valida el nuevo vínculo con `/pools/link`, enviando el tamaño aprobado en
   `credits_quantity`. Verificar nuevo pool OPEN, paquete y capacidad, conservar la relación
   entre incidencia, cupo cerrado y reemplazo. El cupo anterior mantiene identidad y paquete,
   queda CLOSED y rechaza reservas nuevas. No redirigir órdenes históricas al reemplazo.

Si el reemplazo también resulta incorrecto, cerrar ese cupo y repetir el procedimiento con
nuevas identidades; nunca reabrir, renombrar o eliminar el anterior. El IT
`anIncorrectPackageOnAnEmptyOpenPoolIsRecoveredByClosureAndANewOffer` fija esta decisión con
PostgreSQL: rebinding rechazado aun vacío, cierre/liberación idempotentes, nueva oferta/paquete,
reserva válida en el reemplazo y conciliación sin duplicar fondos. No prueba coordinación real
con Mercado ni certifica un actor administrativo provisionado.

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
   Si RELEASED está verificado, cancela la reserva. Si el pago está COMMITTED y se decide compensar una orden sin entrega, obtener primero la prueba `CLOSED_UNDELIVERED`. Repetir cierre del cupo hasta CLOSED después de resolver órdenes y capacidad restringida. Verificar journal/reconciliación y una sola entrega.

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
| Derecho ya entregado y luego congelado | Recuperar respaldo o evaluar retiro institucional | Si se autoriza el retiro, persistir `WITHDRAWN_AFTER_DELIVERY` antes de pedir refund total | Remanente restringido hasta recuperación o retiro irreversible |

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
