# G03 — Cierre de inconsistencias económicas, Créditos y keys

## Base y alcance

- Repositorio: `2026-P4-BE/tpi-llm`; destino de revisión: `develop`.
- Base y HEAD inicial: `6df79eed075c8dcbf9fd190eb06d1dc64b518c28`, tras `git fetch --all --prune`.
- Rama: `fix/g03-cierre-economico-creditos-keys`, en un worktree nuevo y aislado.
- Se revisaron las integraciones recientes #343 (atribución de credenciales del sistema),
  #340 (bolsa y recarga masiva), #338 (consumo sin fondos declarados), #336 (roster),
  #334 (máximos escribibles), #332 (comandos de Créditos), #317 (evidencia física)
  y #316 (usos de keys personales). Los tres defectos del pedido seguían presentes.
- Se preservan los cambios integrados; no se vuelve a implementar la atribución
  corregida por #343 ni los comandos de recarga existentes.

## Reproducciones y correcciones

| Bloque | Reproducción antes de corregir | Resultado buscado y cambio |
|---|---|---|
| A | `ModelInvocationPersonalTutorTest.anUncertainPersonalDispatchNeverInvokesTheSystemKey`: tres fallos, para TIMEOUT, TRANSPORT_FAILURE y UNKNOWN; el sistema era invocado | Tutor propaga incertidumbre posterior al despacho. La observación interna conserva evidencia de preparación para permitir fallback seguro. No cambia la política general del sistema |
| B | `CourseBudgetServiceTest.physicalSpendWithoutStudentChargesNeverRaisesTheAllocationFloor`: dos errores por mínimo físico indebido; `recordedFinancialCommitmentsRemainTheFloorWithNewAdmissionsAndProtectionOff`: un fallo por permitir reducción bajo compromiso real | El comando absoluto usa obligaciones canónicas registradas, incluso con nuevas admisiones apagadas; el costo físico conserva su lectura informativa |
| C | `AiCallLogIT.restartExcludesPersonalAndLocalCallsWithoutDeletingPhysicalEvidence`: PostgreSQL reconstruía TUTOR con dos llamadas y USD 9,10, frente a una llamada y USD 0,10 antes del reinicio | La consulta de restauración excluye USER, dueño identificado y ONNX local. Conserva filas físicas, éxitos/costos incluidos y ventana UTC |

No se descartó ninguno de los tres hallazgos. La protección de obligaciones registradas
con admisiones apagadas es parte de B. La exclusión de ONNX local corrige la misma
divergencia de reconstrucción de C, sin cambiar sus topes.

Commits locales de código y regresiones: A `920a8e097d4af7c6c45be6b0c40dba21b6282cbf`,
B `b2fc86435e8b2466dd450dbfe0fc783f8d11d688`,
C `7685d359fe4ac1cd460a4cc958d2707b27f50ab3`. La documentación se entrega en un
commit posterior de la misma rama, para una única revisión contra `develop`.

La secuencia de reproducción usó exclusivamente selecciones focalizadas de Surefire
(`-pl app -am test`, `-Dtest=...`, `-Dsurefire.failIfNoSpecifiedTests=false`).
Los logs red/green permanecen como evidencia local fuera del checkout, sin versionar
salidas de aplicaciones, secretos ni reportes generados.

## Validación focalizada

La selección posterior a A/B/C ejecutó **142 pruebas, cero fallos, cero errores y cero
omisiones**, antes del gate integral:

```powershell
.\mvnw.cmd -B -pl app -am test '-Dtest=ModelInvocationPersonalTutorTest,PersonalKeyAttemptTest,CourseBudgetServiceTest,AiCallLogIT,CourseBudgetControllerIT,TutorEconomicBudgetIT,GatewayPhysicalAccountingIT,GatewayBudgetRestoreTest,TutorEconomicGateTest,InstitutionalCostScopeTest' '-Dsurefire.failIfNoSpecifiedTests=false'
```

Se agregaron después dos casos, incluidos en el gate integral: aislamiento concurrente
entre preparación y despacho personal incierto, y reconstrucción de filas legacy con
dueño conocido frente a uso sin atribución y fuera de la ventana UTC.

| Frontera | Evidencia específica |
|---|---|
| Personal exitosa, omitida, rechazada, cuota y fallo previo seguro | `ModelInvocationPersonalTutorTest`, `PersonalKeyAttemptTest` |
| Timeout personal, replay y auxiliares del sistema | `TutorEconomicBudgetIT.personalTimeoutKeepsPhysicalEvidenceAndOnlySettlesSystemAuxiliariesAcrossReplay` |
| Fallback permitido o bloqueado por presupuesto | `TutorEconomicBudgetIT.personalFailureOnlyAuthorizesTheSystemFallbackIfTheCanonicalAccountCanAffordIt` |
| Trazas, precios parciales, respuesta tardía, reservas y no duplicación | `GatewayPhysicalAccountingIT`, `EconomicLedgerIT` |
| Estadística USER/institucional sin débito | `CourseBudgetControllerIT.personalAndInstitutionalPhysicalSpendAllowsReductionWithoutChangingTheFinancialBalance` |
| Deuda tardía y recarga incremental | `CourseBudgetControllerIT.lateFinancialDebtProtectsTheAbsoluteFloorAndAnIncrementalTopUpCoversIt` |
| Histórico, reservas activas y lock compartido | `EconomicLedgerIT.logicalFloorsUseTheCanonicalLedgerAndNeverMultiplyHistoricalDebits`, `administrativeReductionAndReservationSerializeOnTheSameCourseLock` |
| Asignación absoluta, recargas individuales/masivas, replay y concurrencia PostgreSQL | `CourseBudgetControllerIT` |
| Restauración repetida, USER/COURSE/GLOBAL, dueño legacy, fallos con/sin costo y medianoche UTC | `AiCallLogIT`, `GatewayBudgetRestoreTest` |
| OFF/OBSERVE/ENFORCE y capacidad institucional explícita | `IndividualBudgetSettingsTest`, `IndividualBudgetInvocationTest`, `CreditResponseMapperTest`, `InstitutionalCostScopeTest`, integraciones económicas |

Los escenarios HTTP usan MockMvc/WireMock y cuentas sintéticas. Los tests de persistencia
usan PostgreSQL efímero de Testcontainers. No se realizaron llamadas a proveedores pagos;
los grabadores opt-in de proveedores no estaban habilitados en el entorno.

## Gate definitivo

Baseline de calidad comprobado: ambos XML de `.code_quality` y plugins Checkstyle/PMD
versionados. Umbrales, supresiones, reglas y configuración de tests intactos.

La compilación limpia pasó. La primera ejecución integral completó en `app` 8.998
pruebas unitarias y 1.785 de integración, sin fallos ni errores (10 y 2 omisiones
opcionales, respectivamente). Se detuvo después en Checkstyle por tres nombres de
parámetros que ocultaban componentes del record interno. Se corrigieron los nombres.
El preflight detectó también un comentario demasiado largo para PMD; se dividió.
No se alteraron reglas, supresiones ni pruebas para resolver estos errores de estilo.

El comando `clean compile checkstyle:check pmd:check` pasó después de ambas correcciones
en los diez módulos. La segunda ejecución de `clean verify -Dintegration=true` pasó
sobre ese código definitivo, en 30:12 minutos, con los diez módulos en SUCCESS.

| Control final desde la raíz | Resultado |
|---|---|
| `git diff --check` | OK |
| `.\mvnw.cmd -B clean compile checkstyle:check pmd:check` | BUILD SUCCESS; incluye compilación limpia y preflight completo de calidad |
| `.\mvnw.cmd -B clean verify '-Dintegration=true'` | BUILD SUCCESS; tests, Checkstyle, PMD y cobertura sin alterar configuración |
| `.\mvnw.cmd -B jacoco:report` | BUILD SUCCESS |
| `.\mvnw.cmd -B -pl app jacoco:check@check` | BUILD SUCCESS; todos los umbrales satisfechos |
| `.\mvnw.cmd -B compile javadoc:javadoc` | BUILD SUCCESS; Javadoc de los diez módulos usando el SPI del reactor |

JaCoCo de `app`: **246.316 instrucciones cubiertas de 256.380 (96,0746%)**.
Dominio raíz: **92,5351%** (mínimo 90%); dominio RAG: **98,6955%** (mínimo 97%).

La ejecución definitiva del reactor descubrió **10.910 tests**, con **cero fallos,
cero errores y 14 omisiones**: 8.998 unitarios + 1.785 integraciones en `app`,
41 en fake, 17 en ONNX, 6 en OpenAI compatible, 40 en fake-gateway y 23 en fixtures.
Los totales de tests incluyen las omisiones, como los reportes Surefire/Failsafe.

Omisiones existentes, sin agregar exclusiones: 2 de modelo ONNX real y 2 de calibración
RAG por falta de `LLM_ONNX_LOCAL_MODEL_PATH`; 1 de promtool porque el bash del test no
encuentra promtool ni Docker; 5 gates/reportes de moderación sin respuestas grabadas;
2 grabadores de moderación, 1 generador de replay y 1 grabador de abiertas sin opt-in.
No se ejecutaron grabaciones pagas para completar esos casos. Ninguna prueba de las
cinco clases modificadas fue omitida.

La invocación aislada `javadoc:javadoc` encontró en el classpath local una versión
anterior de `provider-spi` sin `ResponseFormat`/`FinishReason`. Se resolvió ejecutando
`compile javadoc:javadoc` en el reactor actual, sin instalar artefactos ni modificar
dependencias, configuración o fuentes. Esa segunda ejecución pasó en 02:02 minutos.

La primera ejecución atravesó un salto de reloj de unas 6 h 40 min registrado por
Hikari, compatible con suspensión del equipo; Maven continuó al reanudar. Su fallo
final fue de Checkstyle, no un fallo de tests atribuible a esa interrupción.

## Compatibilidad y límites conservados

- USD sigue siendo autoridad; `CREDITS_V1` conserva 100.000 Créditos por USD.
- No hay nueva wallet, financiación por key ni capacidad compartida garantizada.
- No se modifican OpenAPI/AsyncAPI, DTO públicos, endpoints, errores, permisos,
  contratos Kafka, dependencias, migraciones ni configuración de producción.
- Las estadísticas físicas y el `minimum_usd` de lecturas USD anteriores conservan
  compatibilidad informativa; no constituyen el piso financiero del comando.
- `CourseBudgetGate` conserva su consulta física, alcance institucional parcial y
  comportamiento ante indisponibilidad. El presupuesto de cohorte no se convierte
  en tope universal de IA. No se añade presupuesto institucional.
- Uso/precio desconocido y registros sin atribución no se convierten en costo cero
  ni en cargos estudiantiles inventados. No se reconstruye historia financiera
  consolidada por actividad a partir de tokens.
- No se certifican flags, versión desplegada, capacidad comercial del proveedor ni
  comportamiento del servidor de producción. ENFORCE se usa solo en tests sintéticos.
- Taiga, consultado solo en lectura el 2026-10-27: épica #170 «G03 — AI Gateway»
  (id 367417), estado **In progress**, versión 26 y 43 US según el resumen de la épica.
  Se consultaron los catálogos vigentes de estados y las relaciones; no se realizaron
  transiciones ni comentarios. Este cierre local aún no tiene PR mergeada.
- No hay push, PR remota, merge ni despliegue automático.
- La plantilla de PR exige una issue relacionada: su vínculo debe aportarlo una
  persona si corresponde; no se inventa ni crea una issue en este cierre.

## Archivos de la entrega

Rutas Java relativas a `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/`:

- `application/service/PersonalTutorAttempt.java`.
- `application/service/gateway/GatewayExecutor.java`.
- `application/service/gateway/TutorGatewayExecution.java`.
- `application/service/CourseBudgetService.java`.
- `application/service/gateway/economy/LogicalBalanceGuard.java`.
- `adapter/out/persistence/AiCallLogRepository.java`.

Rutas de pruebas relativas a `app/src/test/java/ar/edu/utn/frc/tup/piv/llm/`:

- `application/service/ModelInvocationPersonalTutorTest.java`.
- `application/service/CourseBudgetServiceTest.java`.
- `it/TutorEconomicBudgetIT.java`.
- `it/CourseBudgetControllerIT.java`.
- `it/AiCallLogIT.java`.

Documentación: los cuatro documentos enlazados a continuación y este registro.

Documentación vigente: [fronteras y matriz de pagadores](../02-arquitectura-y-plataforma/fronteras-economicas-creditos-y-api-keys.md),
[Gateway y ledger](../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md),
[keys](../02-arquitectura-y-plataforma/14-api-keys-vault-y-modelos-por-curso.md)
y [handoff frontend de Créditos](../contracts/equipos/creditos-estudiantes.md).
