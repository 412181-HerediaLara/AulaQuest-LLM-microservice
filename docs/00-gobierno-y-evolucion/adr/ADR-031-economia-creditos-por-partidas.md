# ADR-031 — Economía de Créditos por partidas

Estado: decisiones funcionales aprobadas por el usuario; implementación interna
B0–B7 validada con el gate integral B9 (2026-11-01); B8 bloqueado por contratos
externos. No implica habilitación.
Fecha: 2026-10-31. Base: `012ae25c21278385f266e10d261b59fa5e18c6e4`.

## Autoridades e invariantes

USD continúa siendo la unidad contable; `CREDITS_V1` convierte 100.000 Créditos/USD.
El presupuesto de cohorte es único. La contribución ADMIN y los aportes docentes
conservan identidad independiente. Aprobar un aporte reconoce presupuesto interno,
sin garantizar ni bloquear fondos comerciales del proveedor. Una key no es una cuenta
económica independiente. La pertenencia a un grupo económico requiere evidencia privada.

El ledger lógico existente conserva consumo y reservas. El journal de procedencia
referencia esos hechos; nunca agrega costo físico de `ai_call_log`. Presupuesto y
asignaciones existentes son las proyecciones compatibles. Un traslado a Mercado y una
entrega al alumno no crean financiación. Una operación y su procedencia deben confirmar
o revertir juntas. No se permite un writer que omita la atribución en cohortes gestionadas.

Origen financiero, ubicación, adquisición, protección y uso son dimensiones separadas.
La selección FIFO conserva fecha original y secuencias durables. Una congelación restringe
remanente atribuible, incluidos cupos y derechos comprados, sin modificar consumo ni borrar
historia. Timeout, 429 y fallas aisladas no prueban pérdida de respaldo. La recuperación y
la sustitución autorizada no vuelven a acreditar al alumno. El flujo personal/institucional
de credenciales docentes conserva su tratamiento actual.

Comprar con deuda está permitido. La asignación aumenta por el importe íntegro adquirido.
Primero se cubre consumo anterior no cubierto, después reservas insuficientemente respaldadas,
y el resto queda libre. Cubrir consumo no registra otro débito ni deja protección ficticia.
Lo aplicado a reservas conserva su retención y puede recuperar protección libre si se libera.
El piso absoluto es consumo + reservas + comprado protegido libre, con reducción materializable
únicamente desde fragmentos gratuitos libres. El comprado reservado ya está incluido en reservas.
Las fórmulas y ejemplos ejecutables están en `PurchaseApplication` y `ProtectedAllocation`.

## Persistencia y corte

Se agregan las ocho estructuras aprobadas: cohortes/checkpoints, políticas, fuentes,
comandos, partidas, postings, cupos y órdenes. No se modifica ninguna migración anterior.
Journal, partidas y comandos terminados son inmutables; comandos mantienen actor humano
real o actor técnico sin usuario ficticio. Las referencias de tenant usan claves compuestas.

El corte es explícito, bajo el mismo advisory lock de cohorte que el ledger. Verifica
`course_organizations`, incorpora presupuesto/asignaciones/uso vigentes como apertura
`LEGACY_UNKNOWN` y conserva referencias canónicas. No inventa procedencia ADMIN del pasado,
fechas originales ni financiación para cuadrar deuda. GET y construcción de componentes
no importan ni activan cohortes. Repetir el corte con la misma identidad no crea otra apertura;
cambiar organización o evidencia produce conflicto.

`TRACKING` mantiene procedencia consolidada desconocida con los writers existentes. No es
atribución FIFO por fuente. La migración V202 registra cambios dentro de la transacción del
writer, incluidos eventos intermedios que se revierten si falla la operación. Cuando aparece
financiación independiente aprobada, el tracker rechaza writers sin atribución en lugar de
reclasificar sus movimientos como legacy. Esta guarda no sustituye integrar esos writers.

`MANAGED` exige transición frontend y el comando ADMIN independiente ya probado. La sola
referencia de transición en BD no acredita todos los requisitos. Este incremento no incorpora
un comando de activación ni activa cohortes. Los fixtures MANAGED de pruebas no son rollout.

## Contratos internos y transición pública

`CreditProvenancePort` ofrece checkpoint explícito y posiciones consistentes por tenant.
`FundingRequestPort` persiste límites y solicitudes/cancelaciones pendientes. Requiere un
actor humano, clave y evidencia; sus adaptadores no constituyen una frontera de autorización.
Los casos de uso y controladores B4/B6 resuelven permisos efectivos frescos, Courses
y organización antes de llamar esos puertos. Las rutas v2 están deshabilitadas por
defecto y exigen autorización en modo ON. Las capacidades adicionales requieren alta
y grants externos de Identity; el código local no los concede. Ningún puerto se
publica como contrato M2M acordado.

Las solicitudes no acreditan presupuesto ni crean partidas. La cuota incluye pendientes y
aprobados; consumir/congelar no la libera. La cancelación pendiente sí la libera. Las políticas
de cohorte y grupo se bloquean por orden durable, antes del lock de cohorte. La key de comando
se serializa antes de esos locks. Idempotencia, input privado y resultado quedan en el mismo
commit. Un cambio de payload con la misma clave es conflicto.

El PUT ADMIN antiguo conserva total absoluto en legacy. En MANAGED no debe reinterpretarse
como contribución ADMIN. Cuando pueda retirar financiación ajena debe fallar sin escritura
con `409 economic_contract_upgrade_required`, ProblemDetail y correlación. Esta respuesta
y el nuevo comando están implementados y probados; su adopción por consumidores
actuales debe acreditarse antes de activar fuentes independientes.
No se promete compatibilidad transparente: frontend debe migrar primero.

Las lecturas propias distinguen disponible contable (`A-C-R`) y utilizable, adquirido
bruto, aplicado a obligaciones, protegido libre/reservado y congelado. Excluyen secretos,
fingerprints, versiones privadas de credenciales y evidencia operativa sensible.
No cambian silenciosamente los significados de los DTO anteriores.

## Mercado y límites de este ADR

B7 es capacidad interna con puertos/fakes. B8 exige acuerdo de Mercado, Accounting e Identity:
endpoints, scopes, eventos, captura y compensación permanecen sin fijar. Una compra no puede
duplicarse por timeout ni cambiar identidad para reintentar. No se liberan compromisos cuando
es incierto el cobro o la entrega. No se aceptan órdenes esperando financiación futura.
El relevamiento de los contratos reales de Mercado, Accounting, Gateway e Identity y lo que
falta en cada uno está en [requisitos a otros micros, sección D](../../contracts/requisitos-a-otros-micros.md#d-requisitos-comerciales-de-la-economía-de-créditos-b8).

La evidencia de derechos, congelación, contribuciones independientes y Mercado interno
incluye operaciones reales y pruebas PostgreSQL; la existencia del esquema por sí sola
no las acredita. El estado efectivo y los resultados integrales se mantienen en
[el documento de continuidad](../../02-arquitectura-y-plataforma/economia-creditos-por-partidas.md).
No se habilita ninguna capacidad nueva por este ADR.
