# Cierre ejecutable de Créditos: evidencia y límites

> Registro histórico anterior a la ampliación de #402. Sus gates y snapshots no
> acreditan el árbol ampliado o el servidor posterior. Ver la
> [actualización](2026-11-03-creditos-pr402-ampliacion.md).


Rama local `fix/g03-credit-e2e-closure`, base `origin/develop`
`d260f873528bee8a5b8aa66724e4eb52a2464f15`. Sin commit, push, PR, merge ni despliegue.
No se tocaron worktrees de otros integrantes, AGENTS.md, CLAUDE.md, contratos, migraciones,
dependencias ni reglas de calidad.

## Matriz de entrega

| Frente | Estado | Evidencia / dueño restante |
|---|---|---|
| Fallo de precio antes de conceder crédito en Tutor | Implementado no mergeado; probado | Cotización adelantada en IndividualBudgetInvocation; unitario y dos IT de precio inválido |
| ADMIN → profesor → alumno → reserva → consumo → liquidación → replay | Terminado y probado en laboratorio G03 | 3 escenarios, cero fallos/errores/skips; PostgreSQL real y transporte HTTP loopback, entrada MockMvc |
| Recuperación, concurrencia y conservación de incertidumbre | Terminado y probado con PostgreSQL efímero | EconomicLedgerIT: 75 casos, cero fallos/errores/skips en el gate completo |
| Autenticación y pertenencia de plataforma real | No demostrado por laboratorio | Fixtures existentes de integración; no JWT/sesiones reales de Identity/Courses |
| Servidor actual | Inspeccionado, sin cambios | 17:25:16 UTC, fix-280a939, JAR y V210 comprobados, OFF, health UP |
| Frontend administrativo en OFF | Preparado para ejecución humana, no aceptado todavía | Guía para Agostina; faltan URL, C/S1/S2/P confirmados y sesiones autorizadas |
| Montaje de bindings | Propuesta preparada, sin aplicar | Patch concreto validado sobre copia temporal de Compose; plantilla sin precios |
| ENFORCE compartido | No habilitado ni listo para aprobar | Catálogo vacío; requiere precios aplicables aprobados, bindings certificados, cohorte, corte, importe y ventana |
| Inferencia paga | No ejecutada | Requiere aprobación explícita de proveedor/modelos, costo máximo y alcance |
| B8, TRACKING, MANAGED, v2, multidomain del servidor | Excluidos y apagados | Sin cambios; el IT preexistente tiene otros casos multidominio, no habilita el servidor |

## Pruebas ejecutadas

1. `./mvnw.cmd -B -pl app -am test -Dtest=IndividualBudgetInvocationTest,IndividualBudgetSettingsTest,ProviderCostQuotesTest -Dsurefire.failIfNoSpecifiedTests=false`:
   **18 pruebas, 0 fallos, 0 errores, 0 skips**, BUILD SUCCESS.
2. `./labs/credits/run.ps1`: Maven test-compile + Failsafe, dos métodos (uno parametrizado):
   **3 escenarios, 0 fallos, 0 errores, 0 skips**, BUILD SUCCESS.
   Primer intento del runner se corrigió porque Failsafe rechazaba módulos sin el test seleccionado;
   la opción correcta es failsafe.failIfNoSpecifiedTests=false. El runner verifica reporte nuevo y
   exactamente tres escenarios ejecutados: no acepta un verde por no encontrar tests.
3. `git diff --check`: aprobado. `git apply --check labs/credits/server-prices.proposed.patch`: aprobado.
4. Gate final sobre el árbol de código final: `git diff --check`, `./mvnw.cmd -B clean compile`,
   `./mvnw.cmd -B verify` y `./mvnw.cmd -B jacoco:report`: todos aprobados, exit 0.
   Baseline Checkstyle/PMD comprobado antes de ejecutar. Verify terminó el 2026-11-03
   15:36:31 -03:00, duración aproximada 1 h 1 min. No se repitió ni recortó el gate completo.
   Se revisaron status, diff contra origin/develop, reportes y propuesta sin aplicar.

Resultados del reactor, sumados desde los XML de Surefire/Failsafe: **12161 casos declarados,
12112 ejecutados, 49 omitidos por las condiciones existentes, 0 fallos y 0 errores**.
No se introdujeron skips: incluyen tests históricos deshabilitados, corpus opt-in, promtool,
benchmark de overhead y dos tests de modelo ONNX real. Esas verificaciones omitidas no se
declaran probadas. Los escenarios financieros focalizados, EconomicLedgerIT y TutorEconomicBudgetIT
tienen cero skips.

JaCoCo agregado de app: instrucciones **96.414%**, líneas **96.090%**, ramas **85.935%**,
métodos **96.615%**. Los umbrales configurados del repositorio se cumplieron; no se interpreta
la cobertura de líneas como cobertura de ramas. Checkstyle: cero infracciones; PMD: aprobado.
TutorEconomicBudgetIT completo pasó sus **18 escenarios** sin fallos, errores ni skips, no solo
los tres casos del runner focalizado. GatewayPhysicalAccountingIT: **33** aprobados y
GatewayEconomicUpgradeIT: **12** aprobados. La corrección y las fixtures siguen no mergeadas.

Dentro del gate ya finalizaron EconomicLedgerIT (75), CreditConsumptionControllerIT (12),
DelegatedBudgetPermissionIT (5) y GatewayIdentityRealHttpIT (18), todos sin fallos, errores ni skips.
La recuperación probada incluye carrera entre workers, liberación de HELD no expuesto,
conservación de incertidumbre EXPOSED, cierre de sobre vencido, evidencia tardía y ajuste por delta.
No implica una recuperación ejecutada sobre el servidor compartido.

Los logs y XML locales quedan bajo `informes/creditos-e2e/` (ignorado por Git). No se publican
logs completos porque los frameworks pueden emitir datos de test innecesarios. El reporte focalizado
se conservó antes del clean final; no se atribuye su cobertura parcial a la suite completa.

## Escenario financiero comprobado

Solo en la BD efímera del IT: ADMIN fija capacidad 12 USD de laboratorio; profesor asigna 100000
Créditos, recarga 1000 y repite la misma clave sin volver a sumar. Alumno observa 101000 exactos
y UNINITIALIZED. Se ejecuta Tutor por M1 con clasificador, embedding retrieval y respuesta contra
WireMock 127.0.0.1. Mientras demora la respuesta HTTP se comprueba reserva positiva en SQL y en
la proyección del alumno. Final: cargo neto 0.00050000 USD = 50.000 Créditos de test; reserva 0,
disponible 100950.000; tres intentos físicos, una inicialización y ninguna AUTO_INITIAL adicional.
Replay devuelve el mismo resultado sin nuevos intentos ni cargo. No es una tarifa productiva.

Precio ausente y referencia de snapshot distinta: 503 ai_pricing_unavailable, sin cuenta ni
asignación y sin request de inferencia. La corrección no elimina la revalidación al despachar ni
convierte una estimación en autorización. No se afirma que todos los fallos futuros de configuración
se detecten en el arranque. El recorrido multidominio conserva su selección basada en saldo.

No se agregó un carril runtime: fixtures, identidad simulada y WireMock existen exclusivamente
en src/test y no se empaquetan en prod. No se relajaron permisos, protección o conciliación
productivos. Esta prueba no demuestra Gateway, JWT reales, frontend, disponibilidad de Courses/
Identity ni un modelo externo. El arranque del test conserva infraestructura de test preexistente;
el intento de refresco JWKS al hostname de fixture falló y no fue una inferencia paga.

## Una sola lista de decisiones externas

1. Cursos/Identity: confirmar C exclusiva y S1/S2/P/Plectura/usuario ajeno, organización y permisos
   según el pedido ya redactado en la guía. Frontend: URL y sesiones propias para acompañar el E2E.
   No se enviaron mensajes a terceros ni se crearon usuarios/cohortes.
2. Para servidor con proveedor real: aprobar precio aplicable a la cuenta/modalidad y carga del
   catálogo por un mecanismo autorizado; no existe endpoint administrativo de escritura de precios
   en el código examinado. Si se desea uno nuevo o migración, requiere autorización específica de
   contratos/migraciones según AGENTS, no se agrega por inferencia.
3. Aprobar certificación BYTE_BPE/payload/output y evidencia de cada deployment/credencial/candidato,
   importe inicial respaldado, corte/referencia y presupuesto máximo de una eventual prueba paga.
4. Solo entonces aprobar diff final de servidor y ventana, incluyendo efecto global de observación,
   recuperación y recreación. El patch de import no autoriza habilitación ni cambio de imagen.

La opción hoy ejecutable sin costo externo es el laboratorio incluido; la opción real no se
declara lista mientras falten estas evidencias. Las guías contienen los comandos, preflight y
rollback sin SQL de escritura ni secretos.

## Artefactos

- [Guía para Agostina](../06-operacion-calidad-y-pruebas/creditos-e2e-operativo.md).
- [Laboratorio y límites](../../labs/credits/README.md), [runner](../../labs/credits/run.ps1).
- [Diff propuesto sin aplicar](../../labs/credits/server-prices.proposed.patch).
- [Plantilla de bindings incompleta](../../labs/credits/economy-prices.template.yaml).
