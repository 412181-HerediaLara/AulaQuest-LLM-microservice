# G03 → Mercado — Novedades de B8, candidato 2

2026-11-02. **PROPUESTO / NO APROBADO / DESHABILITADO.** Documento listo para compartir;
no enviado automáticamente. Reemplaza solo los puntos indicados del candidato anterior.
B8 base ya se integró por PR #386; el incremento de paquete fijo se prepara por separado.

Una orden B8 v1 compra exactamente una unidad del paquete fijo. Con oferta de 5000 Créditos,
5000 es válido; 7000 y 10000 se rechazan sin efectos. Dos paquetes requieren dos order_ref.
G03 guarda la definición inmutable al autorizar internamente el cupo; `/pools/link` solo
comprueba el valor recibido y devuelve el almacenado. Mercado no crea, financia ni redefine
capacidad. Caps anteriores sin definición no permiten ventas nuevas; sus órdenes conservan
cantidad y derechos. Nuevos errores 409: `package_not_configured` y `package_mismatch`.

Por este cambio semántico y el formato de oferta, la respuesta pasa a `b8-candidate-2`.
Se mantienen siete operaciones y nombres de campos; el OpenAPI sigue separado y candidato.
El cierre preserva reservas y capacidad restringida. G03 documentó reactivación/sustitución B7,
reintento de entrega y cierre efectivo. Si no se recupera el respaldo ni existe compensación
ratificada, el caso permanece bloqueado sin cancelar derechos ni liberar fondos ajenos.

## Compatibilidad con pedidos del candidato 1

`package_credits` y `packages_available` son campos de **respuesta** del vínculo. No se exige
agregar `package_credits` a ningún pedido: el tamaño sigue viajando en `credits_quantity`.
Un cliente debe aceptar `contract_version=b8-candidate-2` y coordinar su interpretación antes
de activar el canal; no se promete compatibilidad semántica para compras de cantidad libre.

| Pedido a `/pools/link` | Respuesta del candidato 2 |
|---|---|
| Payload anterior sin `package_credits`, con `credits_quantity` entero igual al paquete durable y oferta decimal válida | 200, `package_credits` y `packages_available` en la respuesta |
| Sin `credits_quantity` (campo ya requerido en candidato 1) | 400 `invalid_request`, sin efectos |
| Cantidad válida pero distinta del paquete durable | 409 `package_mismatch`, sin efectos |
| Cupo histórico sin definición autorizada | 409 `package_not_configured`, sin efectos |

`MarketCreditChannelControllerTest.candidateOneLinkPayloadNeedsNoPackageCreditsFieldAndKeepsExplicitRejections`
ejercita HTTP y el servicio real, con puertos de persistencia simulados, y verifica que no se
ejecuten comandos económicos. `CreditMarketChannelIT` prueba las restricciones de cantidades
de reserva y el replay histórico con PostgreSQL. El cierre/reemplazo de un paquete equivocado
está en el runbook; la definición no cambia aunque aún no existan reservas.

| Asunto | Confirmado por Mercado | Implementado / decisión G03 | Pendiente externo |
|---|---|---|---|
| Cohorte | course_id identifica cohorte lógica | UUID exigido en frontera LLM | Cursos garantiza UUID |
| Oferta | Long positivo enviado como decimal string | Formato canónico y binding inmutable al cupo | Estabilidad al reactivar/republicar; otro ID no hereda cupo |
| Orden | order_ref UUID distinto del ID numérico interno | order_id en LLM = order_ref, replay durable | Coordinación wire final |
| Paquete | Paquetes fijos propuestos | Exactamente una unidad, tamaño bajo autoridad G03 | Ratificación del candidato 2 |
| Matrícula/cabeceras | Mercado verifica matrícula y enviará X-Request-Id/traceparent | Trazabilidad y aislamiento conservados | Pruebas conjuntas |
| Pago | GET holds actual carece de vínculos suficientes | Verificador productivo ausente, fail-closed | Accounting amplía evidencia auténtica y búsqueda por orden |
| Congelación | Mercado puede consultar antes del débito | Ruta G03 de recuperación y cierre documentada/probada internamente | Compensación monetaria y actor responsable |
| TTL | 300 s por defecto, rango 60–86400 según Accounting | Sin vencimiento autónomo de reservas LLM | Accounting ratifica terminalidad y recuperación |
| M2M | Identity/Gateway deben responder | Flag apagado; lista/scopes vacíos deniegan | Identidad, audience y capacidades compra/cupos |
| Saga | Mercado informó que puede prepararla apagada | Núcleo G03 preservado | No se afirma implementación Mercado ni E2E |

Accounting devuelve hoy hold_id, order_id, order_type, amount (monedas), status, expires_at y
release_reason. No bastan para certificar organización, alumno, oferta y Créditos IA. LLM no
deriva créditos desde monedas. La propuesta para Accounting es una respuesta autenticada consultable
por LLM, a través del Gateway, que vincule hold, tenant, alumno, order_ref, oferta, créditos y
COMMITTED terminal; también una resolución por order_ref sin hold_id. **Es una propuesta de
evidencia, no una API publicada ni un cambio aprobado de Accounting.**

Preguntas que siguen abiertas:

1. Accounting: ¿cómo certificará todos los vínculos y resolverá por order_ref sin hold_id?
2. Accounting/Mercado: ¿qué compensación real existe para COMMITTED sin entrega recuperable,
   quién la decide y con qué umbral? ¿Cómo se certifica RELEASED al vencer DIRECT_PURCHASE?
3. Identity/Gateway: identidad técnica, audience y capacidades definitivas de compra/cupos.
4. Mercado/Cursos: garantía UUID de cohorte y conservación del offer_id al reactivar/republicar.

No hay habilitación, despliegue, pagos reales ni E2E declarado. Las confirmaciones de Mercado
no sustituyen aprobación de Accounting o Identity. El [contrato candidato](mercado-b8-creditos-ia-contrato-candidato.md)
y el [runbook G03](../../06-operacion-calidad-y-pruebas/runbook-b8-recuperacion.md) detallan las garantías.
