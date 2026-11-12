# Piloto MANAGED, compra y devolución B8

## Orden de integración

1. Integrar G03 con Flyway V236. Mantener apagados `LLM_CREDITS_MARKET_ENABLED`, `LLM_CREDITS_MARKET_FINALITY_ENABLED` y `LLM_CREDITS_MANAGED_ACTIVATION_ENABLED`.
2. Integrar Mercado con el contrato [Mercado y G03](../contracts/equipos/creditos-b8-mercado-finalidad.md). Desplegar la saga con compra y devoluciones deshabilitadas. Configurar en Gateway el principal y las dos capacidades de B8 para Mercado. Permitir a LLM un token propio de organización con audiencia y scope de lectura de holds de Accounting.
3. Integrar [Accounting](../contracts/equipos/creditos-b8-accounting-finalidad.md) y [AulaQuest](../contracts/equipos/creditos-b8-aulaquest-finalidad.md). Acordar productor, autorización y verificación de la prueba antes de habilitar refunds post-entrega.
4. En un entorno descartable, con aprobación institucional y fondos simulados, habilitar las rutas solo para el piloto. Preparar una cohorte exclusiva de prueba con política de precios y Tutor ENFORCE. Usar referencias de checkpoint, compatibilidad y transición de la intervención. Verificar diagnóstico, reconciliación y ausencia de operaciones pendientes. Activar MANAGED explícitamente. Aso prueba queda excluida.
5. Mantener un registro del caso por organización, cohorte, oferta, orden, hold, prueba, request y trace. En caso de error incierto, conservar la saga en conciliación y consultar la prueba persistida antes de repetir el mismo comando. Conservar siempre el comprobante de refund de Accounting.

## Casos E2E en entorno descartable

- Financiar el curso con origen institucional y una contribución docente aprobada. Preparar un alumno con 20.000 Créditos institucionales y 40.000 docentes gratuitos. Desde el formulario docente, guardar oferta inactiva, provisionar un paquete de 40.000, vincular y publicar. Validar replay exacto y rechazo de stock contradictorio.
- Comprar como alumno. Confirmar una reserva LLM, un hold COMMITTED, una entrega y un débito de monedas. Repetir la consulta tras simular pérdida de la respuesta de entrega. Confirmar 100.000 asignados.
- Congelar el respaldo docente con causa institucional. Confirmar 20.000 utilizables y 80.000 congelados fuera de reserva. Confirmar que solo la compra de 40.000 aparece técnicamente elegible. En un alumno separado, reservar inferencia antes del freeze y comprobar que no autoriza un nuevo despacho con esa fuente.
- Solicitar reembolso, aprobar como ADMIN y verificar `WITHDRAWN_AFTER_DELIVERY` con la misma organización, orden y hold. Comprobar historial DELIVERED, 40.000 retirados, 40.000 gratuitos congelados, 20.000 utilizables y stock sin reposición. Repetir retiro con la misma llave y verificar la misma prueba. Repetir delivery y verificar conflicto.
- Mercado solicita un refund total una vez con la prueba G03. Perder y recuperar el resultado, confirmar una sola reversión de monedas y el hold histórico COMMITTED. Sustituir respaldo válido por 40.000 del remanente gratuito y confirmar 60.000 utilizables, sin restaurar el retiro.
- Crear otra orden y mantenerla pagada sin entrega. Competir cierre con delivery. Si vence el cierre, comprobar `CLOSED_UNDELIVERED`, capacidad liberada o restringida según respaldo, rechazo posterior de delivery y refund total una sola vez. Si vence delivery, Mercado debe conservar la entrega y rechazar el circuito de cierre.
- Verificar aislamiento de tenant y rol, ausencia de cargos por replays, coherencia `credit_positions_match` y `credit_facts_match`, y un caso separado con consumo parcial que rechaza retiro. Las verificaciones PostgreSQL del repositorio usan dobles de Accounting. El E2E anterior requiere servicios integrados.
