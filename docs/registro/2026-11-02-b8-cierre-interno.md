# B8 — Incremento de cierre interno G03

2026-11-02. Estado de integración externa: **PROPUESTO / NO APROBADO / DESHABILITADO**.
No es evidencia E2E, de pagos reales ni de despliegue. Accounting es fake solo en tests.

Responsable del incremento: G03. Fuente de autorización: pedido explícito de cierre interno B8
del usuario (paquete de exactamente una unidad, migración aditiva mínima, preservación de reservas,
recuperación B7 y no habilitación). Adjuntos de contexto: contrato `b8-candidate-1` y respuesta
de Mercado del 2026-11-02, esta última sobre una iteración anterior. Sus propuestas e instrucciones
históricas no reemplazan la autorización del usuario ni aprueban contratos de Accounting/Identity.

## Base e aislamiento

Fetch inicial: `origin/develop = 6a8bd7ffc`, merge de PR #386, contiene `b1d19cb62`.
La implementación B8 anterior está integrada; no se reutiliza su rama ni se reabre la PR.
Incremento: `feature/g03-b8-cierre-interno`, worktree
`<worktree-b8-closure>`, creado desde ese origin/develop.
El checkout principal y su trabajo sin seguimiento, las ramas de otras personas, AGENTS.md,
CLAUDE.md, reglas de calidad, secretos y bases persistentes quedan fuera de este incremento.
No se ejecutan push, PR, merge ni despliegue.

## Qué cambia y qué se conserva

B8 ya tenía siete rutas, reservas durables/idempotentes, aislamiento por tenant/servicio,
cierre monótono, evidencia monetaria estricta y controles apagados por defecto. B7 ya tenía
reactivación, sustitución institucional, protección de derechos y reconciliación del ledger.

Se agrega `MarketCapacityPort.bindPackage(PackageBinding)` para el actor humano G03 autorizado
con evidencia, clave y versión, sobre el mismo cupo aprovisionado por `configureCap`. No hay
endpoint humano nuevo ni ruta comercial para crear capacidad. `JdbcMarketCapacity` registra
`market.cap.package` y verifica igualdad al reservar una orden DIRECT nueva, bajo el lock de
cohorte compartido con cierre/binding. Se usa la conversión exacta CREDITS_V1 existente.

`JdbcMarketChannel.packageCredits` es solo lectura; `MarketCreditChannelService.link` comprueba
igualdad y devuelve el valor durable. Se comprueba la identidad de oferta también al hacer replay.
La frontera B8 exige offer_id decimal positivo canónico dentro de Long. `WholeCreditsDeserializer`
rechaza números fraccionarios, exponentes y strings antes de cualquier truncamiento Jackson.
No se toca el dominio, las APIs de otras parejas, el ledger ni los contratos estables publicados.

## Inventario de migración y despliegue compatible

| Elemento | Decisión |
|---|---|
| Cadena comprobada al iniciar | V209 era la última versión del checkout integrado; develop incorporó luego V210 para RAG |
| Nueva migración autorizada | `V211__credit_market_fixed_package.sql` tras integrar develop |
| Columna | `llm.credit_market_caps.package_credits BIGINT NULL`, sin DEFAULT/backfill |
| Rango | Entero > 0, múltiplo de 10, hasta 9999999999990 (NUMERIC(12,4) y CREDITS_V1 sin pérdida) |
| Inmutabilidad | Trigger impide cambiar/quitar definición y mover organización/cohorte/oferta/tipo una vez definida |
| Primera definición | Comando G03 sobre DIRECT OPEN y versión vigente; incrementa versión del cupo |
| Replay igual | Mismo comando retorna ID durable; misma definición con otra clave no modifica el cupo |
| Intento de cambio | Conflicto tipado y rollback completo del journal; ningún cambio de fondos |
| Cap histórico NULL | No autoriza órdenes nuevas; link y reserva devuelven package_not_configured |
| Órdenes preexistentes | Conservan amount_usd/credits_quantity; replay, entrega y cancelación no exigen paquete retroactivo |
| Cap histórico con reservas al definir | G03 elige explícitamente tamaño para ventas futuras, no reinterpreta esas reservas |
| CLOSING/CLOSED sin definición | No se instala una primera definición; resolver compromisos/cierre sin reabrir |
| Oferta con otro ID | Nueva identidad comercial, sin transferencia automática de cupo |
| Ledger/migraciones anteriores | Sin modificación ni reenumeración |

Orden de despliegue futuro: migrar antes de ejecutar el código nuevo, mantener flags apagados,
inventariar caps y compromisos, aprobar definiciones por G03, ratificar contratos/permisos y probar
conjuntamente antes de habilitar. La prueba V209→V211 verifica una reserva previa de 7000, aplica
V210 (RAG) y V211 (paquete) y luego Flyway otra vez sin migraciones pendientes. No se ejecutó la
migración en bases persistentes.
Una vuelta al binario anterior perdería el control aplicativo de paquete aunque la columna/trigger
permanezcan: mantener B8 apagado durante cualquier rollback; no quitar la migración ni backfillear
paquetes por inferencia desde órdenes.

## Recuperación y acuerdos externos

El [runbook](../06-operacion-calidad-y-pruebas/runbook-b8-recuperacion.md) usa las operaciones B7
existentes para reactivar/sustituir, resolver orden por evidencia monetaria y repetir cierre.
Sin recuperación ni compensación ratificada puede persistir CLOSING/RESERVED indefinidamente.
No hay poder LLM para devolver monedas ni timeout que borre derechos.

El candidato pasa a `b8-candidate-2`, con OpenAPI separado, por la nueva igualdad exacta y formato
de oferta. La [devolución a Mercado](../contracts/equipos/mercado-b8-devolucion-candidate-2.md)
incluye matriz confirmado/implementado/pendiente y propuesta de evidencia suficiente para Accounting.
La respuesta monetaria actual comunicada por Mercado carece de vínculos: no se implementa adapter
productivo ni se aceptan hold_id/paid=true como débito. Monedas ≠ Créditos IA ≠ USD.

## Rendimiento

[Resultados, límites y planes reproducibles](evidencia-b8-rendimiento/README.md).
PostgreSQL 16.15 efímero: 2500 y 10000 alumnos, hasta 1.6 millones de postings. Consulta exacta
del adaptador: 71 bloques en ambos tamaños; agregado global materializado crece con el ledger.
No se cambia SQL/índices por intuición ni se promete SLA. El benchmark queda fuera del verify.

## Validación de este incremento

La evidencia de esta sección corresponde al árbol anterior a la integración con `develop`.
La actualización de rama del 2026-11-03 se registra al final, con su propio gate.

Identidad del contenido probado (código, tests, SQL, contrato candidato y benchmark staged):
`git write-tree = ed2fdb75cfa0d9706a49759b311086fbf310389a`. El HEAD de partida era
`6a8bd7ffc3e964aeeb8bc760ec2bcbe97066e71a`; el commit local se creó después del gate. Tras el gate solo se
completó esta sección de informe. El diff respecto al árbol probado debe limitarse a este Markdown.

| Control ejecutado desde la raíz | Resultado |
|---|---|
| Baseline de calidad | `.code_quality/checkstyle_rules.xml`, `pmd_rules.xml` y plugins en `pom.xml` presentes |
| `git diff --check`, `git diff --cached --check` | 0 errores |
| `./mvnw.cmd clean compile` | 11 módulos, BUILD SUCCESS |
| `./mvnw.cmd verify '-Dintegration=true'` | 11 módulos, BUILD SUCCESS; Checkstyle 0; PMD 0; JaCoCo check pasa |
| `./mvnw.cmd jacoco:report` | BUILD SUCCESS |
| Reportes XML Surefire/Failsafe | 12.119 pruebas; 0 fallos; 0 errores; 15 skips (Surefire 10.082/12; Failsafe 2.037/3) |
| JaCoCo instrucciones | Global 283.911/294.506 = 96,402%; `domain` 1.238/1.344 = 92,113%; `domain/rag` 9.459/9.617 = 98,357% |

Las pruebas focalizadas ejecutadas antes del gate incluyen `CreditMarketChannelIT` (30/30),
`CreditProvenanceIT` (66/66), `MarketCreditChannelControllerTest` (8/8),
`MarketCreditChannelServiceTest` (7/7), `VerifiedMarketPurchaseEvidenceTest` (8/8) y
`ContractCoherenceTest` (3/3). `GatewayEconomicUpgradeIT` pasó 12/12 sobre baselines históricos
tanto focalizada como dentro del gate. Todas las cifras del cuadro proceden de la ejecución
final después de corregir la expectativa V210 y los Javadocs/constructor requeridos por los
controles; la primera corrida fallida no se usa como evidencia de cierre.

Los 3 skips Failsafe son el benchmark opcional de overhead y dos calibraciones que requieren el
modelo ONNX local. Los 12 skips Surefire corresponden a corpus/calibración o grabación opcional,
modelo ONNX local y reglas Promtool. Las variables de grabación de proveedores reales se quitaron
solo del proceso de Maven; `LLM_REAL_PROVIDER_SMOKE=false` y `MODERATION_REPLAY_GENERATE=false`.
No hubo pruebas saltadas de B8, B7, la migración de paquete (antes V210; actualmente V211) ni contratos. Ninguna regla, supresión,
exclusión ni umbral se modificó; no se ejecutó Maven en paralelo.

## Inventario exacto de archivos

Inventario histórico del incremento; la migración se muestra con su nombre vigente V211 (antes V210).
Estado antes del commit: 31 archivos staged, ninguno unstaged ni untracked en este worktree.
Tras el commit, `git status` queda limpio.

```text
M	app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/market/MarketChannelDtos.java
M	app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/market/MarketCreditChannelController.java
A	app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/market/WholeCreditsDeserializer.java
M	app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/out/persistence/economy/credits/JdbcMarketCapacity.java
M	app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/out/persistence/economy/credits/JdbcMarketChannel.java
M	app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/port/out/MarketCapacityPort.java
M	app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/port/out/MarketChannelPort.java
M	app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/credits/market/MarketChannelCommands.java
M	app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/credits/market/MarketChannelException.java
M	app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/credits/market/MarketCreditChannelService.java
A	app/src/main/resources/db/migration/V211__credit_market_fixed_package.sql
M	app/src/test/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/market/MarketCreditChannelControllerTest.java
M	app/src/test/java/ar/edu/utn/frc/tup/piv/llm/adapter/out/market/VerifiedMarketPurchaseEvidenceTest.java
M	app/src/test/java/ar/edu/utn/frc/tup/piv/llm/application/service/credits/market/MarketCreditChannelServiceTest.java
M	app/src/test/java/ar/edu/utn/frc/tup/piv/llm/it/CreditMarketChannelIT.java
M	app/src/test/java/ar/edu/utn/frc/tup/piv/llm/it/CreditProvenanceIT.java
M	app/src/test/java/ar/edu/utn/frc/tup/piv/llm/it/GatewayEconomicUpgradeIT.java
A	docs/06-operacion-calidad-y-pruebas/runbook-b8-recuperacion.md
M	docs/contracts/equipos/mercado-b8-credit-market.candidate.openapi.json
M	docs/contracts/equipos/mercado-b8-creditos-ia-contrato-candidato.md
A	docs/contracts/equipos/mercado-b8-devolucion-candidate-2.md
A	docs/registro/2026-11-02-b8-cierre-interno.md
M	docs/registro/README.md
A	docs/registro/evidencia-b8-rendimiento/10-buyer-order-1.json
A	docs/registro/evidencia-b8-rendimiento/10-global-1.json
A	docs/registro/evidencia-b8-rendimiento/40-buyer-order-1.json
A	docs/registro/evidencia-b8-rendimiento/40-global-1.json
A	docs/registro/evidencia-b8-rendimiento/README.md
A	docs/registro/evidencia-b8-rendimiento/queries.sql
A	docs/registro/evidencia-b8-rendimiento/summary.json
A	scripts/benchmark-b8-order.cjs
```

## Integración con develop — 2026-11-03

`origin/develop` avanzó de `6a8bd7ffc` a `95da31e0a`. Su migración
`V210__rag_job_uploaded_by.sql` conserva nombre y contenido. La migración B8, aún no aplicada
a ninguna base persistente por este incremento, pasa sin cambio de SQL a
`V211__credit_market_fixed_package.sql`. Desde V209, Flyway ejecuta primero V210 (RAG) y luego
V211 (paquete); un segundo `migrate()` no tiene pendientes. Se ajustaron las expectativas explícitas
de `GatewayEconomicUpgradeIT` y el test histórico de B8 para esas dos migraciones.

El merge conserva el contrato candidato 2 y la confirmación más reciente de Mercado sobre nombres
de scopes candidatos; Identity/Gateway aún debe darlos de alta y los defaults siguen vacíos. Las
otras correcciones de `develop` (RAG, calibración, plataforma) se incorporan sin reinterpretarlas
como parte de la funcionalidad B8. La prueba focalizada desde `clean` pasó:
`MarketChannelConfigurationTest` 6/6, `MarketCreditChannelControllerTest` 8/8,
`ContractCoherenceTest` 3/3, `CreditMarketChannelIT` 30/30 y `GatewayEconomicUpgradeIT` 12/12.

Gate del árbol combinado probado `git write-tree = 04e05a4df0d879dbc3b89bdd711b1f0499beac19`:

| Control | Resultado |
|---|---|
| `git diff --check` y `git diff --cached --check` | Sin errores |
| `./mvnw.cmd clean compile` | BUILD SUCCESS, 11 módulos |
| `./mvnw.cmd verify '-Dintegration=true'` | BUILD SUCCESS, 11 módulos; Checkstyle 0; PMD 0; control JaCoCo superado |
| `./mvnw.cmd jacoco:report` | BUILD SUCCESS |
| XML Surefire + Failsafe | 12.163 pruebas, 0 fallos, 0 errores, 15 skips opcionales (10.120/12 + 2.043/3) |
| Cobertura de instrucciones | Global 284.179/294.759 = 96,411%; `domain` 1.238/1.344 = 92,113%; `domain/rag` 9.469/9.627 = 98,359% |

Los skips corresponden a calibraciones/corpus, modelo ONNX local y grabación opcional de proveedores;
ninguno afecta B8, B7, Flyway ni contratos. Después del gate solo se completó este párrafo de
documentación; código, tests, migraciones y contrato candidato conservan el árbol probado.
