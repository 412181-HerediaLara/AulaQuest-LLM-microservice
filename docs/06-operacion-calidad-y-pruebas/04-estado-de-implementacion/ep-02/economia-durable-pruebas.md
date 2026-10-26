# Economía durable — matriz y evidencia de validación

## Créditos CREDITS_V1 y consumos docentes — PASS (2026-10-23)

Rama: `feature/s03/llm-s03-creditos-estudiantes`. Base final:
**`d4e4f192e69032cea06b6c55cd38b2885e1775fd`**, incluida la PR #285 de moderación,
que se integró sin conflictos ni archivos compartidos con este incremento.
OpenAPI principal 4.14.0; Flyway V180. No se agregaron migraciones, dependencias,
wallets, tarifas, flags de activación ni comandos económicos.

HEAD de código, tests y contratos validado:
**`479f96d1d8558a0d60ec6a8cded734cccf2d3fa0`**.
El commit posterior solo registra esta evidencia Markdown; no se atribuye otra
ejecución Maven a ese commit ni se altera el código validado.

### Gate definitivo

Se comprobaron previamente los XML versionados de Checkstyle/PMD y ambos plugins
en el POM. Todos los comandos se ejecutaron desde la raíz del worktree aislado,
sin Maven concurrente ni cambios de reglas, supresiones, exclusiones o umbrales.

| Control | Resultado | Log fuera del repositorio |
|---|---|---|
| `git diff --check` | PASS, antes del gate y al registrar evidencia | credits-final5-diff.log |
| `.\mvnw.cmd -B clean compile` | BUILD SUCCESS, 29,859 s | credits-final5-compile.log |
| `.\mvnw.cmd -B clean verify '-Dintegration=true'` | BUILD SUCCESS, 24 min 42 s, reactor completo | credits-final5-verify.log |
| Checkstyle / PMD mediante verify | PASS, sin infracciones | credits-final5-verify.log |
| `.\mvnw.cmd -B jacoco:report` | BUILD SUCCESS, 9,011 s | credits-final5-jacoco.log |
| `.\mvnw.cmd -B -pl app jacoco:check@check` | All coverage checks have been met, 3,484 s | credits-final5-coverage.log |

Logs locales de esta sesión:
`C:/Users/frant/AppData/Local/Temp/g03-credits-c41c515290184201baf31c886d3b9a65/`.
Los resultados siguientes proceden de 1.209 XML Surefire/Failsafe del gate definitivo,
no de sumar ejecuciones focalizadas superpuestas.

| Ámbito | Reportadas | Fallos | Errores | Omitidas |
|---|---:|---:|---:|---:|
| Unitarias, reactor | 7991 | 0 | 0 | 11 |
| Integración, reactor | 1621 | 0 | 0 | 3 |
| Unitarias, app | 7869 | 0 | 0 | 9 |
| Integración, app | 1595 | 0 | 0 | 3 |

**9612 reportadas; 9598 ejecutadas satisfactoriamente y 14 omitidas.**
Proveedores: 59 unitarias, dos omitidas por modelo ONNX real ausente.
Laboratorios Java: 63 unitarias y 26 IT, sin omisiones.
PostgreSQL/Testcontainers, Kafka de prueba, esquema limpio y upgrades se ejecutaron.
Esto no certifica una E2E desplegada ni llamadas a proveedores comerciales reales.

| JaCoCo app | Cubiertas | Sin cubrir | Porcentaje |
|---|---:|---:|---:|
| Instrucciones | 225036 | 9151 | 96,0924 % |
| Líneas | 42625 | 1831 | 95,8813 % |
| Ramas | 14717 | 2452 | 85,7184 % |

Se cumplieron el piso global del 90 % de instrucciones y las reglas específicas
versionadas. Dominio RAG: 99,4891 % de instrucciones, superior al 97 % requerido.
Paquetes nuevos: modelo de lectura 100 %, JDBC de créditos 97,2987 %,
DTO/mapeo de créditos 91,3519 %. No se presenta el porcentaje de ramas como un 90 %.

### Escenarios acreditados

- Política y matemática: conversión exacta, FLOOR negativo, DOWN, CEILING,
  fracciones, grandes cantidades y agregación antes del redondeo.
- Mismo saldo canónico para STUDENT/PROFESSOR/ADMIN; STUDENT sin USD ni datos ADMIN.
- Profesor con lectura y sin escritura, cohorte ajena rechazada, alumno seleccionado
  confirmado por Courses y candidatos con consumo aunque no tengan asignación.
- GLOBAL/COURSE/USER y todos los dominios registrados en las nuevas estadísticas;
  costo institucional físico separado del cargo estudiantil.
- Historial y reservas diferenciados; estados acreditables sin inventar liberaciones;
  ajustes con ambos signos, deuda excepcional, refinamiento y ausencia de doble cargo.
- Lecturas concurrentes con escrituras, cursores acotados y filtros aplicados antes
  de agregar; GET sin crear cuenta, crédito, reserva ni cargo.
- Ausencia de uso/precio conserva null y cobertura; snapshots históricos no se
  reemplazan por precios actuales; FIXED no se reparte ficticiamente por intento.
- Auditoría administrativa/docente obligatoria: un fallo impide devolver datos.

Suites definitivas sin fallos, errores ni omisiones:
CreditConsumptionControllerIT (11), EconomicLedgerIT (58),
GatewayBudgetConcurrencyIT (11), GatewayEconomicUpgradeIT (10),
GatewayPhysicalAccountingIT (33), TutorEconomicBudgetIT (14),
CourseConsumptionIT (8), TeacherModelChainHttpRegressionIT (16),
TeacherModelChainIT (1), AllEndpointsRequireIdentityIT (5).
El guard HTTP global también aprobó sin infracciones.

Selecciones focalizadas: 25 unitarias/de contratos, 69 IT de créditos/ledger y,
separadamente, cinco IT del inventario de identidad. Son selecciones superpuestas,
no pruebas adicionales a los totales del reactor.
El inventario pasó de 304 a 314 por las diez rutas nuevas; su tolerancia continúa
siendo tres y se agregó una aserción de presencia de esas diez rutas.
El contexto descubre 312 operaciones, diferencia -2; no se amplió ninguna exención pública.

### Omisiones existentes y trazabilidad de intentos

Las 14 omisiones no se introdujeron en esta rama:
dos unitarias ONNX y dos IT RAG necesitan LLM_ONNX_LOCAL_MODEL_PATH;
el recorder de moderación necesita claves reales (dos casos), el generador de replay
es opt-in (uno), y los gates/reportes de corpus no tienen respuestas grabadas (cinco).
RagAlertsPromtoolTest omite por el entorno Bash sin Promtool/Docker visible, no porque
los IT PostgreSQL/Kafka no se hayan ejecutado. El favorito de VersionedSkillRepositoryIT
continúa deshabilitado por la FK histórica de V104. No se corrigió ese trabajo ajeno.

El primer gate se interrumpió para completar reservation.state.
El segundo detectó el guard que prohíbe JsonNaming: se sustituyó por JsonProperty
explícito, sin cambiar el JSON ni el test.
El tercero detectó el inventario de identidad desactualizado; se actualizó el listado
y se fortaleció su comprobación, sin modificar tolerancias.
El cuarto aprobó sobre d1ce71b21 (7972 unitarias, 1620 IT, instrucciones 96,0893 %).
Después avanzó develop con #285: el quinto, registrado arriba, es el definitivo
sobre el estado integrado. No se mezclan sus cantidades o HEAD.

### Entrega y límites

[Contrato técnico](../../../contracts/equipos/creditos-estudiantes.md),
[handoff frontend](../../../contracts/equipos/handoff-integracion-creditos.md)
y [decisión / propuestas Taiga](../../../registro/2026-10-23-creditos-estudiantiles.md).
Los ejemplos JSON completos están versionados en docs/contracts/examples/creditos.

Sin push, merge de PR en GitHub, despliegue, activación de enforcement ni escrituras
Taiga. La única integración Git fue local y conservó los commits publicados de develop.
Quedan para coordinación: revisión humana y publicación, pantallas frontend,
aceptación contractual, SHA desplegado, Gateway/Courses reales y E2E.
La historia incompleta no permite inventar liberaciones, saldos históricos por página
o dominios financieros sin vínculo; las proyecciones exponen esas limitaciones.


## PR #278 reconciliada — OpenAPI 4.13.1 — PASS (2026-10-23)

Base final consultada: `c3ccc049b5941471693e3a4a7b775b7f3bd2d56e`, con #274,
#277, #281, #282 y #276 integradas. Flyway llega a V180: todas esas migraciones
provienen de develop, sin SQL nuevo ni histórico modificado por esta corrección.

HEAD de código, tests, contratos y configuración validado:
**`73fa301bc022745761d1dd095b0210ba9cff1460`**. El commit posterior de evidencia
solo modifica este documento. No se atribuye una ejecución Maven nueva a ese commit.

Se preservaron Authoring, NUMERIC/CLOZE y el agente en chat/foros. Los conflictos
reales fueron versión y changelog de OpenAPI: 4.13.1 conserva los tres incrementos
y la aclaración de RAG. El runbook advierte que el fallback personal puede devolver
429 después de consumo auxiliar y explica el gasto institucional sin debitar al alumno.
No se cambiaron permisos, precios, umbrales, dependencias, flags ni instrucciones.

| Control desde la raíz | Resultado | Log fuera del repositorio |
|---|---|---|
| `git diff --check` | PASS, antes y después del gate | Comprobación local |
| `.\mvnw.cmd -B clean compile` | BUILD SUCCESS, 41,415 s | pr278-final3-compile.log |
| `.\mvnw.cmd -B clean verify '-Dintegration=true'` | BUILD SUCCESS, 28 min 35 s; reactor completo | pr278-final3-verify.log |
| Checkstyle / PMD mediante verify | PASS, sin violaciones | pr278-final3-verify.log |
| `.\mvnw.cmd -B jacoco:report` | BUILD SUCCESS, 13,878 s | pr278-final3-jacoco.log |
| `.\mvnw.cmd -B -pl app jacoco:check@check` | All coverage checks have been met, 5,056 s | pr278-final3-coverage.log |

Totales de XML Surefire/Failsafe: **7943 unitarias y 1600 IT**, cero fallos y errores;
11 unitarias y 3 IT omitidas. **9543 reportadas, 9529 ejecutadas satisfactoriamente**.
App: 7821 unitarias (9 omitidas) y 1574 IT (3 omitidas). Proveedores: 59 unitarias
(2 omitidas). Laboratorios: 63 unitarias y 26 IT, sin omisiones.
PostgreSQL/Testcontainers, esquema limpio y upgrades se ejecutaron realmente.
Sin omisiones en EconomicLedgerIT (49), GatewayBudgetConcurrencyIT (11),
GatewayEconomicUpgradeIT (10), GatewayPhysicalAccountingIT (33),
TutorEconomicBudgetIT (14) y AgentChatForumIT (3).

JaCoCo app: instrucciones 219167 cubiertas / 8923 sin cubrir (**96,0879 %**),
líneas 41803 / 1773 (**95,9312 %**), ramas 14467 / 2445 (**85,5428 %**).
Se aprobaron el piso global del 90 % de instrucciones y los controles específicos.
Las omisiones conservan las precondiciones identificadas debajo: corpus/claves/opt-in,
modelo ONNX real ausente, Promtool desde Maven y el favorito previamente deshabilitado
por la FK histórica de V104. Ninguna omisión fue introducida para pasar el gate.
Promtool aprobó adicionalmente por Git Bash, exit 0 (pr278-final3-promtool.log);
esto no transforma el caso JUnit omitido en aprobado.

Selecciones focalizadas: 34 unitarias al integrar dd09e1cde; 5 de contratos después
de #282; 44 de agente/RAG/contratos después de #276. Cero fallos/errores/omisiones;
no se suman como pruebas distintas porque se superponen.
El primer gate de esta sesión se interrumpió al entrar #282 y no acredita un PASS.
El segundo aprobó sobre c52025a0c (base 17c9f3294; 7859 unitarias, 1595 IT,
14 omisiones; 44 min 57 s), pero no valida #276, que entró después.
El gate definitivo es exclusivamente el de 73fa301bc registrado arriba.

Límites: pruebas locales con proveedores simulados, no E2E desplegada ni ONNX real.
Sin push, merge en GitHub, despliegue o escrituras Taiga. Los checks remotos originales
no iniciaron por facturación/límite de Actions; no son evidencia de tests ejecutados.
La review conserva CHANGES_REQUESTED aunque su texto no identifica bloqueantes:
requiere nueva revisión humana, sin descartarla o aprobarla automáticamente.

## Cierre de integración 4.11.0 — PASS (2026-10-22)

Base: `81dedd07625546aec247220a3a5b33a34b3bf9c1`; rama
`feature/s03/llm-s03-h7903-cierre-integracion-gateway`. Sin migraciones nuevas,
enforcement activado, servidores, push ni escrituras Taiga. Los resultados siguientes
son pruebas locales con PostgreSQL efímero, Courses simulado y proveedor HTTP simulado;
no acreditan una E2E de plataforma ni un modelo ONNX real cargado.

### Gate definitivo y alcance de la evidencia

HEAD de código, tests, contratos y configuración validado:
**`074afbd532b97c97155c0aba90aa0c6b94b0432b`**. `origin/develop` se volvió a consultar
después del gate y sigue en la base indicada. El commit posterior de evidencia modifica
únicamente este documento; no se atribuye una nueva ejecución Maven a ese commit documental.

| Control desde la raíz del worktree | Resultado | Log fuera del árbol Git |
|---|---|---|
| `git diff --check` y revisión contra develop | PASS; árbol de implementación limpio | Comprobación antes y después del gate |
| `.\mvnw.cmd -B clean compile` | BUILD SUCCESS, 43,815 s | g03-final4-compile.log |
| `.\mvnw.cmd -B clean verify '-Dintegration=true'` | BUILD SUCCESS, 25 min 09 s; diez módulos del reactor aprobados | g03-final4-verify.log |
| Checkstyle / PMD ejecutados por verify | PASS, sin violaciones | g03-final4-verify.log |
| `.\mvnw.cmd -B jacoco:report` | BUILD SUCCESS, 8,517 s | g03-final4-jacoco.log |
| `.\mvnw.cmd -B -pl app jacoco:check@check` | All coverage checks have been met, 3,062 s | g03-final4-coverage-check.log |

No se modificaron AGENTS.md, CLAUDE.md, POM, dependencias, reglas, exclusiones,
supresiones ni umbrales. Tampoco se añadieron migraciones o activaron flags.

Totales obtenidos de los XML Surefire/Failsafe, sin sumar dos veces los resúmenes del log:

| Alcance | Pruebas | Fallos | Errores | Omitidas |
|---|---:|---:|---:|---:|
| app — unitarias | 7600 | 0 | 0 | 9 |
| app — IT | 1543 | 0 | 0 | 3 |
| Proveedores fake, compatible y ONNX — unitarias | 56 | 0 | 0 | 2 |
| Lab fake-gateway — unitarias | 40 | 0 | 0 | 0 |
| Lab platform-fixtures — unitarias / IT | 23 / 26 | 0 | 0 | 0 |
| **Reactor — unitarias / IT** | **7719 / 1569** | **0** | **0** | **11 / 3** |

Total: **9288 pruebas reportadas, 9274 ejecutadas satisfactoriamente y 14 omitidas**.
PostgreSQL/Testcontainers y Flyway limpio/upgrade se ejecutaron realmente. Entre los
casos críticos sin omisiones: EconomicLedgerIT 49, GatewayBudgetConcurrencyIT 11,
GatewayEconomicUpgradeIT 10, GatewayPhysicalAccountingIT 33 y TutorEconomicBudgetIT 14.
Esta última suite prueba el HTTP RAG estudiantil/docente, replay, rechazo previo al
despacho, composición personal/sistema y la etapa local sintética en ENFORCE.

Cobertura de app, extraída de los counters del XML JaCoCo definitivo:

| Métrica | Cubiertas | Sin cubrir | Cobertura |
|---|---:|---:|---:|
| Instrucciones | 211515 | 8677 | **96,0593 %** |
| Líneas | 40260 | 1718 | **95,9074 %** |
| Ramas | 13864 | 2349 | **85,5116 %** |
| Instrucciones domain/rag | 5439 | 29 | **99,4696 %** |

Se aprobaron el piso global de instrucciones del 90 % y los controles específicos
vigentes, incluido el 97 % de domain/rag. No se declara un piso de ramas del 90 %.

Omisiones y advertencias conservadas, sin ocultarlas como aprobaciones:

- app unitarias: Promtool no visible desde el bash usado por Maven; cinco casos sin
  corpus grabado; dos recorders sin claves reales; un generador replay sin opt-in.
- app IT: dos casos RagQualityCalibrationIT sin LLM_ONNX_LOCAL_MODEL_PATH y el caso
  ya deshabilitado de favoritos en VersionedSkillRepositoryIT por la FK RESTRICT
  histórica de V104, ajena a este incremento.
- provider-onnx-local: dos casos con modelo real, sin LLM_ONNX_LOCAL_MODEL_PATH.
- Ninguna prueba económica crítica ni de upgrade se omitió. No se solicitaron
  secretos ni se descargaron modelos para sustituir esas precondiciones.
- Promtool se ejecutó adicionalmente con
  `& 'C:\Program Files\Git\bin\bash.exe' scripts/validate-rag-alerts.sh --skip-exit-code=77`:
  SUCCESS, exit 0 (g03-final4-promtool.log). No cambia la omisión del caso JUnit.
- Surefire advierte salida nativa en su canal (bash/Promtool), y PMD informa que
  inputEncoding es de solo lectura. El reactor y los reportes de tests aprobaron;
  no se alteró configuración para silenciar esas advertencias.

### Selecciones focalizadas durante el desarrollo

| Selección focal | Resultado comprobado | Log fuera del árbol Git |
|---|---|---|
| Frontera RAG y autorización | 49 unitarias, cero fallos/errores/omisiones | g03-focused-rag.log |
| Cotización, ONNX y keys personales | 35 unitarias, cero fallos/errores/omisiones | g03-focused-composition.log |
| Selección final de componentes y contratos | 96 unitarias (86 app + 10 ONNX), cero fallos/errores/omisiones | g03-focused-final.log |
| TutorEconomicBudgetIT ampliado | 13 IT, cero fallos/errores/omisiones | g03-focused-final.log |
| Refinamiento final de fencing local | 21 unitarias, cero fallos/errores/omisiones | g03-focused-lease2.log |
| Composición final y liquidación | 14 IT, cero fallos/errores/omisiones | g03-focused-settlement-final.log |
| Wiring de política y cotización | 45 unitarias y una IT PostgreSQL, cero fallos/errores/omisiones | g03-final-wiring-focused.log |
| Compatibilidad del rechazo RAG legado | 24 unitarias, cero fallos/errores/omisiones | g03-legacy-rag-code-focused.log |

Las selecciones se superponen: no se suman como casos distintos. Las IT verifican RAG
por HTTP, docente institucional/Courses indisponible, replay, agotamiento, personal USER
sin precio del sistema, fallback con carrera de capacidad y embedding local sin retención.
Un primer intento detectó dos fixtures incorrectos (secret_mask obligatorio y capacidad
aún suficiente tras liberar reservas auxiliares); se corrigieron y repitieron las IT.
El goal integration-test aislado no determina éxito: se comprobó el reporte y en las
repeticiones se incluyó failsafe:verify. No se confunde BUILD SUCCESS con ausencia de fallos.

El refinamiento final conserva el deadline canónico en microsegundos y verifica claim
vencido antes de preparar el hecho local, sin retención. Su primer fixture comparaba
nanosegundos con el contrato truncado a microsegundos; se corrigió la expectativa y
se repitió la selección, sin cambiar el contrato ni debilitar aserciones.
Los gates históricos debajo no acreditan esta rama. El gate definitivo de este
incremento es exclusivamente el registrado arriba sobre 074afbd53.

### Correcciones detectadas por el gate, antes del cierre definitivo

- El primer verify detectó una deuda estructural RAG ya migrada y un fixture de historial
  con alumno distinto del propietario. Se detuvo esa ejecución fallida; se retiró la
  entrada obsoleta de deuda (sin ampliar excepciones ni umbrales) y se añadió una aserción
  que limita requireRagParticipant al chat. El fixture ahora usa al propietario real,
  conservando todas las comprobaciones del historial. 25 unitarias focales PASS.
- El verify sobre `937ac7c02` aprobó 7600 unitarias app (9 omitidas) y 1543 IT app
  (3 omitidas), cero fallos/errores. Falló después por Javadoc de extensión en
  ProviderRegistry. No fue un gate verde ni llegó a los laboratorios.
- La comprobación focal posterior de Checkstyle/PMD exigió separar la política RAG
  de la administración de curso y ajustar comentarios. RagParticipantAuthorization
  conserva exactamente la política; EconomicCandidates reúne los metadatos del motor.
  No se cambiaron XML, umbrales, exclusiones, permisos ni reglas económicas.
- Checkstyle/PMD aprobaron aplicación y proveedores en g03-quality-repair3.log. Ese
  comando directo no completó el laboratorio final por un JAR del reactor aún no
  empaquetado; el verify oficial debe construirlo y validarlo, sin instalar atajos.
- Tras el ajuste: 45 unitarias y una IT PostgreSQL de wiring/local ENFORCE, cero
  fallos/errores/omisiones (g03-final-wiring-focused.log). El verify definitivo se
  completó nuevamente sobre el árbol limpio indicado arriba; los resultados parciales
  no sustituyen esa validación.
- La revisión final preservó también el 403 legado LLM_COURSE_NOT_TEACHER del guard
  docente. Se detuvo el intento intermedio antes de completar las IT para incorporar
  esa compatibilidad; no se lo declara aprobado. 24 unitarias focales y Checkstyle/PMD
  de aplicación/proveedores aprobaron después (g03-legacy-rag-code-focused.log y
  g03-last-quality.log), sin cambios de reglas ni permisos.

Coordinación incremental al cerrar: #276 de Picco sigue abierta sobre agente/chat/foros,
HEAD 5483509f, con application.yml y OpenAPI compartidos y versión propuesta 4.11.0.
La nueva #277, HEAD 4f84b075, añade otros métodos en SPI/wrapper, compatibles por firma
con esta corrección, y modifica OpenAPI. No se incorporó código de esas ramas; coordinar
versión contractual y regresiones al integrarse. #274, #272 y #222 también siguen
abiertas y fuera de esta rama. El destino develop no avanzó durante el gate.

Taiga: diez tareas propias releídas, **cero escrituras**. #7916 y #7918 pueden proponerse
Ready for test con esta evidencia, sujetas a aprobación de sus filas y confirmación MCP.
#7914/#7915/#7917/#7919 conservan los criterios o aceptaciones pendientes identificados;
#9873 ya Closed no se reabre; #9888/#9890/#9891 mantienen dependencias F7/F5. Ninguna tarea
ni US se declara Closed/Done por código que todavía no fue mergeado.

## Gate definitivo multidominio — PASS (2026-10-21)

Rama: `feature/s03/llm-s03-h9844-cierre-economico-multidominio`.
HEAD de código y tests validado: **`ca2d3580e6fda83b013b3728db54dd29d30b1472`**.
Base y origin/develop comprobado después del gate: `9765fe851f5ca882d11f8d0b1c0b6fb6ac4f4d9b`.
El commit posterior que incorpora esta evidencia solo cambia este documento, no código,
tests, contratos ni configuración. No hubo push, PR automática, merge ni despliegue.

| Control | Resultado | Log fuera del repositorio |
|---|---|---|
| `git diff --check` y diff contra develop | PASS | Verificado antes y después del gate |
| `.\mvnw.cmd -B clean compile` | BUILD SUCCESS, 37,158 s | final-compile4.log |
| `.\mvnw.cmd -B clean verify '-Dintegration=true'` | BUILD SUCCESS, 21 min 16 s | final-verify4.log |
| Checkstyle / PMD mediante verify | PASS; cero violaciones | final-verify4.log |
| `.\mvnw.cmd -B jacoco:report` | BUILD SUCCESS, 8,136 s | final-jacoco-report.log |
| `.\mvnw.cmd -B -pl app jacoco:check@check` | All coverage checks have been met; 3,013 s | final-jacoco-check.log |

No se modificaron AGENTS.md, CLAUDE.md, POM, reglas, exclusiones, supresiones ni umbrales.

### Cantidades y cobertura

| Alcance | Pruebas | Fallos | Errores | Omitidas |
|---|---:|---:|---:|---:|
| app — unitarias | 7036 | 0 | 0 | 9 |
| app — IT | 1333 | 0 | 0 | 3 |
| Proveedores — unitarias (fake, compatible, ONNX) | 46 | 0 | 0 | 2 |
| Lab fake-gateway — unitarias | 40 | 0 | 0 | 0 |
| Lab platform-fixtures — unitarias / IT | 23 / 26 | 0 | 0 | 0 |
| **Reactor completo — unitarias / IT** | **7145 / 1359** | **0** | **0** | **11 / 3** |

Total: 8504 pruebas reportadas; 8490 ejecutadas satisfactoriamente y 14 omitidas.
Dentro de las IT de app hay **79 casos críticos identificados**, todos PASS sin omisiones:
EconomicLedgerIT 49, AgentMentionLogIT 7, AgentMentionIdempotencyIT 7,
GatewayEconomicUpgradeIT 9 y TutorEconomicBudgetIT 7. PostgreSQL/Testcontainers y Flyway
limpio/upgrade se ejecutaron realmente; no se presentan como E2E desplegada.

JaCoCo de app (counters del XML, no estimación):

- Instrucciones: 191917 cubiertas / 8691 sin cubrir → **95,6677 %** (piso 90 %).
- Líneas: 36689 / 1700 → **95,5716 %**.
- Ramas: 12449 / 2256 → **84,6583 %**; no se afirma un piso de ramas del 90 %.
- Dominio RAG: 5439 / 29 instrucciones → **99,4696 %** (piso propio 97 %).

### Omisiones explícitas y advertencias

- app unitarias: Promtool (el bash de Maven no ve Docker); cinco pruebas de corpus/severidad
  sin respuestas grabadas; dos recorders sin claves reales; generación de replay sin opt-in.
- app IT: dos calibraciones de calidad RAG sin `LLM_ONNX_LOCAL_MODEL_PATH`; un test ya
  deshabilitado de favoritos por el bug histórico FK RESTRICT de V104, ajeno a esta PR.
- provider-onnx-local: dos pruebas con modelo real, sin la ruta al modelo.
- Ninguna IT económica o de upgrade fue omitida. No se solicitaron claves ni modelos reales.
- Promtool sí se validó suplementariamente mediante
  `& 'C:\Program Files\Git\bin\bash.exe' scripts/validate-rag-alerts.sh --skip-exit-code=77`:
  SUCCESS/exit 0 (`promtool-gitbash.log`). Esto no cambia la omisión registrada por Maven.
- El gate verde conserva la advertencia de salida nativa de Surefire/Promtool. La advertencia
  de cierre forzado de un fork pertenece a la ronda anterior fallida, no a esta. No se
  confunden esas advertencias con resultados de tests ni se alteran sus reglas.

### Trazabilidad y límites de cierre

| Bloque | Commits de implementación/evidencia |
|---|---|
| Contexto común y aislamiento de Tutor | c07724ba6 |
| Disponibilidad por revisión, candidatos, rotación y métricas | f72275461 |
| Agente: identidad, fingerprint y fencing | a28529ff7 |
| RAG: núcleo opt-in y propiedad antes de replay | 8dc99166c |
| PostgreSQL y upgrade histórico | 32c6f36db |
| Política, contratos y pendientes | c90fe84a4, d37cc3962 |
| Precisión del fixture de deadline y whitelist segura SPI | 4f7ee0923 |
| Exención docente respaldada por Courses, no por el body | 4f3da878f |
| Constraints exactos de V166 y pruebas negativas | ca2d3580e |

Taiga: **cero escrituras aplicadas**, cero reasignaciones, cero comentarios masivos y cero
tareas creadas. Las filas #7914/#7917/#9873 siguen preparadas, sin aprobación por fila; la
creación no está expuesta por el MCP. No se intentó eludir permisos ni confirmaciones.
Las recomendaciones no son estados ya aplicados:

| Tarea | Estado consultado | Recomendación | Criterio y pendiente |
|---|---|---|---|
| #7917 | In progress | Ready for test tras aprobar criterio y transición | Reservas/concurrencia/deuda tardía probadas; texto histórico requiere reconciliación aprobada. |
| #9873 | In progress | Ready for test tras aprobar criterio y transición | Nueve upgrades y esquema final aprobados; ningún entorno persistente acreditado por ello. |
| #7914 | In progress | Mantener | Matriz completa publicada; no consta firma/acta institucional. |
| #7915/#7916/#7918 | In progress | Mantener mientras falte alcance | RAG HTTP estudiantil y criterios multidominio externos no se declaran terminados. |
| #7919 | In progress | Mantener hasta aceptación exigida | Ejemplos/errores y OpenAPI preparados; no inventar aceptación de consumidores de Fase 2. |
| #9888/#9890 | In progress | Mantener | F7/Picco y F5/G177 pendientes de coordinación. |
| #9891 | New | Mantener | No iniciar otro adaptador presupuestario sin autoridad acordada. |

Después del merge: comprobar presencia real en develop, criterios completos y versiones de
Taiga antes de proponer Closed/Done. RAG HTTP sigue condicionado por #230; #222 no se copia;
#256 sigue abierta y comparte configuración/OpenAPI, no nuestras migraciones. Se conservan
OFF los nuevos flags. El servidor con V146–V149 divergentes no tiene compatibilidad acreditada.
La aceptación previa de Back Office no cubre las APIs financieras nuevas. No hubo E2E real,
activación ni operaciones sobre servidores. Todos esos pendientes se conservan en el runbook.

## Cierre multidominio — validación de la rama (2026-10-21)

Base develop `9765fe851f5ca882d11f8d0b1c0b6fb6ac4f4d9b`. #230 y #222 siguen abiertas;
#256 de Calibración también está abierta y comparte únicamente configuración/contrato con
este diff. No se copian sus ramas ni se acredita autorización HTTP estudiantil RAG.
Las pruebas siguientes son locales; no certifican despliegue ni E2E de plataforma.

| Invariante | Evidencia nueva o ampliada |
|---|---|
| Tutor conserva su modo y namespaces no colisionan | MultidomainBudgetGateTest; regresiones de TutorEconomicBudgetIT |
| Replay de agente verifica identidad antes de exponer resultado | ProtectedMentionExecutorTest, AgentGatewayIdentityTest, AgentMentionLogIT |
| Claim vencido no permite finalizar/reemplazar resultado ajeno | AgentMentionLogIT: fingerprint/token; finalización y liberación CAS |
| RAG exige conversación propia antes de replay/historial | RagEconomicGateTest y RagChatInvocationTest |
| Rechazo económico no se oculta como abstención | RagChatInvocationTest, TutorEconomicBudgetIT (429 agente antes de embedding) |
| RAG y agente liquidan embedding + generación por alumno | TutorEconomicBudgetIT: pgvector, HTTP fake y JDBC reales; 0.00030000 por alumno, dos intentos, replay sin nuevos envíos |
| Capacidad de candidato no sustituye autorización atómica | ProviderCostCandidateCapacityTest, ProviderCostQuotesTest y EconomicLedgerIT |
| Institucionales no heredan capacidad de alumno | InstitutionalCostScopeTest; scopes anidados/restauración |
| Quota económica no equivale a rate limit | OpenAiEconomicFailureTest y CredentialEconomicAvailabilityTest; OFF conserva clasificación previa |
| Suspensión compartida, reapertura CAS y auditoría atómica | AgentMentionLogIT; dos adaptadores, fallo de auditoría revierte reapertura |
| Rotación aísla breaker y cachés | CredentialEconomicAvailabilityTest y SecretCacheTest; revisión anterior no reabre la nueva |
| Métricas no contienen secretos ni IDs de alumnos/keys | ProviderInvocationGatewayTest: credential/preparation/provider |
| Migraciones compatibles con historia | GatewayEconomicUpgradeIT: nueve casos; V140 y baselines V152/V154/V156/V161/V163/V164/V165, checksums y filas históricas intactos |

Resultados focalizados acumulados (no sumar como suite única ni confundir con el gate):

- `refactor-focused2.log`: 65 unitarias PASS, sin fallos/errores/omisiones.
- `multidomain-postgres-final-focus.log`: 14 unitarias + 62 IT PASS, sin fallos/errores/omisiones,
  2 min 54 s. Incluye 49 EconomicLedgerIT, 7 AgentMentionLogIT y 6 TutorEconomicBudgetIT.
- `economic-focused-recheck.log`: nueve upgrades + cinco casos económicos previos PASS.
  La sexta prueba económica se añadió y aprobó en el foco posterior.

Los logs están fuera del repositorio, en el directorio padre del worktree de esta rama.
El gate integral y su HEAD definitivo figuran en la sección de cierre superior.
El histórico de #252 que sigue debajo se conserva sin convertirlo en evidencia de esta rama.

Primer gate sobre `d37cc3962846f60b642f7dfce8dc85e8c10fd383`: compilación limpia PASS;
`clean verify -Dintegration=true` terminó FAILURE en Surefire (app: 7035 pruebas, dos fallos,
cero errores, nueve omisiones). No alcanzó las IT. Se conserva `final-verify.log`:

- `ProviderFailureContractTest` esperaba dos componentes del SPI. Se actualizó la whitelist
  estricta a category/httpStatus/economicExhausted: solo señal booleana, sin cuerpos ni secretos.
- `GatewayDeadlineRunTest.eachAttemptWaitsAtMostWhatIsLeft` daba 100 ms a la guarda y cero al
  timeout del primer intento. Se conserva 100 ms en ambas lecturas y cero para el retry;
  se mantienen las aserciones de timeout, límite de duración y exactamente una invocación.
  Ni LegacyGatewayExecution ni LegacyTimedCall se modifican.
- Foco de corrección: 26 pruebas PASS, sin fallos/errores/omisiones (`gate-failure-focus.log`).
  Esta corrección no sustituye la repetición del gate completo.

La segunda ronda (`final-compile2.log` / `final-verify2.log`) aprobó compilación y se
interrumpió controladamente durante Surefire al detectar en la revisión final que una
declaración docente podía saltar el saldo con la identidad legacy en observación. No se
presenta como gate aprobado. Se añade comprobación opt-in de pertenencia docente real en
Courses, sin activar el guard global ni ampliar permisos. Se conserva el registro de esa
ronda y no quedaron procesos Java de este worktree ejecutándose.

La corrección del rol se valida en `agent-exemption-focus4.log`: 29 unitarias + 7 IT PASS,
sin fallos/errores/omisiones, 1 min 57 s. Un alumno que declara teacher recibe 403 sin
despacho; un docente real mantiene un hecho físico por curso y no se crea una cuenta
financiera estudiantil para él. El test no convierte un SUM sin filas en costo cero.
Se mantienen las seis regresiones económicas previas, incluido Tutor y replay multidominio.

Promtool: el test Maven se omite porque el bash elegido por Windows no ve Docker. La ejecución
directa del mismo script mediante Git Bash sí terminó SUCCESS/exit 0, sin editar pruebas ni
reglas (`promtool-gitbash.log`). Se distinguirá esta evidencia de las omisiones del gate.

Tercera ronda sobre `4f3da878fbb7132296d70662a5ccffa1e7eee0fe` (`final-verify3.log`):
7036 unitarias de app, cero fallos/errores y nueve omisiones; 1333 IT, un fallo, cero errores
y tres omisiones. Checkstyle y PMD pasaron. Failsafe terminó FAILURE a los 19 min 17 s:
`AgentMentionIdempotencyIT` todavía esperaba exactamente los dos CHECK anteriores a V166.
Se actualiza la lista exacta de cuatro guardas, se identifica outcome por nombre (no índice)
y se comprueban huella inválida/error no permitido rechazados, processing histórico válido
y economic_rejected válido. No se modifica SQL ni se rebaja la aserción a «contains».
Esta ronda no acredita un verify verde; se conserva como evidencia del diagnóstico.
El foco corregido `agent-schema-focus.log` pasó sus siete IT PostgreSQL sin fallos,
errores ni omisiones (1 min 54 s), incluidas las dos solicitudes concurrentes y el replay.

```powershell
.\mvnw.cmd -B -pl app -am test '-Dtest=RagChatInvocationTest,ProviderCostCandidateCapacityTest,CredentialEconomicAvailabilityTest' '-Dsurefire.failIfNoSpecifiedTests=false' test-compile failsafe:integration-test failsafe:verify '-Dit.test=EconomicLedgerIT,TutorEconomicBudgetIT,AgentMentionLogIT' '-Dfailsafe.failIfNoSpecifiedTests=false'
```

La ampliación V166/V167 está autorizada expresamente por el plan aprobado en esta conversación,
registrado en [la decisión prospectiva](../../../registro/2026-10-20-presupuesto-individual-prospectivo.md).
No se editan migraciones históricas ni bases persistentes; no se usa repair/outOfOrder.

## PR #252 — integración final de #245 y cadena V163/V164/V165

Base incorporada: `9feac7f2bc8abe694db796cfa3811002ae0914a8`. #245 se integró mientras
se ejecutaba el gate de la base anterior. Por eso aquel resultado se conserva abajo, pero
no sustituye la validación de esta integración.

- #245 publica su metadata RAG como **V164**, no como la V162 candidata anterior. Se conserva
  su SQL intacto y se renumera únicamente nuestra migración económica a **V165**, libre en
  develop y las demás PR abiertas consultadas. Su SQL funcional es idéntico al anterior.
- Se resuelve el conflicto del upgrade conservando las aserciones de versiones exactas y
  checksums. Se prueba también el baseline V164: solo debe aplicar V165; la metadata del
  enlace material/documento y PROVIDER_COST deben coexistir. No se usa outOfOrder/repair.
- Se preservan los cambios RAG y la herencia de AiCallScope incorporados por #245. OpenAPI
  mantiene nuestra ampliación 4.1.0 sobre la 4.0.0 de develop y la descripción de retry RAG.
- Se hereda sin edición manual el POM de develop, incluido el piso RAG 97 % aprobado en #245.
  No se cambian reglas, supresiones ni umbrales para validar esta rama.

Focos de este árbol: **51 unitarias + 10 IT PASS**, sin fallos, errores ni omisiones,
6 min 49 s. Incluye atribución/ejecución de embeddings, indexado de materiales, coherencia
de contrato, siete upgrades y tres casos Tutor económico (consumo/replay/bloqueo y NO_AI/UNKNOWN).

```powershell
.\mvnw.cmd -B -pl app -am test '-Dtest=EmbeddingInvocationServiceTest,EmbeddingInvocationServiceScopeAttributionTest,ContractCoherenceTest,RagMaterialIndexerTest' '-Dsurefire.failIfNoSpecifiedTests=false' test-compile failsafe:integration-test failsafe:verify '-Dit.test=GatewayEconomicUpgradeIT,TutorEconomicBudgetIT' '-Dfailsafe.failIfNoSpecifiedTests=false'
```

Se eliminó únicamente la copia generada obsoleta del SQL económico V164 en `app/target/classes`
antes de copiar recursos; no se modificó ningún SQL de RAG ni ninguna base persistente.
Gate sobre `4d14e418f0c36fd3a67fae4f20407041004b4b76`: **interrumpido por indicación
expresa del usuario**, no aprobado. `git diff --check` pasó y la compilación limpia terminó
en BUILD SUCCESS (1 min 10 s). `verify -Dintegration=true` se inició, pero fue detenido antes
de completar la suite; no se ejecutaron después el reporte ni el control explícito de JaCoCo.
Se conservan los logs `g03-pr252-develop-9fea-{compile,verify}.log` del directorio temporal.
La interrupción controlada no dejó procesos Java de este worktree ejecutándose. Los focos
51 + 10 aprobados y el gate anterior no sustituyen el gate completo de este último merge.
No se declara este HEAD completamente validado ni listo para merge; no hubo push.

## PR #252 — actualización posterior a #247, #253 y #254

Base incorporada: `6bca0f21f5ab7d762643fb05926813d0b9869e32`. El gate sobre `29b09665a`
de la sección siguiente se conserva como histórico y no acredita esta nueva integración.

- #247 cambia los tipos públicos del generador y publica OpenAPI 4.0.0, con lectura de filas
  y fingerprints anteriores. Se preservan íntegros su implementación, pruebas y adenda.
- #253 añade pruebas de atribución/privacidad del corrector; #254 filtra los modelos ofrecidos
  cuando una credencial ya tiene tres modelos registrados. Se conserva ese comportamiento.
- Único conflicto textual: versión/changelog de OpenAPI. Se resuelve como **4.1.0 aditiva**
  sobre 4.0.0, conservando los cambios incompatibles del generador y las APIs financieras
  previamente aprobadas. No se amplían permisos ni se añaden campos financieros nuevos.
- No entraron migraciones nuevas: RAG permanece en V163 y economía en V164, sin editar SQL.
  Tampoco cambiaron POM, reglas de calidad ni instrucciones del repositorio.

Validación focal: **269/269 PASS**, sin fallos, errores ni omisiones (2 min 31 s):
contratos, compatibilidad de fingerprints/tipos del generador, credenciales y admisión individual.
Comando desde la raíz:

```powershell
.\mvnw.cmd -B -pl app -am test '-Dtest=ContractCoherenceTest,ContractSnakeCaseAnalyzerTest,RequestIdAsyncApiContractTest,ProviderCredentialAdminServiceTest,GenerationSpecLegacyFingerprintTest,QuestionTypeTest,IndividualBudgetInvocationTest' '-Dsurefire.failIfNoSpecifiedTests=false'
```

Gate intermedio sobre `7e966d26b3ee5547a56730563a1a5c7af8dd20b3`: compilación, verify,
Checkstyle, PMD y control de cobertura **BUILD SUCCESS**; verify duró 40 min 15 s. `app`
contabilizó 6.949 unitarias (9 omitidas) y 1.315 IT (3 omitidas), sin fallos ni errores.
Se registró un mensaje de cierre forzado de la JVM de Failsafe 30 s después de System.exit(0);
el reactor y el check de cobertura terminaron con exit 0. No se modifica el timeout del runner.
Logs `g03-pr252-develop-6bca-*` en el directorio temporal. Este gate ya es histórico por #245.
No hubo push, despliegue, activación de flags ni operaciones en bases persistentes.

## PR #252 — integración de develop y resolución de conflictos

Base incorporada: `7802790b1809281821cfd9b4ff2a8437b5d4ad24`, posterior al gate de
`7f75afe51`. El resultado previo se conserva abajo como histórico: no valida este merge.

- Tutor conserva el corte NO_AI/UNKNOWN de develop antes de cuotas/modelos y de la nueva
  admisión financiera. AI_ENABLED conserva clasificador, retrieval y generación protegidos.
- La V163 RAG de develop queda intacta. Nuestra migración de costo por intento pasa a V164,
  libre respecto de develop y las PR abiertas contrastadas; solo cambia su nombre/comentario,
  no su SQL funcional. V162 de #245 sigue pendiente de coordinación de despliegue.
- Upgrade comprueba versiones pendientes exactas desde V152/V154/V156/V161/V163 y V145,
  conservación de historia/checksums y coexistencia de DEFERRED_NO_AI con PROVIDER_COST.
- OpenAPI 3.24.0 conserva 3.22.0 (curso sin IA), 3.23.0 (proveedores de moderación) y añade
  el changelog financiero. No se amplían permisos ni se alteran los DTO informativos.
- Se añaden dos IT de Tutor con ENFORCE y NO_AI/UNKNOWN: replay del 200 ai_disabled,
  sin cuenta, asignación, registro físico ni HTTP al proveedor.
- Inventario de seguridad actualizado a 288 por la lectura de moderación incorporada;
  tolerancia y aserciones de identidad intactas.

Focos aprobados por módulo: 321 unitarias, seis upgrades económicos, cinco casos de V163 RAG,
cinco del inventario y tres de Tutor. Cero fallos/errores/omisiones en esas comprobaciones
finales. El primer comando detectó dos aserciones del fixture que incluían la lectura
`enabled()` del constructor: se delimitó la verificación a la solicitud sin IA, manteniendo
la aserción de cero interacciones durante ella. La segunda ronda aprobó unitarias/upgrade/
inventario/RAG, pero no arrancó Tutor por un mock duplicado de CourseAiModePort añadido al
fixture común en develop. Se reutiliza el mock heredado; repetición Tutor **3/3 PASS**,
1 min 44 s. Checkstyle/PMD agrupados **BUILD SUCCESS**, 42,439 s, sin cambios de reglas.

### Gate definitivo del merge — 2026-10-20

Código validado: **`29b09665a9a07f0eb9940e4266d3233411449a7e`**, con develop
`7802790b1809281821cfd9b4ff2a8437b5d4ad24` incorporado. Árbol limpio al comenzar;
el commit posterior de esta entrega registra únicamente esta evidencia Markdown.

Comandos secuenciales desde la raíz del worktree, sin Maven concurrente:

```powershell
git diff --check
.\mvnw.cmd -B clean compile
.\mvnw.cmd -B verify '-Dintegration=true'
.\mvnw.cmd -B jacoco:report
.\mvnw.cmd -B -pl app jacoco:check@check
```

Se comprobaron previamente los dos XML versionados de `.code_quality/` y los plugins
Checkstyle/PMD del POM. `diff --check` sin errores; compilación limpia **BUILD SUCCESS**
(35,276 s); `verify` de todo el reactor **BUILD SUCCESS** (22 min 54 s), incluyendo
Checkstyle sin violaciones, PMD y Failsafe. Reporte JaCoCo **BUILD SUCCESS** (10,824 s);
control explícito de cobertura **BUILD SUCCESS** (4,165 s), umbral de instrucciones cumplido.

| Reportes XML del reactor | Casos contabilizados | Fallos | Errores | Omitidos |
|---|---:|---:|---:|---:|
| Surefire | 7.047 | 0 | 0 | 11 |
| Failsafe | 1.335 | 0 | 0 | 3 |
| Total | 8.382 | 0 | 0 | 14 |

Los totales incluyen las omisiones: **8.368 casos ejecutados satisfactoriamente**.
`app` aporta 6.941 unitarias (9 omitidas) y 1.309 IT (3 omitidas); los restantes corresponden
a los proveedores y laboratorios del reactor. PostgreSQL/pgvector y Kafka usan Testcontainers
efímeros, no bases persistentes. Incluye los seis upgrades económicos, cinco casos de V163,
33 de contabilidad física, tres de Tutor económico y cinco del inventario de identidad.

Cobertura de `app/target/site/jacoco/jacoco.xml`:

- Instrucciones: **95,6000 %** (188.657 cubiertas / 197.340 totales).
- Líneas: **95,4877 %** (36.102 / 37.808).
- Ramas: **84,5100 %** (12.150 / 14.377); no sustituye el umbral de instrucciones.

Omisiones existentes, no presentadas como aprobaciones:

- Dos unitarias ONNX y dos IT `RagQualityCalibrationIT`: falta el modelo local configurado.
- Ocho unitarias de corpus/recording/replay de Moderación: faltan respuestas grabadas,
  credenciales de proveedores o habilitación explícita del generador de replay.
- Una unitaria `RagAlertsPromtoolTest`: el bash utilizado no dispone de Promtool ni Docker,
  aunque Docker Desktop sí permitió ejecutar Testcontainers desde Java.
- Un IT `VersionedSkillRepositoryIT`: `@Disabled` preexistente por la FK RESTRICT del
  historial de favoritos (V104). No se cambia su regla ni se elimina la prueba.

Evidencia local: `target/surefire-reports` y `target/failsafe-reports` de cada módulo,
`app/target/site/jacoco/jacoco.xml` y logs `g03-pr252-final-{compile,verify,jacoco,jacoco-check}.log`
en el directorio temporal del equipo. No publicar logs crudos sin revisar sus datos de entorno.

Después del gate se actualizaron referencias: develop sigue en `7802790b1` y el HEAD remoto
de #252 en `3f2677e9b`; no hubo avance remoto que sobrescribir. GitHub muestra la PR abierta,
no Draft y con revisión APPROVED, pero aún CONFLICTING sobre ese HEAD remoto anterior al merge
local. Su check de naming no arrancó: la anotación informa fallo de pagos/límite de gasto de
GitHub Actions. No es un fallo de naming ni un gate aprobado. Se requiere publicación humana
y nueva comprobación de GitHub; no se altera el workflow para ocultarlo.

No hubo push, merge remoto, activación de cobros ni operaciones de servidor. El gate local
no acredita E2E desplegada, resolución de V162/#245 ni compatibilidad de bases persistentes
con una V163 económica aplicada anteriormente o con las V146–V149 históricas divergentes.

## Presupuesto individual prospectivo — 2026-10-20

Primera rama del plan aprobado: `feature/s03/llm-s03-h9843-presupuesto-individual`.
Base inicial `2e6c6ae4fcae40960f950ac2f37ad61bc261e029` (#249); integrar avances concurrentes
antes del gate definitivo. Los gates históricos de abajo no validan este código.
Se incorporó sin conflictos `origin/develop` `aaf39553be85d3e5d8c3acd190650d2c85ee8844`
(#242); merge local `9b30c727b097ae5dc95922ae20c858f7f748a020`. V163 continúa libre en
esa base y #245 permanece abierta con V162: coordinación de despliegue aún pendiente.

| Suite | Evidencia que debe acreditar este incremento |
|---|---|
| EconomicLedgerIT | Reserva concurrente, todos los intentos con costo, delta tardío/negativo, NULL/retenciones, inicial único/pending, recarga/replay/auditoría y financiación protegida aun sin admisiones |
| CourseBudgetControllerIT | Balance propio y administrativo, ADMIN/docente propio, docente ajeno rechazado, recarga incremental y replay, paginación/errores; contratos informativos anteriores conservados |
| GatewayEconomicUpgradeIT | Esquema limpio y upgrade desde V152/V154/V156/V161 conservando filas/checksums y modalidad FIXED; V163 aditiva |
| TutorEconomicBudgetIT | MockMvc + M1 + HTTP local WireMock + PostgreSQL reales: clasificador/embedding/generación, débito, replay, agotamiento sin envío, recarga y reanudación |
| TutorMaterialLayerTest | Regresiones de retrieval y propagación/restauración explícita de capacidad económica al worker |
| IndividualBudgetInvocationTest | OFF sin accesos financieros, pending sin body, replay, fallo financiero no absorbido y contexto entre hilos |
| ProviderCostQuotesTest / IndividualBudgetSettingsTest | Binding exacto, tarifa/URL/credencial/cotas, precisión, defaults y fail-fast |

La prueba vertical usa tarifa, credencial y datos **sintéticos**; Courses es un puerto simulado.
Su plazo ampliado es local al fixture para separar arranque frío JDBC/HTTP del caso feliz.
No acredita proveedor pago, autorización del Gateway desplegado, servicio Courses real ni FE.
Los plazos productivos no se amplían. Los escenarios de timeout/incertidumbre se prueban
separadamente en el ledger y suites existentes, no se eliminan para hacer pasar la vertical.

Resultados focalizados iniciales: EconomicLedgerIT + CourseBudgetControllerIT **69/69 PASS**;
otra ronda agregó la protección DB y el upgrade desde V161, con ledger/upgrade satisfactorios.
Un ensayo de inicialización reveló actor de auditoría nulo: se corrigió para registrar al
iniciador autenticado sin inventar aprobador. El primer ensayo Tutor no liquidó aún el
clasificador dentro del plazo frío de 1 s; se separa la validación eventual del caso feliz.
Una consulta diagnóstica del nuevo fixture usó nombres de columna erróneos y fue corregida.
No se alteran reglas de calidad, aserciones económicas ni migraciones históricas.

Repetición focal anterior al merge de #242: **66 unitarias + 1 IT Tutor PASS**, cero fallos,
errores u omisiones, 4 min 40 s. El IT prueba 200 → replay 200 sin proveedor → 429 repetible
sin proveedor → recarga 200 → nueva solicitud 200 y saldo `0.99960000`. Comando:

```powershell
.\mvnw.cmd -B -pl app -am test '-Dtest=IndividualBudgetInvocationTest,IndividualBudgetSettingsTest,ProviderCostQuotesTest,TutorMaterialLayerTest,TutorIntentLayerTest,TutorInteractionServiceCoverageTest' '-Dsurefire.failIfNoSpecifiedTests=false' test-compile failsafe:integration-test failsafe:verify '-Dit.test=TutorEconomicBudgetIT' '-Dfailsafe.failIfNoSpecifiedTests=false'
```

El resultado definitivo, cantidades y SHA del gate se registran en «Gate definitivo de la
vertical Tutor», más abajo. Los focos anteriores no sustituyen ese ciclo completo.

Ronda focal posterior a #242: **9 unitarias CourseBudgetServiceTest + 72 IT**
(EconomicLedgerIT 49, CourseBudgetControllerIT 23), PASS sin fallos/errores/omisiones,
3 min 53 s. Acredita precio cero explícito, recuperación concurrente del sobre sin devolver
retenciones, recarga que absorbe deuda sin duplicarla contra la bolsa y campos JSON
obligatorios anulables. Se normaliza el plazo a microsegundos de PostgreSQL, sin extenderlo.
Un primer fixture confundió el constructor obsoleto de flags; se corrigió a los cuatro
argumentos explícitos (admisión OFF, protección ON), sin cambiar el comportamiento productivo.
La compilación preliminar pasó; se repite limpia porque se detectaron estas correcciones
antes de ejecutar verify. No se atribuye un verify completo a esa comprobación preliminar.

### Correcciones del primer gate y cobertura ampliada

El primer verify sobre `e1b7c14b750c9802cd3b3289cf0ae044ee0f93f7` falló en unitarias:
6632 casos app, un fallo, un error y 14 omisiones existentes. No alcanzó los IT del ciclo.
Se corrigieron la lectura de settings opcionales nulos en invocación legacy y el registro de
la configuración completa en el slice de arranque. La aserción ahora comprueba el motivo
exacto de fail-fast, no cualquier error de contexto. Ninguna prueba fue eliminada/excluida.

PMD detectó problemas del código nuevo; se resolvieron agrupando tipos inmutables, separando
la frontera económica del Tutor y acortando documentación repetida. No se modificaron reglas,
supresiones ni umbrales. El fixture del modo fijo usa construcción explícita en vez de
reflexión sobre un campo que dejó de existir; conserva las mismas aserciones de idempotencia.

La ampliación focal posterior acredita **106 unitarias + 73 IT PASS** (49 ledger, 23 API,
1 Tutor), sin fallos, errores ni omisiones. El Tutor ahora usa retrieval real sobre una fuente
sintética y embedding HTTP local: tres intentos/liquidaciones por turno, replay y 429 sin
otros envíos, dos embeddings y cuatro chats en dos turnos; saldo final `0.99950000`.
Las rutas JSON se conservaron planas y Checkstyle pasó sin violaciones. Ese comando terminó
fallando únicamente por un constructor innecesario señalado por PMD, corregido después;
no equivale todavía al gate completo. Tarifas/modelos/credenciales del fixture son sintéticos.

La consulta RAG de cohorte preserva el contexto Tutor/alumno de esa cohorte; el test de
aislamiento verifica que otra cohorte no hereda ese alumno. No se cambian búsquedas, scores,
umbrales de respaldo ni permisos de RAG. La versión desplegada/Gateway real sigue pendiente.

Después se validaron **5 casos del handler HTTP + Checkstyle y PMD PASS**, 2 min 10 s.
El contador HTTP no es un contador de dinero; un slice sin MeterRegistry conserva el mismo
ProblemDetail. No se inventa estado solo para satisfacer una regla de constructores.

Antes del gate definitivo se integró `origin/develop`
`13da98eddab8b02e774087de4095351a2d876fac` (#244/#246), sin conflictos, en
`9982cd3bc1219dd2fd3f2482094b0136d93fe2b7`. Se preservan idioma y guardarraíles añadidos
por esas PR y sus pruebas. No agregaron migraciones: V163 sigue libre y #245 sigue abierta
con V162. El gate definitivo debe acreditar este árbol integrado, no solo los focos anteriores.

La segunda ejecución completa sobre código `2e286cfaeecd0fdf70f539bfc3c4d601f49078fe`
terminó **FAILURE**, 26 min 04 s: 6775 unitarias app sin fallos/errores (14 omisiones) y
1282 casos Failsafe, un fallo, cero errores y 31 omisiones condicionadas del baseline.
El único fallo fue el inventario de endpoints: agregamos cuatro APIs pero faltaba aumentar
su recuento esperado (283 → 287). Se registran sus guards mixtos reales en el inventario
documental; no se amplía la tolerancia ±3 ni se debilitan aserciones de identidad.
Pasaron los 49 escenarios del ledger, 23 del controller, cinco de upgrade y la vertical
Tutor completa. Checkstyle/PMD pasaron en ese ciclo; el resultado global sigue siendo rojo.
La repetición definitiva añadirá `-Dintegration=true` para ejecutar también las pruebas
Flyway/upgrade históricas condicionadas, además de Failsafe y la ampliación V163.

La corrección del inventario se verificó focalmente: **AllEndpointsRequireIdentityIT 5/5
PASS**, cero fallos/errores/omisiones, 2 min 22 s. Descubre 289 operaciones frente a 287
del baseline actualizado, diferencia 2 dentro de la tolerancia existente. Se conservan
los rechazos sin identidad y con principal incorrecto. Comando:

```powershell
.\mvnw.cmd -B -pl app -am test-compile failsafe:integration-test failsafe:verify '-Dit.test=AllEndpointsRequireIdentityIT' '-Dfailsafe.failIfNoSpecifiedTests=false'
```

### Gate definitivo de la vertical Tutor

**PASS, 2026-10-20.** Código y pruebas validados en
`7f75afe51b371bd04dea4fa4ca9ae2a43597498e`, con `origin/develop`
`13da98eddab8b02e774087de4095351a2d876fac` incorporado. El fetch al cierre confirmó esa
misma base. El commit posterior de evidencia solo cambia este Markdown; no atribuye una
ejecución nueva a código modificado después del gate.

Se comprobaron previamente ambos XML versionados de calidad y los plugins de Maven.
No hubo comandos Maven concurrentes sobre el target, filtros de suites en el gate final,
cambios de reglas, supresiones nuevas ni reducción de umbrales.

| Comando desde la raíz | Resultado | Duración |
|---|---|---|
| `git diff --check` | PASS | Sin errores de whitespace |
| `.\mvnw.cmd -B clean compile` | BUILD SUCCESS | 52,102 s |
| `.\mvnw.cmd -B verify '-Dintegration=true'` | BUILD SUCCESS, reactor completo | 38 min 56 s |
| `.\mvnw.cmd -B jacoco:report` | BUILD SUCCESS | 17,026 s |
| `.\mvnw.cmd -B -pl app jacoco:check@check` | BUILD SUCCESS; todos los umbrales cumplidos | 7,478 s |

Checkstyle: cero violaciones. PMD: check aprobado en el ciclo oficial. Java 21.0.9,
Docker Desktop y PostgreSQL pgvector/pg16 efímero; sin base persistente ni proveedor pago.

| Reportes XML finales | Casos | Fallos | Errores | Omisiones |
|---|---:|---:|---:|---:|
| Surefire app | 6775 | 0 | 0 | 9 |
| Surefire otros módulos (fake 26, openai-compatible 1, ONNX 16, fake-gateway 3, fixtures 23) | 69 | 0 | 0 | 2 |
| **Total unitarias del reactor** | **6844** | **0** | **0** | **11** |
| **Failsafe PostgreSQL/Kafka/HTTP e integración** | **1282** | **0** | **0** | **3** |

Omisiones preexistentes, no equivalentes a aprobaciones:

- App: ocho casos de corpus/recording de Moderación sin respuestas grabadas y Promtool,
  cuyo bash no dispone de promtool/Docker en este Windows, aunque Testcontainers sí funciona.
- ONNX unitarias: dos casos sin archivo de modelo real configurado.
- IT: dos casos de RagQualityCalibrationIT sin `LLM_ONNX_LOCAL_MODEL_PATH` y un caso
  VersionedSkillRepositoryIT marcado `@Disabled` por el bug previo de borrado de favoritos
  con historial y FK RESTRICT de V104. No se cambia esa prueba ni su módulo.
- FlywaySchemaTest (4), V1IsolatedSchemaTest (1) y las migraciones/IT condicionadas por
  `integration=true` sí se ejecutaron. No se presentan las omisiones del verify anterior
  como aprobaciones: el ciclo definitivo redujo las omisiones IT de 31 a 3.

| JaCoCo app | Cubierto | No cubierto | Porcentaje |
|---|---:|---:|---:|
| Instrucciones | 186536 | 8627 | **95,5796 %** |
| Líneas | 35666 | 1693 | 95,4683 % |
| Ramas | 11950 | 2209 | 84,3986 % |

El requisito normativo de instrucciones ≥90 % está satisfecho. Las ramas se informan sin
presentarlas como otro umbral aprobado. El reporte analiza 2384 clases de la aplicación.

En este mismo ciclo pasaron EconomicLedgerIT 49, CourseBudgetControllerIT 23,
GatewayEconomicUpgradeIT 5, GatewayPhysicalAccountingIT 33, AllEndpointsRequireIdentityIT 5,
GatewayIdentityRealHttpIT 18 y TutorEconomicBudgetIT 1. La vertical confirma tres intentos
por turno (clasificador, embedding y generación), saldo final `0.99950000`, replay/rechazo
sin otro despacho y recarga/reanudación. Conserva los límites sintéticos ya descritos.

Los logs de compile/verify/JaCoCo se conservaron fuera del repositorio con el prefijo local
`g03-budget-final-*-3.log`; los XML Surefire/Failsafe y JaCoCo están en el target y en un
respaldo local externo. No se publican logs de contextos ni credenciales de contenedores.

La rama queda preparada para revisión humana de esta **primera PR**, sin push ni PR automática.
La segunda rama del plan (RAG/agente directos, disponibilidad económica y cobertura ampliada)
requiere antes el merge humano de esta vertical a develop. El gate no certifica esa segunda
fase, aprobación del frontend financiero, despliegue ni una E2E real con Gateway/Courses.
V162 de #245 sigue pendiente de coordinación previa al despliegue de V163; tampoco se
acredita el servidor con historia V146–V149 divergente. Todos los flags quedan OFF por defecto.

### Demo posterior autorizada

1. Revisar versión desplegada/cadena Flyway y configuración siguiendo el runbook económico.
2. Preparar dos alumnos activos y dos cohortes sintéticas; configurar monto inicial explícito.
3. GET de saldo: UNINITIALIZED, sin asignación. Primer Tutor: READY una sola vez, cada intento
   con evidencia y liquidación. Registrar cuenta/operación/intentos sin prompts ni secretos.
4. Repetir Idempotency-Key: misma respuesta, sin nuevo despacho ni crédito.
5. Agotar saldo con consumos controlados: 429 económico; verificar que no hubo otra llamada.
6. Docente propio/ADMIN recarga: una versión y un evento auditado; replay no duplica.
   Docente ajeno y alumno intentando recarga: 403 y sin escritura.
7. Clave nueva permite consumir; otro alumno/cohorte permanece sin cambios. Uso tardío
   refina el mismo intento; deuda excepcional visible bloquea hasta disponer de capacidad.
8. Registrar códigos HTTP, saldos y filas de auditoría; no afirmar éxito de pantallas hasta
   probar nuevas APIs con Back Office. No activar servidores desde esta sesión.

## Preparación de integración Back Office — 2026-10-18

Rama `feature/s03/llm-s03-h9844-backoffice-consumption-readiness`, worktree aislado.
Base origin/develop `e66a29a57a185b0319732ec8290093985cac312f`, comprobada con fetch al inicio
y al cierre, sin avances. Contiene #220 (merge `7f4cde72d`) y #218, además de #190/#205/#206/
#210/#211/#215/#217. PR #194/#216/#221/#222 abiertas al consultar; no se copian sus ramas.
Se usa feature/ y no el test/ sugerido porque el control de nombres de CI no admite test/.

Se amplían **dos suites existentes**, no se agrega una infraestructura paralela:

- GatewayIdentityRealHttpIT: de 3 a 18 casos sobre Tomcat HTTP real, con PostgreSQL/Kafka
  efímeros. ADMIN humano en seis lecturas; STUDENT/PROFESSOR rechazados; Bearer solo no
  autentica; servicio ajeno rechazado; privacidad OFF; usage/calls siguen solo M2M.
  El fixture físico usa los puertos reales, snapshot sintético de precio y cinco intentos:
  fallo, éxito, uso parcial, estimado y desconocido. Conserva NULL, subtotal 0.0650,
  GLOBAL/COURSE/USER y replay sin duplicar ni crear una operación lógica.
- AiCredentialFundsControllerIT: de 7 a 8 casos. Dos GLOBAL del mismo proveedor mantienen
  fondos 10/20 separados del total proveedor 100; COURSE/USER no aparecen como fondos GLOBAL;
  replay no agrega otra fila. El helper respeta el course_cohort_id exigido por el esquema.

Primer ensayo focal falló por aislamiento del fixture: se habían colocado hechos durables en
una suite legacy que usa DELETE entre tests, operación rechazada correctamente por el trigger.
Se movió el escenario a la suite HTTP compartida, con identificadores propios y sin DELETE
de hechos durables. No se relajó ninguna protección. Repetición focal **26/26 PASS**, cero
fallos/errores/omisiones, 2 min 59 s. Comando reproducible en el contrato de consumo §11.

### Gate integral único de este incremento

Código validado: HEAD `8c2eefb75c9cd77af3bdcc5b0b287a7221f3b4e0` (tests en `8ed2cc113`).
No hubo cambios Java posteriores. Durante/al terminar el gate se corrigió únicamente un enlace
relativo del índice y se añadió esta evidencia documental. No se atribuyen al gate resultados
de un HEAD con cambios productivos no verificados.

| Comando desde la raíz | Resultado |
|---|---|
| git diff --check | PASS, también repetido al cierre |
| .\mvnw.cmd -B clean compile | BUILD SUCCESS, 10 módulos, 47.308 s |
| .\mvnw.cmd -B clean verify '-Dintegration=true' | BUILD SUCCESS, 10 módulos, 27 min 25 s; fin 08:26:43 ART |
| .\mvnw.cmd -B jacoco:report | BUILD SUCCESS, 15.952 s |
| .\mvnw.cmd -B -pl app jacoco:check@check | BUILD SUCCESS, 5.932 s; umbral vigente satisfecho |
| Checkstyle / PMD del ciclo | PASS, cero violaciones Checkstyle; sin cambios de reglas/exclusiones |
| Cobertura instrucciones app | 173150 / 184268 = **93.966397 %** |
| Cobertura líneas app | 33368 / 35468 = **94.079170 %** |
| Cobertura ramas app | 10939 / 13177 = **83.015861 %**; el gate 90 % es de instrucciones |

Reportes XML del reactor: **6314 unitarias + 1202 IT**, cero fallos/errores.
Incluyen **13 omisiones**, por lo que se ejecutaron 7503 de 7516 casos reportados.
App: 6209 unitarias (9 omitidas) y 1176 IT (2 omitidos). Las suites ampliadas pasan
en el gate: 18/18 y 8/8, sin omisiones.

Omisiones individuales, todas por condiciones existentes, no añadidas en esta rama:

| Suite / casos omitidos | Cantidad | Motivo |
|---|---|---|
| RagAlertsPromtoolTest.alertRulesFireForANewFailureCodeAndForAMissingResult | 1 | El bash utilizado no tiene promtool ni Docker (exit 77); no se declara Promtool realmente aprobado |
| ModerationCorpusGateTest.providerMeetsTheGoldenSetTargets [1]/[2] | 2 | Sin respuestas grabadas de ambos proveedores |
| ModerationCorpusReportTest.writesThePerProviderReportFromTheRecordedAnswers | 1 | Sin respuestas grabadas |
| ModerationProviderRecorderTest.recordSafeguard / recordOmni | 2 | Sin LLM_MODERATION_LLAMA_GUARD_API_KEY / LLM_MODERATION_OMNI_API_KEY; no se solicitan secretos |
| ModerationReplayGeneratorTest.generate | 1 | Sin MODERATION_REPLAY_GENERATE |
| ModerationSeverityCalibrationGateTest.configuredSeverityIsTheCalibratedOne [1]/[2] | 2 | Sin respuestas grabadas de ambos proveedores |
| RagQualityCalibrationIT.calibratesTheAbstentionThreshold / writesTheReportOfTheLastRun | 2 IT | Sin LLM_ONNX_LOCAL_MODEL_PATH |
| OnnxTextEmbedderRealModelTest.aThreadCapDoesNotChangeTheVectors / producesSemanticallyUsefulVectorsOf768Dimensions | 2 | Sin LLM_ONNX_LOCAL_MODEL_PATH |

Flyway/PostgreSQL: esquema limpio con 127 migraciones hasta V157; FlywaySchemaTest 4/4,
GatewayEconomicUpgradeIT 4/4, EconomicLedgerIT 38/38 y GatewayBudgetConcurrencyIT 11/11 PASS.
Se preservan los upgrades históricos del ciclo. Ninguna migración nueva o histórica cambia;
no se consulta ni modifica la BD persistente de Picco.

Java 21.0.9, Windows PowerShell 7, Docker 29.7.2, PostgreSQL pgvector:pg16 y Kafka efímeros.
Logs fuera del árbol versionado, directorio local padre del worktree:
`focal-readiness.log`, `focal-readiness-final.log`, `final-compile.log`, `final-verify.log`,
`final-jacoco-report.log`, `final-jacoco-check.log`. No son enlaces públicos de CI.
Javadoc no se ejecutó; no se presenta ese generador como aprobado.

### Preparado localmente, no E2E real aprobado

La [guía canónica de Back Office](../../../contracts/equipos/tema-12-consumo-ia-pantallas.md#9-matriz-operativa-verificada--base-e66a29a57-2026-10-18)
contiene matriz por ruta/DTO/permiso/fuente/flag, precondiciones, comandos PowerShell seguros,
SQL solo lectura, checklist con Franco/Lucho, triage, evidencia y estado real de Taiga.
Se retira el brief obsoleto que encargaba portar pantallas a LLM y el diagnóstico anterior a #215.
Los enlaces nuevos se verifican contra archivos locales; OpenAPI permanece intacto.

No se demostró un defecto productivo independiente que exigiera cambiar el servicio: el delta
es pruebas/documentación. No hay cambios de seguridad, roles, DTO públicos, políticas, flags,
dependencias, esquema ni reglas de calidad. No se generaliza ADMIN a usage/calls (S1 pendiente),
ni se publican campos de calidad (C1 pendiente). Se conservan privacidad y cobros OFF por defecto.
La firma/expiración del JWT y la sanitización de X-* solo las puede acreditar el Gateway real:
los headers inyectados por fixtures locales no son esa prueba.

Pendiente externo: E2E FE→Gateway→LLM; autorización de privacidad; S1 para los GET del buffer;
entorno/ruta/versiones; historia Flyway divergente del servidor de Picco; políticas comerciales
y autoridad F5. No se necesitan esas decisiones para revisar/publicar este incremento de tests.
Taiga queda sin modificaciones: #9837–#9840 ya Done; #9841/#9842 tienen evidencia técnica para
revisión, pero no se cierran coordinaciones migratorias ni #9843/#9844/7903 comercialmente.
#8172 y #10114 no quedan completos por aprobar pruebas locales de consumo.

Título propuesto: `test(g03): preparar integración de consumos LLM con Back Office`.
PR única a develop: tests HTTP/SQL y guía reproducible; sin cambios productivos ni activaciones.
Aceptación: gate local aprobado y límites S1/C1/privacidad/E2E explícitos. Publicación manual,
sin push, creación de PR, merge, cambios en Taiga ni operación de servidores por el agente.

## Cierre de consumos y economía — incremento posterior a #211

Rama única: `feature/s03/llm-s03-h9844-cierre-consumos-economia`, worktree aislado.
Base `0dcddce82db90748ee9999c12ff0e1fff53c51d8` (origin/develop comprobado al iniciar).
Contiene #190/#205/#206/#210/#211/#215/#217; #219 solo actualiza documentación.
#194/#216/#218 seguían abiertas al iniciar y no se incorporan desde sus ramas.
No hay SQL nuevo ni modificación de migraciones históricas: V157 ya estaba integrada.
Los resultados históricos debajo no acreditan este incremento.

### Re-revisión menor de PR #220 — 2026-10-18

Cambios quirúrgicos posteriores a a2f2f97ab; el gate anterior no acredita este delta.

| Observación menor | Tratamiento |
|---|---|
| Callback en CalibrationProviderReply | Follow-up de diseño conservado: documentado como envelope interno y efímero, no DTO serializable/cacheable/logueable. No se altera el record ni el flujo académico para ocultar la deuda. |
| Constructor de tres argumentos | Deprecado con Javadoc que pide protección explícita mediante cuatro argumentos; se conserva compatibilidad. |
| Lectura de modo por prepare | Se mantiene deliberadamente el snapshot por intento: congelarlo por operación podría atribuir un modo viejo tras failover. El puerto existente es cacheado/no-throwing; optimización diferida sin introducir otra caché. |
| Reloj JVM frente a expiresAt de DB | Riesgo de skew documentado en código/runbook. Rechazo local conservador y autoridad DB/fencing intactos; no se añade tolerancia ni renovación. |
| Límite público de executeOperation | Javadoc explicita plazo positivo <=295 s, margen de cierre de 5 s y rechazo MISSING_CONFIGURATION; comportamiento no modificado. |
| usage(null,null) de omni | reported refina con TokenUsage.refine: vacío/parcial no borra uso conocido en memoria, alineado con el refinamiento SQL. Se conserva la observación de ausencia de tokens de omni. |
| Desempate de asignaciones en reporte users | Nuevo IT consulta el CTE real con timestamps iguales e ids distintos, insertando primero el id mayor. |
| Imports de ProviderCredentialController | Reintegrados al bloque correspondiente, sin comportamiento nuevo. |
| finish sin callback de uso | Emite la primera métrica después de persistir, solo si hubo prepare; el guard existente impide duplicados. Sesión no preparada no emite. |
| Readiness de recovery acotada | Se conserva el check de infraestructura existente. No se amplía a salud continua del executor ni se altera @EnableScheduling global; limitación ya documentada. |

Focalizadas: BUILD SUCCESS, 47 unitarias + 11 IT PostgreSQL, sin fallos/errores/omisiones
(2 min 07 s), log `g03-consumos-minor-focused.log`.
Primer gate sobre `f9ea0bd06a86a52252886334d9089ab1c8f7cf2d`: clean compile aprobado
(34,419 s); clean verify FALLÓ tras 25 min 44 s por ocho CommentSize de PMD en Javadoc nuevos.
App terminó 6.186 unitarias y 1.158 IT sin fallos/errores (9 y 2 omisiones). Checkstyle aprobó;
los laboratorios no llegaron a ejecutarse. Se compactaron solo comentarios, conservando la
información completa en arquitectura/runbook, sin cambiar comportamiento ni reglas.
Logs `g03-consumos-minor-{compile,verify}.log`. Checkstyle/PMD focalizados después de compactar
aprobaron en 1 min 16 s (`g03-consumos-minor-comment-quality.log`), sin cambiar reglas.

**Gate definitivo APROBADO** sobre `36577a066989cb8745d73ef695ad720cd44d8dcd`, árbol limpio,
el 2026-10-18 (fin 04:57 ART). El commit posterior registra solo esta evidencia documental.

| Control | Resultado definitivo |
|---|---|
| git diff --check | Aprobado |
| clean compile | BUILD SUCCESS, 10 módulos, 1 min 17 s |
| clean verify -Dintegration=true | BUILD SUCCESS, 10 módulos, 35 min 53 s |
| Checkstyle / PMD | Aprobados en ciclo oficial, cero violaciones Checkstyle; reglas intactas |
| jacoco:report | BUILD SUCCESS, 19,753 s |
| app jacoco:check@check | BUILD SUCCESS, 7,788 s; umbral vigente satisfecho |
| Instrucciones app | 172.867 / 183.986 = 93,956605 % |
| Líneas app | 33.311 / 35.411 = 94,069639 % |
| Ramas app | 10.920 / 13.159 = 82,985029 % |

Reportes finales: **6.291 unitarias + 1.184 IT**, cero fallos/errores, 13 omisiones de entorno
(11 unitarias, 2 IT; mismas familias ya declaradas, sin exclusiones nuevas). Desglose: app
6.186 unitarias / 1.158 IT; provider-fake 26 unitarias; provider-onnx-local 16 unitarias;
labs/infra/fake-gateway 40 unitarias; labs/infra/platform-fixtures 23 unitarias / 26 IT. Los totales incluyen
omisiones: 7.475 casos reportados, 7.462 ejecutados. La generación de Javadoc no se ejecutó;
se validaron los comentarios fuente con Checkstyle/PMD, no se marca el generador como aprobado.

Logs `g03-consumos-minor-final-{compile,verify,jacoco-report,jacoco-check}.log` en el directorio
administrativo Git del worktree. Base origin/develop comprobada sin avances al cerrar:
`0dcddce82db90748ee9999c12ff0e1fff53c51d8`. Diff revisado sin SQL, contratos, dependencias,
configuración productiva, reglas de calidad ni AGENTS/CLAUDE modificados. Flags OFF conservados.
No se modifican contratos,
migraciones, flags por defecto ni reglas de calidad. El push continúa siendo exclusivamente humano
por AGENTS §3.6; no se publica automáticamente aunque la PR abierta sea la misma.

### Revisión de las cuatro dudas de PR #220 — 2026-10-18 (evidencia anterior)

Esta revisión es posterior al gate del HEAD 5cfa6f1b2: esos resultados no acreditan sus cambios.
Se conserva la evidencia previa; el único ciclo integral de esta revisión aprobó sobre
`1a8f935e0d857dc227303785d31d98b7fca9da9d`. El commit posterior solo registra esta evidencia.

| Observación | Diagnóstico y decisión | Evidencia focalizada |
|---|---|---|
| Moderación/M1 | El default via-gateway=true usa GatewayModerationClassifier/GatewayExecutor desde #181, aprobada por Facu y mergeada. Este incremento solo instrumenta el transporte existente. No usa ProviderInvocationGateway ni se afirma una excepción formal a AGENTS. El rollback false omite M1 y queda como deuda de coordinación; no se cambia routing ni contratos especializados. | ModerationGatewayWiringTest 9 y GatewayModerationClassifierTest 10, incluidas funciones, budgets, breaker y fallback |
| Snapshot e idempotencia | Comparar courseAiEnabled provocaba conflicto espurio. Se excluye exclusivamente esa metadata de sameAttempt; la primera escritura conserva el snapshot, sin UPDATE ni nueva autorización. Identidad, secuencia, destino/credencial, precio y los campos de sameRequest siguen protegidos. | EconomicLedgerIT 38: replay lógico true->false/null, standalone false->true, una fila y una autorización auditada; mutaciones reales siguen en conflicto |
| UNKNOWN | El mapping productivo ya devolvía NULL. Se añade cobertura de los tres modos y filtro de reportes, sin normalizar desconocidos a false ni autorizar IA por ello. | GatewayPhysicalAccountingIT 33: AI_ENABLED/NO_AI/UNKNOWN y observación OFF; SQL IS NULL y consultas includeNonAi true/false |
| Recovery/scheduling | Sin procesador @Scheduled el worker ON podía quedar inactivo sin aviso. Nueva readiness condicional rechaza ese ensamblado. OFF sigue sin beans/ticks. No agrega scheduler ni cambia otros módulos. La anotación global de la aplicación significa que llm.scheduling.enabled=false no apaga toda la infraestructura. | GatewayEconomicRecoveryWorkerTest 5: OFF, sin infraestructura, job registrado con delay largo, error parcial y solapamiento |

Selección focalizada: **BUILD SUCCESS, 24 unitarias + 71 IT, cero fallos/errores/omisiones**.
Log local `g03-consumos-review-four-focused.log`, en el directorio administrativo Git.
PostgreSQL/Flyway efímeros; sin consultas a servidores. No se modifican migraciones, contratos,
políticas comerciales, flags por defecto ni permisos.

Gate integral definitivo de las cuatro observaciones (2026-10-18, fin 02:47 ART):

| Control | Resultado |
|---|---|
| git diff --check | Aprobado; árbol limpio al ejecutar |
| clean compile | BUILD SUCCESS, 10 módulos, 38,301 s |
| clean verify -Dintegration=true | BUILD SUCCESS, 10 módulos, 25 min 17 s |
| Checkstyle / PMD | Aprobados por el ciclo oficial; cero violaciones Checkstyle, reglas intactas |
| jacoco:report | BUILD SUCCESS, 9,976 s |
| app jacoco:check@check | BUILD SUCCESS, 4,716 s; umbral vigente satisfecho |
| Instrucciones app | 172.861 / 183.980 = 93,956408 % |
| Líneas app | 33.310 / 35.410 = 94,069472 % |
| Ramas app | 10.920 / 13.159 = 82,985029 % |

XML finales: **6.289 unitarias + 1.183 IT**, cero fallos/errores. Las 13 omisiones de entorno
son las mismas familias declaradas en el gate inicial (11 unitarias, 2 IT), no nuevas exclusiones.
Desglose: app 6.184 unitarias / 1.157 IT; provider-fake 26 unitarias; provider-onnx-local 16
unitarias; labs/infra/fake-gateway 40 unitarias; labs/infra/platform-fixtures 23 unitarias / 26 IT.
Los totales incluyen omitidos: 7.472 casos reportados, 7.459 ejecutados.

Los tests nuevos quedaron acreditados también en el gate integral: EconomicLedgerIT 38,
GatewayPhysicalAccountingIT 33, GatewayEconomicRecoveryWorkerTest 5, además de los 19 de
wiring/wrapper de Moderación. FlywaySchemaTest 4 y GatewayEconomicUpgradeIT 4 aprobados.
El Promtool JUnit continúa omitido; su script directo aprobado pertenece a la evidencia inicial,
no se vuelve a atribuir a esta ejecución ni se afirma una prueba integrada de producción.

Logs locales `g03-consumos-review-four-{compile,verify,jacoco-report,jacoco-check}.log` en el
directorio administrativo Git del worktree. Base remota develop comprobada sin avances al
terminar: `0dcddce82db90748ee9999c12ff0e1fff53c51d8`. Revisión de diff sin cambios de SQL,
contratos, dependencias, AGENTS/CLAUDE, reglas de calidad o configuración productiva. Sin push,
merge, cambios de Taiga ni servidores. Los bloqueos comerciales, S1/C1 y E2E externos permanecen.

Respuestas breves sugeridas para GitHub (no publicadas automáticamente):

1. No confirmo una excepción deliberada a M1. El default ya ejecuta los adapters especializados
   dentro de GatewayExecutor desde #181; este incremento añade únicamente evidencia física.
   ProviderInvocationGateway no es ese wrapper ni representa la API de moderaciones. El rollback
   false continúa como deuda, sin declarar que tenga una excepción formal ni cambiar su routing.
2. Correcto: era un conflicto espurio. Se conserva el snapshot original y se ignora solo ese
   dato contextual en el replay; identidades y términos distintos siguen rechazados. PostgreSQL
   verifica una fila, una autorización y ningún despacho nuevo.
3. Añadidos los tres modos: UNKNOWN se persiste como SQL NULL y permanece en reportes cuyo filtro
   excluye únicamente false explícito. No cambia autorización ni habilita gasto para UNKNOWN.
4. Añadido fail-fast acotado: recovery ON sin procesador @Scheduled impide arrancar. OFF continúa
   igual; no habilita infraestructura nueva. Tests verifican ausencia/presencia y registro del job.

### Pruebas focalizadas y alcance

| Bloque / invariante | Evidencia de prueba |
|---|---|
| Reparto entre cohortes, replay histórico y evidencia ambigua | AllocationReplayIsolationIT; reproducción inicial 3/3 fallos antes del fix, luego cinco PostgreSQL verdes; se añade protección administrativa con admisión OFF |
| Dos instancias compiten por la misma clave y desempate de asignaciones | AllocationReplayIsolationIT, conexiones independientes y timestamps iguales |
| Moderación LIVE/QUEUE/BATCH durable sin identidad/costo inventados | ClassifierPhysicalAccountingTest; GatewayPhysicalAccountingIT amplía HTTP real simulado + PostgreSQL en ON/OFF, una sola escritura |
| Compatibilidad de parsers de Moderación | GroqSafeguardAdapterTest/ContractTest y OpenAiModerationAdapterTest/ContractTest |
| Uso/precio desconocido y ganador técnico | EconomicLedgerIT, GatewayLogicalSessionTest, CalibrationReplyEvidenceTest; sin ganador no confirma ni libera EXPOSED |
| Parser académico refina el mismo intento | CalibrationProviderAdapterTest y RealCalibrationExecutorTest; score, cuota y fallos conservados |
| Configuración inválida, política ausente, protección independiente | GatewayEconomicConfigurationTest; contextos de arranque válidos/inválidos y cero lecturas OFF |
| Deadline/lease y fencing | GatewayLogicalSessionTest y EconomicLedgerIT; rechazo >295 s, margen 5 s, expiresAt real, sin renovación EXPOSED |
| Recuperación concurrente, reinicio y fallo parcial | GatewayEconomicRecoveryWorkerTest + EconomicLedgerIT; lotes acotados, HELD libera, EXPOSED persiste, auditoría sin duplicar |
| Fondos, privacidad y reportes persistidos | Suites existentes AiConsumption*, AiProviderFunds*, AiCredentialFunds*, UserConsumption* y CourseBudget*; nuevo subtotal con tokens parciales/costo NULL |
| S1 preservada, no implementada | GatewayUsageControllerTest: M2M sin rol humano continúa; ADMIN humano de consumo no abre usage/calls; límite 200 |
| Correlación legacy de 200 y ausencia de secretos | GatewayUsageLogPersistenceTest y regresiones SPI, atribución y Vault existentes |
| Esquema limpio/upgrade | FlywaySchemaTest y GatewayEconomicUpgradeIT existentes, sin SQL nuevo ni número final hardcodeado |

Selección inicial de reparto: 8 unitarias + 5 IT, cero fallos/errores/omisiones.
Selección física: 79 unitarias, cero fallos/errores/omisiones. El primer intento de la selección
económica encontró dos errores de compilación en tests nuevos (MeterRegistry no AutoCloseable);
se corrigieron los tests cerrando explícitamente el registro, sin modificar librerías ni gates.
Repetición económica: BUILD SUCCESS, 2 min 30 s; 78 unitarias y 64 IT (5 reparto, 36 ledger,
23 frontera física), sin fallos/errores/omisiones. Las ampliaciones posteriores de HTTP de
Moderación y protección administrativa se acreditarán en el gate definitivo, no con esos 64 IT.
Logs locales `g03-consumos-allocation-*`, `g03-consumos-physical-unit.log`,
`g03-consumos-economy-focused*.log` en el directorio administrativo Git del worktree.

### Gate inicial del incremento — anterior a las cuatro observaciones de #220

Primer intento sobre `4013072cd8e866682235cdb5f071ce023046af07`: clean compile aprobado
(38,261 s); clean verify detenido tras 23 min 25 s por ocho HiddenField en los constructores
de compatibilidad nuevos. El módulo app terminó 6.182 unitarias y 1.151 IT sin fallos/errores,
con nueve y dos omisiones respectivamente. Esto NO constituye un verify aprobado.
Se renombraron parámetros, sin cambiar firmas/tipos ni comportamiento. La comprobación
focalizada posterior detectó cinco observaciones de PMD (comentarios, literal, nombre de campo
y complejidad de Groq); se ajustaron localmente, conservando el parser y las reglas funcionales.
Checkstyle y PMD focalizados aprobaron en 39,187 s, con sus reglas originales, antes de repetir
el gate integral. La regresión focal de Groq y la frontera física aprobó 48 unitarias sin
fallos/errores/omisiones (1 min 21 s). Logs `g03-consumos-quality-repair*.log` y
`g03-consumos-groq-repair.log`.

Segundo intento sobre `588057ca6e4f1f0d1b6794a67a6c047cbd4f5ad7`: clean compile aprobado
(50,336 s); clean verify FALLÓ tras 24 min 01 s. Checkstyle (cero violaciones) y PMD aprobaron.
App: 6.182 unitarias sin fallos/errores y nueve omisiones; 1.151 IT con un fallo, sin errores
y dos omisiones. CalibrationVerificationFlowIT.successfulFlowLifecycle esperaba
FAILED_TOLERANCE y observó RUNNING. Los módulos de laboratorio no llegaron a ejecutarse.
El mismo caso había aprobado en el primer intento; worker, test y fixture eran idénticos
a develop. El scheduler de verificación (5 s) competía con el worker manual del IT.

Con autorización explícita del usuario se añadió únicamente
`llm.calibrations.verification-poll-ms=3600000` a AbstractIntegrationIT, siguiendo el
aislamiento existente de otros workers. Sin cambios de aserciones ni código productivo.
CalibrationVerificationFlowIT y PeriodicVerificationWindowConcurrencyIT aprobaron sus
ocho IT PostgreSQL, sin fallos/errores/omisiones (3 min 10 s).
Logs `g03-consumos-final-2-*.log` y `g03-consumos-calibration-isolation.log`.

JaCoCo diagnóstico posterior al segundo intento aprobó report/check (93,941403 % de
instrucciones, 94,057337 % de líneas y 82,916635 % de ramas de app); no convierte el verify
fallido en verde ni acredita el estado posterior al aislamiento. El script de Promtool
ejecutado directamente mediante Git Bash aprobó; el JUnit omitido en Windows sigue
identificado como omisión, no como aprobado por esa ejecución alternativa.

Repetición definitiva **APROBADA** el 2026-10-18 sobre
`5cfa6f1b298e87f3c7988033242ace4d86964538`, con árbol limpio, incluido el aislamiento
autorizado. Base develop `0dcddce82db90748ee9999c12ff0e1fff53c51d8`, comprobada de nuevo
al finalizar. Los commits posteriores a ese HEAD solo registran esta evidencia documental.

| Control | Resultado definitivo |
|---|---|
| git diff --check | Aprobado |
| clean compile | BUILD SUCCESS, 10 módulos, 1 min 18 s |
| clean verify -Dintegration=true | BUILD SUCCESS, 10 módulos, 29 min 30 s |
| Checkstyle y PMD | Aprobados por el ciclo oficial; cero violaciones Checkstyle; reglas intactas |
| jacoco:report | BUILD SUCCESS, 15,589 s |
| app jacoco:check@check | BUILD SUCCESS, 5,845 s; umbral vigente satisfecho |
| Instrucciones app | 172.846 / 183.970 = 93,953362 % |
| Líneas app | 33.304 / 35.405 = 94,065810 % |
| Ramas app | 10.911 / 13.159 = 82,916635 %; no confundir con el umbral de instrucciones |

Totales extraídos de los XML nuevos, no de evidencia anterior:

| Módulo | Unitarias | IT | Omisiones unitarias / IT | Fallos / errores |
|---|---:|---:|---:|---:|
| provider-fake | 26 | 0 | 0 / 0 | 0 / 0 |
| provider-onnx-local | 16 | 0 | 2 / 0 | 0 / 0 |
| app | 6.182 | 1.151 | 9 / 2 | 0 / 0 |
| labs/infra/fake-gateway | 40 | 0 | 0 / 0 | 0 / 0 |
| labs/infra/platform-fixtures | 23 | 26 | 0 / 0 | 0 / 0 |
| **Total** | **6.287** | **1.177** | **11 / 2** | **0 / 0** |

Los totales incluyen las omisiones: 7.464 casos reportados, 7.451 ejecutados. Los demás
módulos del reactor no declaran tests propios. Entre los casos aprobados: FlywaySchemaTest
(4), GatewayEconomicUpgradeIT (4), AllocationReplayIsolationIT (6), EconomicLedgerIT (36),
GatewayPhysicalAccountingIT (29), GatewayBudgetConcurrencyIT (11),
CalibrationVerificationFlowIT (7) y MyKeysAndCourseSetupIT (6).

Omisiones individuales por entorno, sin exclusiones nuevas:

- RagAlertsPromtoolTest (1): el bash resuelto por JVM no dispone de Docker; script directo
  con Git Bash aprobado por separado, sin afirmar que ese JUnit pasó.
- ModerationCorpusGateTest (2), ModerationCorpusReportTest (1) y
  ModerationSeverityCalibrationGateTest (2): no hay respuestas grabadas de los proveedores.
- ModerationProviderRecorderTest (2): faltan las variables de API keys de grabación.
- ModerationReplayGeneratorTest (1): MODERATION_REPLAY_GENERATE no habilitada.
- OnnxTextEmbedderRealModelTest (2 unitarias) y RagQualityCalibrationIT (2 IT): falta
  LLM_ONNX_LOCAL_MODEL_PATH. No se inventó modelo ni se solicitó un secreto.

Logs reproducibles locales `g03-consumos-final-3-{compile,verify,jacoco-report,jacoco-check}.log`
en el directorio administrativo Git del worktree. Reportes app en target/surefire-reports,
target/failsafe-reports y target/site/jacoco. No se versionan binarios ni logs con datos de tests.
El script separado conserva `g03-consumos-promtool.log`.

Revisión final: sin cambios en SQL/Flyway, pom/dependencias, contratos OpenAPI/AsyncAPI,
configuración productiva, reglas de calidad ni AGENTS/CLAUDE. Cobros, observación, protección
y recuperación continúan OFF por defecto. Sin push, PR publicada, merge, Taiga ni servidor.
La rama queda preparada para publicación y revisión humana del alcance técnico; no certifica
cobro comercial, E2E integrado ni despliegue sobre el historial divergente de Picco.

Al cierre #194 y #216 seguían abiertas con los HEAD registrados al iniciar; #218 seguía
abierta y avanzó a `3e2f83fadd2fdaa15c502848c518d562a813b9bc` sin ingresar en develop.
No se importan sus ramas. Si se integran antes que este incremento, reevaluar la base,
especialmente el parser compartido con #194, y validar el estado resultante.

Comandos oficiales, secuenciales desde raíz, sin Maven simultáneos sobre el mismo target:

```powershell
git diff --check
.\mvnw.cmd -B clean compile
.\mvnw.cmd -B clean verify '-Dintegration=true'
.\mvnw.cmd -B jacoco:report
.\mvnw.cmd -B -pl app jacoco:check@check
```

Checkstyle/PMD deben ejecutar con el baseline versionado y sin cambios de reglas/exclusiones.
Toda omisión se declara; Promtool directo, si procede, se distingue del JUnit omitido en Windows.
PostgreSQL/Flyway se ejecutan solo en Testcontainers efímeros. No tocar bases compartidas ni
extrapolar compatibilidad con el historial divergente informado del servidor de Picco.

### Trazabilidad del alcance, sin cambio de Taiga

| US / tareas de referencia | Aporte técnico / pendiente que no se cierra artificialmente |
|---|---|
| #7903, #7915/#7917/#7918 | Repartos/atomicidad, mínimos y concurrencia; #7914 política y #7916/#7919 contrato de agotamiento siguen externos |
| #9837, #9846–#9856 | Registro físico canónico, Moderación y refinamiento académico; no atribuir llamadas fuera de la frontera instrumentada |
| #9838, #9857–#9861 | Tokens parciales/desconocidos, subtotal físico y snapshots; no inventar precios ni campos públicos C1 |
| #9839, #9862–#9866 | Ledger conservado, evidencia válida independiente de precio, fencing/replay; activación comercial pendiente |
| #9840, #9867–#9871 | Recuperación opt-in y regresión resiliencia/credenciales; no duplicar el breaker de Picco |
| #9841, #9872–#9877 y #9885 | Pruebas/docs y conexión técnica previa preservada; ninguna migración nueva |
| #9842, #9878–#9882 | #190 y #211 ya mergeadas; cierre de este incremento necesita su propia evidencia |
| #9843, #9883/#9884/#9886/#9887 | Fail-fast y contexto técnico; pagador/tarifa/unidad/agotamiento sin aprobación |
| #9844, #9888–#9892 | Atribución, reportes/observabilidad y protección; F5/G177 y contrato público C1 sin decisión |
| #8172, #8179–#8185 | Matriz de integración y regresiones; E2E/FE/seguridad compartidos, no asignación automática a Francisco |

S1 no autorizada, C1 no publicada y privacidad OFF se conservan. #194 requiere revalidar su
integración con la frontera del parser; no se copian sus cambios de eventos. Picco mantiene
ownership de Vault/keys/modelos y regularización del servidor. Franco/Lucho coordinan E2E,
capability/menú, consumidor LLM_BUDGET_ALERT y semántica futura de calidad económica.

### Propuesta de una única PR — publicación humana

Título: **fix(gateway): cerrar consumos y economía durable sin habilitar cobros (G03/S03)**.
Base: develop. Rama: feature/s03/llm-s03-h9844-cierre-consumos-economia.
Resultados del incremento en la tabla definitiva anterior; no usar números históricos de #211.

#### Description

- Aísla la idempotencia de repartos por cohorte, preservando replays históricos comprobables
  y rechazando los ambiguos sin reaplicar operaciones ni reescribir historial.
- Completa observación física de Moderación LIVE/QUEUE/BATCH, snapshot de modo IA, uso parcial
  y correlación de 200 caracteres; mantiene una sola escritura por intento.
- Refina evidencia de Calibración mediante su parser existente; VALID técnico no implica precio
  conocido y ningún cargo se confirma sin un ganador validado.
- Valida activación al arranque, hace explícita la cota timeout/lease y separa protección de
  compromisos de nuevas admisiones. Recuperación técnica opt-in sin reenvíos ni devoluciones.
- Conserva el snapshot de modo IA en replays legítimos, cubre UNKNOWN/SQL NULL y rechaza
  recovery ON sin infraestructura de scheduling. No modifica el routing de Moderación.
- Preserva tokens conocidos ante reportes vacíos/parciales, completa la métrica en finish
  sin duplicarla y cubre el empate de asignaciones en el reporte de usuarios.
- Consolida pruebas, runbook, arquitectura y matriz de integración con Back Office.

#### Related Issue

Épica Taiga 170; referencias propias 7903, 9837–9844 y tareas identificadas en esta matriz.
No son números de issues GitHub ni instrucciones de cierre automático. Taiga no se modifica.

#### Motivation and Context

Evitar replay entre cohortes, pérdida de registro al activar observación, confirmaciones con
evidencia insuficiente y pérdida de protección al apagar admisión. Reutiliza #190/#205/#206/#211,
sin otra autoridad económica ni duplicar el trabajo de Picco. No modifica eventos/contratos
de Calibración; coordinar archivos compartidos con #194 antes de integrarla.

#### How Has This Been Tested?

Pruebas focalizadas de reparto PostgreSQL, adaptadores HTTP, configuración, evidencia, ledger,
recuperación y seguridad existente; gate completo y cobertura en el apartado definitivo de esta
matriz. Testcontainers efímeros para SQL/Flyway/concurrencia; omisiones identificadas por entorno.
No se prueban proveedores con secretos reales ni servidores de producción.
Gate vigente sobre `36577a066`: clean compile, clean verify -Dintegration=true, Checkstyle, PMD y
JaCoCo report/check aprobados. 6.291 unitarias + 1.184 IT, cero fallos/errores y 13 omisiones
de entorno declaradas. App: instrucciones 93,956605 %, líneas 94,069639 %, ramas 82,985029 %.
El commit posterior contiene únicamente esta evidencia documental.
La corrección autorizada del fixture aísla el scheduler de verificación de sus workers manuales;
no modifica aserciones ni código productivo.

#### Scope and Deployment

Sin migraciones nuevas/históricas modificadas, dependencias, OpenAPI/AsyncAPI ni flags activos
por defecto. No se publican S1 (ADMIN humano en usage/calls) ni C1 (calidad en DTO públicos).
Sin políticas comerciales, pagadores, tarifas, aperturas o cargos productivos inventados.
Servidor de Picco con historial divergente: despliegue NO acreditado; requiere coordinación.
E2E Gateway/Back Office pendiente de entorno y responsables; código y tests locales independientes.

#### Checklist

- Revisión propia, documentación, pruebas y cobertura comprobadas en la tabla final.
- No marcar dependencias externas/E2E como resueltas sin evidencia.
- La generación javadoc:javadoc no forma parte del gate ejecutado: no marcar esa casilla del
  template como aprobada si no se ejecutó. Los Javadoc fuente se verifican por Checkstyle.
- Push, apertura de PR y merge exclusivamente humanos; sin cambios en Taiga ni producción.

## Corrección de PR #211 — V157 y evidencia del HEAD final

El merge remoto `22be77080aaa7743fc78c81209eb5562e7e1d2f7` incorpora develop
`6ad82497a36ca5b6bf8f68b69d3ecf18988b3eb4`, incluidos RAG #210, Tutor #209 y M2M/consumo
#215. No es un cambio solo documental. La validación anterior de ce5d77b/72c9ea3 no
acredita este árbol: **no se presenta como gate vigente de #211**.

El worktree se actualizó por fast-forward limpio desde a24129bcc, preservando los commits
propios y el merge remoto. AGENTS.md y CLAUDE.md no cambiaron. #210 está mergeada; su
dependencia de código no sigue abierta. Se conserva el riesgo no resuelto del servidor
persistente de Picco: su historial divergente no se valida con Testcontainers.

La ampliación de ambos request_id a 200 caracteres fue aprobada explícitamente por el
usuario en el plan ejecutado (§4.8), incluida la siguiente versión libre. En esta corrección
se renumera V155 a **V157**, conforme a la observación presentada por el usuario: develop
ya aplicaría V156 antes de nuestro incremento. V157 estaba libre en develop y no aparece
en las otras PR abiertas #194/#216. El hash del contenido SQL no cambia:
`f9fb73a02dc51268e8cf0f5a3e5d10c4176777f3`. No se añade DDL distinto del ya autorizado.

Las nuevas pruebas de upgrade cubren V152/V154/V156→V157, con outOfOrder apagado,
historial/checksums conservados y orden 153,154,156,157. También comprueban la restricción
page_type y el índice de idempotencia de RAG #210. La reproducibilidad limpia conserva
fingerprint/checksums y el salto histórico V43→V50; el inventario se deriva de los archivos
SQL y se compara exactamente con lo aplicado, sin fijar la última versión ni omitir pruebas.

Compartidos con #194 aún abierta: RealCalibrationExecutor.java y su test. La simulación
`git merge-tree --write-tree --name-only HEAD origin/feature/contrato-eventos-calibracion`
(HEAD 22be770, #194 en 02de4fec18bdd4663c5634f85db598cbadaabedc) los auto-combinó, sin
conflicto textual en esos dos archivos. La simulación completa sí terminó con conflictos
en ClientCredentialsCourseServiceTokenProvider.java, su test y tpi-integration.yml, por
divergencias de esa rama con develop. No es un merge aplicado ni acredita compatibilidad
funcional: quien integre #194 debe actualizarla y revalidar los contratos/contexto de
Calibración. No se modifica ni importa esa rama, ni se resuelven sus conflictos desde #211.

Una base persistente que aplicó nuestra V155 tampoco se declara compatible por renombrar
el archivo. Falta inventario y plan específico de ese entorno; no se consultan servidores,
no se usa repair/outOfOrder ni se edita flyway_schema_history. Ambos flags siguen OFF.

Validación focalizada: BUILD SUCCESS, 4 min 24 s, cuatro FlywaySchemaTest y cuatro
GatewayEconomicUpgradeIT, sin fallos, errores u omisiones. Incluye bases efímeras limpias,
upgrades desde V145/V152/V154/V156 y V156→V157 con una sola migración, manteniendo filas,
checksums, ancho previo 128 y posterior 200, rechazo de 201 y la cadena RAG/Tutor integrada.
El primer gate sobre `6ae83de4ca13d843b611f09a696d637ba9a58fa7`, base 6ad82497a, aprobó:
clean compile (1 min 08 s), clean verify con integración (34 min 44 s, diez módulos),
Checkstyle/PMD, jacoco:report (17,806 s) y jacoco:check@check (6,942 s). Ejecutó 6.265
unitarios y 1.162 IT, cero fallos/errores, once y dos omisiones respectivamente. Cobertura
app: instrucciones 93,936237 % (172.218/183.335), líneas 94,048260 % (33.168/35.267),
ramas 82,845124 % (10.832/13.075). Promtool directo con Git Bash aprobó (exit 0), separado
del JUnit omitido. Logs `g03-pr211-v157-final-*` y `g03-pr211-v157-promtool.log`.

Al comprobar el remoto al finalizar, develop había avanzado a
`3ae40ec8581cdb05430bb0277a9b7df127b1e9d9` con #217 (Tutor/material RAG). Sus ocho archivos
incluyen Java y tests reales, no migraciones ni AGENTS/CLAUDE. Para no repetir la atribución
incorrecta de evidencia antigua, se integró sin conflictos mediante el merge local
`036a97457f2654d4c989608a0a2a426a2452cb57`, sin editar la implementación ajena. Se preserva
el gate verde anterior, pero no se usa para acreditar ese nuevo árbol. V157 sigue libre
respecto de develop. La validación definitiva posterior a #217 se registra a continuación;
el body distingue validación local de código todavía no publicado.

### Gate definitivo posterior a #217 — 2026-10-17

HEAD técnico validado: `d1b1bc407247058c2d27268d587a14b1c3a7f888`.
Base: `3ae40ec8581cdb05430bb0277a9b7df127b1e9d9`, confirmada de nuevo mediante
`git ls-remote` después del gate. Los cambios de cierre posteriores son documentación,
no código ni tests. Esta evidencia sustituye los cortes anteriores para la revisión actual.

| Control | Resultado definitivo |
| --- | --- |
| `git diff --check` | Aprobado, antes y después del gate |
| `.\mvnw.cmd -B clean compile` | BUILD SUCCESS, diez módulos, 1 min 08 s |
| Pruebas focalizadas posteriores a #217 | 50 unitarios aprobados: GatewayLogicalInvocationTest 5, TutorInteractionServiceCoverageTest 25, TutorMaterialLayerTest 14 y TutorRagContextServiceTest 6; cero fallos, errores u omisiones; 1 min 33 s |
| `.\mvnw.cmd -B clean verify '-Dintegration=true'` | BUILD SUCCESS, diez módulos, 35 min 11 s; finalizó 2026-10-17 20:22:29 -03:00 |
| Checkstyle y PMD | Aprobados por el ciclo oficial; reglas, exclusiones y umbrales intactos |
| `.\mvnw.cmd -B jacoco:report` | BUILD SUCCESS, 22,368 s |
| `.\mvnw.cmd -B -pl app jacoco:check@check` | BUILD SUCCESS, 8,529 s; finalizó 20:23:11 -03:00; umbral de instrucciones 90 % satisfecho |
| `bash scripts/validate-rag-alerts.sh --skip-exit-code=77` | SUCCESS, exit 0, ejecutado directamente con Git Bash sobre este árbol |

Conteos obtenidos de los XML del `clean verify` definitivo; «casos» incluye las omisiones:

| Suite | Casos | Fallos | Errores | Omitidos |
| --- | ---: | ---: | ---: | ---: |
| Unitarios app | 6.161 | 0 | 0 | 9 |
| Unitarios demás módulos | 105 | 0 | 0 | 2 |
| **Unitarios reactor** | **6.266** | **0** | **0** | **11** |
| IT app | 1.136 | 0 | 0 | 2 |
| IT platform-fixtures | 26 | 0 | 0 | 0 |
| **IT reactor** | **1.162** | **0** | **0** | **2** |

Cobertura `app/target/site/jacoco/jacoco.xml`: instrucciones **93,937626 %**
(172.260/183.377), líneas **94,049779 %** (33.177/35.276), ramas **82,842725 %**
(10.835/13.079). El umbral obligatorio de instrucciones no se cambia; no se afirma 90 %
de ramas.

El gate incluye los cuatro FlywaySchemaTest y cuatro GatewayEconomicUpgradeIT aprobados,
además de EconomicLedgerIT (34), GatewayPhysicalAccountingIT (23), MyKeysAndCourseSetupIT
(6), CalibrationAssignmentConnectionIT (2) y CalibrationPhysicalAccountingIT (2).
La cadena conjunta de #210 y V156→V157 queda validada en PostgreSQL efímero; ya no es una
dependencia de código pendiente. No demuestra compatibilidad con historiales divergentes.

Omisiones individuales conservadas: RagAlertsPromtoolTest (1), ModerationCorpusGateTest (2),
ModerationCorpusReportTest (1), ModerationProviderRecorderTest (2),
ModerationReplayGeneratorTest (1), ModerationSeverityCalibrationGateTest (2),
OnnxTextEmbedderRealModelTest (2) y RagQualityCalibrationIT (2). Requieren herramientas,
corpus/opt-in o modelo ONNX no disponibles en ese recorrido. Promtool directo sí aprueba;
el JUnit omitido en Windows no se presenta como aprobado. El único dumpstream Surefire
registra el mensaje nativo SKIP de ese script; no hubo dumps Failsafe ni errores de tests.

Logs preservados fuera del árbol versionado en el directorio Git del worktree:
`g03-pr211-post217-compile.log`, `g03-pr211-post217-focused.log`,
`g03-pr211-post217-verify.log`, `g03-pr211-post217-jacoco-report.log`,
`g03-pr211-post217-jacoco-check.log` y `g03-pr211-post217-promtool.log`.

Límite de publicación: los commits corregidos están locales; el remoto observado al cerrar
el gate seguía en `22be77080aaa7743fc78c81209eb5562e7e1d2f7`. El agente no hace push.
El autor debe publicar y confirmar V157 en el diff remoto, ejecutar/revisar CI y obtener
aprobaciones antes del merge. No se declara listo para desplegar sobre bases que aplicaron
la antigua V155 o el historial divergente de Picco. Permanecen pendientes la coordinación
con #194, el riesgo F5 del lease ante retries largos y las decisiones comerciales; no se
activan cargos para sortearlas.

## Evidencia histórica anterior al merge 22be770 — V155

Este corte solo describe el árbol ce5d77b y su documentación a24129bcc, antes de incorporar
develop 6ad82497a. Sus referencias a PR pendientes/numeraciones son históricas; no son el
estado actual ni un body vigente para la PR #211.

Develop actualizado: `72c9ea3644d35b2086eca03c161514fb79f96c43`, merge aprobado de #206
con HEAD `ab672a0b34d28f4735fdab1830bbc3a43536b0c7`. Se verificó al finalizar el gate
anterior y se rebasaron los nueve commits sin conflictos. #206 no agrega migraciones.
La migración definitiva propia es V155; la coordinación por V153–V154 se detalla debajo.
No se tomó la rama de Picco directamente.

La corrección de idempotencia ante un secreto distinto responde 422 en #206. También
incorpora subcalibración propia por desafío con herencia del curso; ambas implementaciones,
su contrato OpenAPI y sus pruebas se preservan. No pertenecen al diff propio del Gateway.

La revisión posterior conecta observación física por cada intento de CalibrationProviderAdapter,
incluidos los retries 429 de Picco, sin otra reserva GatewayBudgetPort ni cargo lógico.
La respuesta cruda conserva UNKNOWN (uso/costo pueden ser conocidos); no se certifica su
validación académica. Los errores HTTP conocidos conservan FAILED y Vault antes del envío
no genera consumo. El worker abre una correlación técnica nueva por ejecución y restaura
el MDC incluso ante excepción. request_id es runId; no se presenta como el request HTTP
original, que no está persistido en la cola. La cohorte conocida viene de la ejecución;
el usuario desconocido sigue NULL, nunca se deduce desde el dueño de la key.

El gate sobre la base anterior no sustituye el resultado definitivo siguiente.

Validación focalizada posterior al rebase: 49 unitarios aprobados sin omisiones, incluyendo
las correcciones de #206 y el contexto de Calibración; luego siete casos de
CalibrationProviderAdapterTest aprobados (incluido OFF sin acceso económico), dos de
CalibrationPhysicalAccountingIT PostgreSQL aprobados y Checkstyle/PMD aprobados. Estas
selecciones se solapan y no se suman como casos distintos.

### Resultado definitivo — 17/10/2026, 02:19 ART

HEAD técnico validado: `ce5d77b51de11dfa2593514d345866e0796df58b`, rama única
`feature/s03/llm-s03-h9843-cierre-ai-gateway`. Los cambios posteriores a ese HEAD son
solo documentación de resultados. Base remota verificada nuevamente al finalizar:
`72c9ea3644d35b2086eca03c161514fb79f96c43`, ancestro de esta rama; sin conflictos de rebase.
#190, #205 y #206 están mergeadas; #210 y #209 siguen abiertas. No se creó una PR ni se
publicó la rama. Los contratos, las reglas de calidad y la configuración productiva
permanecen intactos; no se encontraron patrones de credenciales en las líneas agregadas.

| Control sobre V155 | Resultado real |
|---|---|
| `git diff --check` e inspección contra origin/develop | Aprobados; sin migraciones aplicadas editadas ni cambios OpenAPI/AsyncAPI |
| `.\mvnw.cmd -B clean compile` | BUILD SUCCESS; diez módulos, 37,048 s |
| `.\mvnw.cmd -B clean verify '-Dintegration=true'` | BUILD SUCCESS; diez módulos, 18 min 53 s; terminó 02:18:58 ART |
| Checkstyle / PMD en el ciclo oficial | Aprobados; reglas, exclusiones y umbrales sin cambios |
| `.\mvnw.cmd -B jacoco:report` | BUILD SUCCESS, 8,851 s |
| `.\mvnw.cmd -B -pl app jacoco:check@check` | BUILD SUCCESS; todos los checks cumplidos, 3,146 s |
| Unitarios del reactor | 5.973 casos; cero fallos/errores; once omitidos. App: 5.868, nueve omitidos |
| Failsafe del reactor | 1.122 IT; cero fallos/errores; dos omitidas. App: 1.096; fixtures: 26 aprobadas |
| Cobertura app, instrucciones | 93,7463 %: 166.829/177.958; mínimo 90 % intacto |
| Cobertura app, líneas / ramas | 93,8495 %: 32.135/34.241; 82,3384 %: 10.345/12.564 |

En total son 7.095 casos contabilizados, trece omitidos y 7.082 aprobados. Los subconjuntos
siguientes están incluidos en esos totales, no se suman nuevamente:

| Subconjunto final | Casos aprobados, sin omisiones |
|---|---|
| FlywaySchemaTest | 4; esquema limpio reproducible, inventario exacto y checksums |
| EconomicLedgerIT / GatewayPhysicalAccountingIT | 34 / 23; concurrencia, fencing, replay, failover y una autorización por intento |
| GatewayEconomicUpgradeIT | 2; V145→V155 y V152→V155 aislados, conservación de filas/historial, límite 200/201 |
| CalibrationPhysicalAccountingIT | 2; retries 429 físicos separados sin otra reserva lógica/operativa; Vault sin envío |
| CalibrationAssignmentConnectionIT | 2; pool aislado de una conexión, repetición y error transaccional |
| AiConsumptionRepositoryIT | 9; consumo físico, subtotales conocidos y tokens parciales |
| Compatibilidad #182/curso/Vault | 17: VaultSecretStoreIT 3, CourseProviderModelsIT 4, CredentialFlowIT 2, ProviderCredentialAdminIT 4, ProviderCredentialVaultSchemaIT 4 |
| MyKeysAndCourseSetupIT / GatewayKeyAttributionTest | 6 IT / 3 unitarios; compatibilidad con el incremento de Picco |

Las suites que fallaban por agotamiento del pool aprobaron sin ampliar pools ni alterar sus
condiciones: persistencia de Calibración/subcalibración, Moderación, Golden Sets, evaluación,
recuperación, RAG y la competencia de subcalibraciones. La reproducción roja independiente
y la corrección JDBC autorizada se preservan más abajo; no se descartaron los gates fallidos.

Omisiones del gate: RagAlertsPromtoolTest (1, Bash del entorno Windows), corpus gate de
Moderación (2), corpus report (1), grabadores de proveedores (2), generador replay (1),
calibración de severidad (2), OnnxTextEmbedderRealModelTest (2) y RagQualityCalibrationIT
(2). Los casos de corpus/recorder requieren respuestas grabadas, claves reales o activación
explícita; ONNX requiere el archivo de modelo. No se agregaron omisiones ni se aportaron
credenciales reales para forzarlos. El dumpstream de Surefire solo contiene el aviso nativo
SKIP de Promtool; no hubo dumps Failsafe ni cierre forzado de su fork.

Para distinguir la omisión JUnit de la regla RAG realmente probada, se ejecutó sobre este
árbol el script canónico con Git Bash:
`& 'C:/Program Files/Git/bin/bash.exe' scripts/validate-rag-alerts.sh --skip-exit-code=77`.
Resultado: **SUCCESS, exit 0**. No equivale a convertir en aprobado el JUnit omitido.

La selección focalizada previa de V155 omitió los cuatro FlywaySchemaTest por faltar
`-Dintegration=true`; solo acreditó dos IT de upgrade. No se presenta esa selección como
gate Flyway completo: los cuatro casos sí corrieron y aprobaron en el verify definitivo.

Evidencia local no versionada en `git rev-parse --absolute-git-dir`: logs
`g03-v155-final-compile.log`, `g03-v155-focused-flyway.log`, `g03-v155-final-verify.log`,
`g03-v155-final-jacoco-report.log`, `g03-v155-final-jacoco-check.log` y
`g03-v155-promtool.log`. Los intentos anteriores y los reportes preservados permanecen allí.
No eliminar ese worktree/metadata sin conservar la evidencia necesaria; revisar/redactar
logs antes de compartirlos. La evidencia portable es esta matriz y los comandos reproducibles.

**Recomendación:** núcleo listo para revisión técnica de una única PR contra develop,
con observación/cobros OFF y funciones vacías. No es habilitación comercial ni autorización
de despliegue. #210 debe integrarse antes de desplegar V155 y falta probar esa cadena
conjunta; el servidor divergente de Picco sigue sin compatibilidad acreditada. F5, pagador,
tarifa, unidad, agotamiento y aperturas históricas continúan pendientes de sus responsables.

### Coordinación Flyway con RAG #210: V155

La revisión focalizada de archivos de las ocho PR abiertas encontró una colisión no
presente en develop: [#210](https://github.com/2026-P4-BE/tpi-llm/pull/210), HEAD
`144a317e1e3f4ddd86d0b744839040c0b13bf213`, contiene V153__rag_chunks_page_type_not_blank.sql
y V154__rag_benchmark_run_idempotency.sql. Ninguna de las otras siete PR listadas incluía
migraciones y V155 estaba libre. Develop volvió a verificarse en 72c9ea364, hasta V152.

El usuario eligió expresamente **V155 y coordinar #210 antes del despliegue**. Se renombra
únicamente nuestra V153 local a V155, sin alterar SQL; no se modifica/importa #210, ni se
usan repair, outOfOrder o cambios de historial. Esta rama nunca fue publicada y las bases
utilizadas por el agente fueron Testcontainers efímeros, no servidores persistentes.
No se presume por ello compatibilidad con el servidor divergente anterior de Picco.

El verify de V153 sobre `af65cbfd37e26fe456023104d22f3c2ad1e8fe67` fue interrumpido mediante
Ctrl+C de su propia sesión tras la decisión: no es un gate aprobado. Antes del corte habían
aprobado los 5.868 unitarios de app (nueve omitidos), las IT de no fuga y observación de
Calibración, las 34 de EconomicLedgerIT, las 23 de GatewayPhysicalAccountingIT y las dos de
GatewayEconomicUpgradeIT. Se preservaron sus reportes/log y no se mataron procesos ajenos.

El inventario estricto de Flyway de esta rama termina 149,150,151,152,155. Los saltos
153–154 representan esa dependencia aún no integrada, no SQL de RAG copiado ni validado.
Las pruebas locales limpia/V152→V155 acreditan nuestra ampliación aislada; **no autorizan
desplegar V155 antes de RAG**. Tras integrar #210 hay que actualizar contra develop,
comprobar el inventario conjunto 153/154/155 y validar su upgrade antes del despliegue.
No se afirma completo ese escenario conjunto con los resultados de esta rama.

Otra concurrencia observada: #209 abierta toca TutorInteractionService y su configuración.
No se importa ni se reimplementa ese fallback; si ingresa a develop antes del cierre,
corresponde rebase y revisión de los puntos compartidos.

### Fuga JDBC heredada: reproducción y corrección autorizada

El primer `clean compile` posterior a #206 aprobó los diez módulos (1 min 09 s).
El `clean verify -Dintegration=true` terminó en fallo a los 32 min 06 s: app ejecutó
5.868 unitarios sin fallos/errores y nueve omisiones; Failsafe ejecutó 1.094 IT con
17 fallos, 18 errores y dos omisiones. Checkstyle y PMD aprobaron. Se conservaron los
reportes y el log completo; no se acredita cobertura ni cierre con ese resultado.

La investigación encontró que ChallengeCalibrationAssignmentRepository.jdbcArray abría
una conexión cruda sin devolverla al pool. Las llamadas de CalibrationPersistenceIT y
ChallengeSubcalibrationIT agotaban progresivamente la capacidad del contexto compartido.
Un IT nuevo con PostgreSQL efímero y un pool aislado de una conexión reprodujo el defecto
antes de cambiar producción: la primera llamada falló con active=1 e idle=0 al solicitar
una segunda conexión. No se alteró el pool general ni se omitieron pruebas.

El usuario autorizó expresamente esta corrección acotada: migrate utiliza ConnectionCallback
de JdbcTemplate, crea el array en la misma conexión transaccional, cierra el statement y
libera el array en finally. Se conserva exactamente el SQL, incluida la exclusión de
subcalibraciones propias de #206. No cambia esquema, contrato ni política de Calibración.
La regresión PostgreSQL cubre diez llamadas consecutivas con retorno al pool y un error
SQL en transacción de solo lectura, comprobando liberación posterior. La selección aprobó
27 IT sin fallos, errores ni omisiones: dos de no fuga, seis de CalibrationPersistenceIT,
cuatro de ChallengeSubcalibrationIT, ocho de ModerationResponseCompletionIT, seis de
PublishedEvaluationPersistenceIT y uno de SubcalibrationUniquenessIT. Checkstyle detectó
el índice JDBC literal como número mágico; se reemplazó por una constante con nombre.
La repetición de Checkstyle/PMD aprobó (38,868 s), sin alterar reglas. Corrección y
regresión: commit `e4d471450`. El gate definitivo de V155 registrado arriba es posterior
a esta corrección y conserva todos los controles.

La compilación limpia de ese código aprobó los diez módulos (37,196 s). La siguiente
ejecución completa se detuvo en Surefire (5 min 32 s): 5.868 casos de app, cero fallos,
un error y nueve omisiones. El unitario de migrate seguía simulando JdbcTemplate.update,
por lo que el callback nuevo devolvía NULL en el mock. No es evidencia de una fuga nueva
ni permitía omitir esa prueba. Se adaptó el unitario para ejecutar ConnectionCallback y
comprobar la consulta completa, los tres parámetros, el resultado y el cierre del
statement/array; el caso vacío comprueba que tampoco se ejecute el callback.
La repetición focalizada aprobó sus seis unitarios sin fallos, errores ni omisiones
(52,717 s); el verify definitivo de V155 es posterior a esa adaptación.

### Riesgo heredado de cuota operativa tras #206 (F5)

Por lectura de CalibrationQuotaReservation.reserve, el lease permanece en `90 s × casos + 60 s`.
CalibrationProviderAdapter ahora permite hasta cuatro despachos por caso y esperas
de 15/30/60 s con su configuración por defecto. Ese horizonte puede superar el lease.
GatewayBudgetRepository.expireHeldReservations cambia HELD a EXPIRED y consume solo actualiza
HELD; por tanto una corrida larga puede finalizar después de vencer su reserva operativa.
Es una inferencia respaldada por esos caminos, no un escenario reproducido en un servidor.

Se preserva la autoridad/política de #177, como exige el alcance: no se ajustaron leases,
importes, retries, cuotas ni su liquidación, ni se añadió otra reserva. Picco y F5 deben acordar
si corresponde ampliar el lease, renovarlo o acotar la corrida y cubrir esa carrera. Es riesgo
del baseline ya mergeado, no del ledger lógico de #190; el incremento de observación no lo
resuelve y sus gates verdes no acreditan esa garantía. Debe ser visible en la revisión y antes
de declarar completo el control presupuestario de Calibración o habilitar economía real.

## Corte previo al rebase de #206 — 16–17/10/2026

Base: develop `9f4f2629bd0da445c62e1aa82ac526381a905497`, con #190 y #205 mergeadas.
En este corte #206 todavía estaba abierta; no se importó su rama. El estado actual figura
arriba. La evidencia de #190 conservada más abajo también es histórica.

El incremento conecta la operación principal de Tutor al ledger canónico mediante una política
interna explícita (sin implementación productiva), comparte la autorización con la sesión física,
protege compromisos administrativos opt-in y separa rechazos pre-despacho del breaker.
V153 amplía solamente los dos request_id a VARCHAR(200). No cambia contratos públicos ni SQL aplicado.

Validaciones focalizadas: los 109 unitarios del corte inicial aprobaron; la selección posterior
de 95 pruebas (incluyendo sesión lógica, rechazo sin correlación, consumidor y streaming)
también aprobó sin omisiones. Checkstyle y PMD aprobaron tras las correcciones propias.
La primera selección PostgreSQL encontró un adaptador
final no proxyable y una comparación de historial que omitía la fila de versión NULL; ambas
causas fueron corregidas sin cambiar reglas ni migraciones aplicadas. La repetición secuencial
aprobó: 68 IT, cero fallos, errores u omisiones (2 min 49 s): EconomicLedgerIT 34,
GatewayPhysicalAccountingIT 23, GatewayEconomicUpgradeIT 2 y AiConsumptionRepositoryIT 9.
Incluye el esquema completo hasta V153 y los upgrades V145→V153 y V152→V153 conservando
datos/checksums, request_id de 200 caracteres, una reserva con tres intentos físicos, pérdida
de acknowledgement, liberación sin exposición, carrera de asignación/reserva y USER reutilizada
entre cursos/rotada sin confundir la key GLOBAL del mismo proveedor. No prueba un servidor real.

Comando focalizado PostgreSQL (desde la raíz, sin otra corrida Maven concurrente):

```powershell
.\mvnw.cmd -B -pl app -am test-compile failsafe:integration-test failsafe:verify '-Dintegration=true' '-Dit.test=EconomicLedgerIT,GatewayPhysicalAccountingIT,GatewayEconomicUpgradeIT,AiConsumptionRepositoryIT' '-Dfailsafe.failIfNoSpecifiedTests=false'
```

Primer gate completo sobre base 9f4f2629b: `clean compile` aprobó los diez módulos (59,781 s).
`clean verify -Dintegration=true` falló a los 7 min 55 s: 5.846 unitarios de app, un fallo,
cero errores y nueve omisiones; no llegó a Failsafe ni a los módulos posteriores a app.
La única aserción fallida era el inventario final de FlywaySchemaTest, que todavía esperaba
V148 incluso en origin/develop aunque #205 ya incorporó V149–V152. Se actualiza el inventario
exacto hasta V153, conservando la igualdad entre dos bases limpias, checksums, fingerprint y
el salto intencional; no se quita ni flexibiliza ninguna validación. Se repite primero la
clase focalizada y luego el gate completo. Las métricas de ese intento no son evidencia final.

La repetición focalizada de FlywaySchemaTest aprobó sus cuatro pruebas, sin fallos, errores
u omisiones (2 min 26 s); conserva la comprobación de dos esquemas limpios idénticos.

RagAlertsPromtoolTest quedó omitida por el Bash del entorno Windows. El script canónico
ejecutado directamente con `C:/Program Files/Git/bin/bash.exe scripts/validate-rag-alerts.sh
--skip-exit-code=77` aprobó (`SUCCESS`, exit 0); es evidencia adicional, no una aprobación
del caso JUnit omitido. El dumpstream solo recoge la salida nativa del mensaje SKIP.

Segundo gate completo de este corte: **BUILD SUCCESS, exit 0**, diez módulos, 34 min 55 s.
Unitarios del reactor: 5.951, cero fallos/errores, once omitidos; app incluye 5.846 con nueve
omisiones. Failsafe: app 1.086 (dos omitidos), fixtures 26 aprobados; total 1.112 IT, cero
fallos/errores y dos omisiones. Checkstyle/PMD aprobaron sin cambiar reglas. No hubo dumps
Failsafe ni avisos de cierre forzado. `jacoco:report` y `-pl app jacoco:check@check` aprobaron.
Cobertura app: instrucciones 93,7154 % (165.403/176.495), líneas 93,8254 % (31.880/33.978),
ramas 82,2733 % (10.271/12.484), umbral de instrucciones 90 % intacto. Este corte corresponde
al HEAD anterior al rebase `97ee36990e4898dbbf51908b1bbb2bf580a3e472` sobre base 9f4f2629b,
no al resultado final después de #206.

Una repetición de IT coincidió por error con otra recompilación Maven del mismo target y
produjo NoClassDefFoundError; no acredita una regresión funcional ni una aprobación. Se
repite secuencialmente. Las pruebas de streaming detectaron además una regresión propia
en la extracción del helper (ID solicitado frente a ID recuperado), corregida preservando
el comportamiento anterior; la selección de 95 pruebas es posterior a esa corrección.

No se habilitaron observación ni cobros, no se consultaron bases persistentes y no se publicó la rama.
El servidor divergente de Picco sigue sin compatibilidad de despliegue acreditada.

## Trazabilidad del alcance actual

| Referencia | Aporte técnico de este cierre | Límite para cierre funcional |
|---|---|---|
| #9837/#9838, #9856/#9861 | Sesión canónica compartida; tokens parciales, USER reutilizada, failover sin doble fila | Precio desconocido sigue NULL; no facturación comercial |
| #9839/#9866 | Conexión al núcleo existente, replay sin despacho, confirmación/fencing | Apertura histórica y política aprobada ausentes |
| #9840/#9871 | Vault/pre-despacho sin penalizar breaker, devolución HALF_OPEN | No reimplementa breaker por key de Picco |
| #9841 | V155 y pruebas de upgrade; documentación canónica | #210 antes de desplegar; sin certificar bases divergentes |
| #9843/#9884/#9885/#9886 | Contexto e identidad principal de Tutor, puerto de política y ejecución protegida | No habilita una política de pagador, tarifa, unidad o agotamiento |
| #9844/#9889/#9892 | Atribución y diagnóstico pre-despacho; streaming | #9890/#9891 requieren acuerdo F5/#177 |
| #7903 | Piso administrativo bajo lock común y pruebas de concurrencia | #7914–#7919 no se consideran íntegramente terminadas |
| #10114 | Integración local PostgreSQL y compatibilidad de Picco, con #206 | Sin pruebas de servidor real; cadena conjunta de #210 pendiente |

No se actualizaron estados ni asignaciones de Taiga. #9842 es antecedente de #190, ya mergeada.

## Material para la futura PR (no publicado)

Título: `feat(gateway): conexión económica explícita y cierre técnico Sprint 3`.

Descripción: conecta la invocación principal de Tutor al ledger de #190 sin habilitar cobros,
con una reserva lógica por operación y autorización física única por intento. Agrega mínimos
administrativos opt-in, clasificación pre-despacho/HALF_OPEN, contexto de streaming y preserva
tokens parciales. Reutiliza GLOBAL/COURSE/USER, selección y multikey de #205. Única migración
nueva: V155 para dos request_id de 200 caracteres. Sin cambios OpenAPI/AsyncAPI, políticas
comerciales, nuevas dependencias, despliegues ni operaciones sobre bases persistentes.

Incluye observación de los retries de Calibración y la corrección JDBC expresamente autorizada,
sin cambiar su consulta, cuota, retry ni política académica. #206 corregida y mergeada está
incorporada; #210 sigue como coordinación obligatoria antes del despliegue de V155.
Pruebas para el body: verify de 18 min 53 s, 5.973 unitarios y 1.122 IT, cero fallos/errores,
trece omisiones explícitas; instrucciones 93,7463 %. Ver la tabla definitiva, no #190.

Checklist para trasladar a la plantilla oficial: estilo, autorrevisión, comentarios,
documentación, pruebas y cobertura verificados. Las dependencias de despliegue no se
marcan completas mientras falte #210 y su upgrade conjunto. `mvn javadoc:javadoc` no se
ejecutó ni se marca aprobado. No se creó/publicó la PR ni se solicitó review automáticamente.

Comentario técnico preparado: «El núcleo independiente conecta una reserva por operación a
sus intentos físicos canónicos; flags y funciones permanecen apagados. La evidencia distingue
costos físicos de cargos lógicos y no certifica despliegue en la base divergente de Picco.
El verify completo sobre develop con #206 y V155 aprobó, con instrucciones 93,7463 %.
La integración de RAG #210 y el upgrade conjunto son previos al despliegue, sin repair ni
outOfOrder. El riesgo F5 de lease de Calibración queda explícito para su responsable.»

Publicación exclusivamente humana, después de revisar evidencia y coordinaciones:

```powershell
Set-Location 'C:\Users\frant\.codex\worktrees\s03-g03-cierre\tpi-llm'
git status --short
git push -u origin feature/s03/llm-s03-h9843-cierre-ai-gateway
```

Después abrir una sola PR contra develop con este material y solicitar revisión humana
del Gateway/Calibración. Puede presentarse para Ready for review técnico; no marcar como
resuelta la dependencia de despliegue de #210 ni habilitar flags. Si develop cambia antes
de publicar/integrar, revisar y validar el nuevo estado; no usar force-push ni asumir que
esta evidencia acredita otra base. El agente no ejecutó ninguno de los pasos remotos.

## Evidencia histórica de #190 — 16/10/2026

Código validado: `d1c6cd298f618b4090453759edaceb5685805cc0`, sobre develop
`84fc83682935178b99eabcdd2bd972b18b085841`. Los cambios posteriores son documentales.
La ejecución completa terminó **BUILD SUCCESS, exit 0**, en 17 min 03 s.

| Control | Resultado |
|---|---|
| `git diff --check` y diff contra develop | Aprobados |
| `mvnw.cmd -B clean compile` | BUILD SUCCESS |
| `mvnw.cmd -B clean verify -Dintegration=true` | BUILD SUCCESS; diez módulos |
| Unitarios del reactor | 5.886 casos, 0 fallos, 0 errores, 11 omitidos |
| Unitarios de app (incluidos arriba) | 5.781 casos, 0 fallos, 0 errores, 9 omitidos |
| IT de app | 1.062 casos, 1.060 aprobados, 2 omitidos, 0 fallos/errores |
| IT de platform-fixtures | 26 aprobados; total reactor 1.088 IT, 2 omitidos |
| Núcleo económico PostgreSQL (incluido en app) | 50 aprobados: ledger 31, accounting físico 18, upgrade 1 |
| Compatibilidad #182/curso/Vault (incluida en app) | 16 aprobados: VaultSecretStoreIT 3, CourseProviderModelsIT 4, CredentialFlowIT 2, ProviderCredentialAdminIT 3, ProviderCredentialVaultSchemaIT 4 |
| Flyway desde base limpia | FlywaySchemaTest 4 y V1IsolatedSchemaTest 1, todos aprobados |
| Upgrade económico | V145 → V146/V147/V148; tres migraciones, datos y checksums del baseline conservados |
| Checkstyle / PMD | Aprobados dentro de verify, reglas/exclusiones intactas |
| `mvnw.cmd -B jacoco:report` | BUILD SUCCESS |
| `mvnw.cmd -B -pl app jacoco:check@check` | BUILD SUCCESS; umbral 90 % intacto |
| Instrucciones app | **93,6231 %**, 161.939 / 172.969 |
| Líneas app | 93,7661 %, 31.256 / 33.334 |
| Ramas app | 82,0580 %, 10.048 / 12.245 |

Las omisiones existentes se informan, no se agregaron exclusiones: nueve unitarios de app
(uno de RagAlertsPromtoolTest y ocho de corpus/grabación/calibración de Moderación),
dos unitarios ONNX de modelo real y dos IT de RagQualityCalibrationIT sin modelo ONNX.
RagAlertsPromtoolTest ya no falla con ruta Windows: el Bash hijo no ve herramientas y lo
reporta omitido. El intento con Git Bash en PATH del proceso también terminó omitido.
El mismo script ejecutado directamente con Git Bash devolvió **SUCCESS, exit 0**:
esa comprobación es evidencia adicional, no se presenta como aprobación del caso JUnit omitido.

La regresión de ambos flags OFF pasó en GatewayEconomicExecutorTest y
GatewayPhysicalAccountingTest/IT. La observación permanece opt-in; el ledger lógico
no tiene caller funcional conectado. No se agregan USER, breaker por key ni funciones de #205.
La suite emitió logs de tareas programadas durante el cierre de contextos, sin fallos de casos;
no se reprodujo el aviso histórico de cierre forzado del fork ni se generaron dumps Failsafe.

Una ejecución anterior se detuvo por pedido del usuario; otra detectó una aserción propia
que buscaba V143 en lugar de V147. Se corrigió únicamente esa referencia y se repitió
el clean verify completo. Los intentos anteriores quedan archivados y no se suman al resultado.
Logs y reportes se conservan fuera del contenido versionado.

**Merge y despliegue:** V146–V148 se priorizan para #190 por decisión explícita del usuario.
#205 no se modifica y deberá coordinar su numeración posterior. El servidor persistente de
Picco ya aplicó sus V146–V149: queda **bloqueado para desplegar #190** hasta un plan específico.
Tampoco está confirmado el estado de otras bases con numeraciones económicas anteriores.
No usar repair/out-of-order ni cambiar historial o datos para resolverlo.

El código local está técnicamente preparado para revisión. Su publicación manual y la
aprobación de reviewers siguen pendientes; la PR remota todavía apunta al HEAD anterior.

La evidencia del 15/10 conservada abajo es histórica. La actualización del 16/10 integra
develop 84fc83682 y renumera el bloque económico a V146–V148, conservando el contenido SQL.
El upgrade actual parte de V145 y protege los checksums integrados V138/V139/V140/V141/V142/V145.
El usuario priorizó esta numeración para #190; #205 deberá adaptarla posteriormente.
No se verificó el estado de bases persistentes con versiones económicas anteriores:
su compatibilidad y despliegue requieren un plan específico antes de aplicar cambios.

## Corte histórico del 15/10 y alcance de la validación

Cierre local del 15/10/2026, con baseline integrado y merge-base remoto
`74c719b583a7b36ed1662ebb327e231cbda133b1` (#182, #184 y #186).
Cabeza de código verificada: `041e084ea0686dde7e3b1eb896207e4273d53445`.
El código Java, tests, SQL, POM y reglas de calidad son idénticos a `bcc57ed315dfa6bf4ef13fac9c6c82e081163c03`;
los commits de este cierre actualizan documentación. No se atribuyen pruebas de otra rama a esta.

La [arquitectura canónica](../../../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md)
y el [contrato técnico del incremento](economia-durable.md) describen los mecanismos.
Esta matriz es la fuente de resultados; el [runbook](runbook-ai-gateway.md) cubre diagnóstico.
Se prepara una revisión Draft: **verify no está aprobado y no se declara listo para merge o despliegue**.

## Resultados históricos reproducidos el 15/10

| Comando / conjunto | Resultado real |
|---|---|
| git diff --check | Aprobado; solo documentación en el cierre |
| clean compile desde raíz | Aprobado |
| verify completo desde raíz | **Falló**: 5.477 casos unitarios, 1 fallo, 0 errores, 14 omitidos |
| Desglose unitario de verify | app 5.438 / 1 fallo / 13 omitidos; provider-fake 26 aprobados; provider-onnx-local 13 / 1 omitido |
| Selección final unitaria + esquema | 34 aprobados, cero fallos, errores u omisiones |
| Desglose de selección | 29 de admisión, executor, accounting y scope; 5 de FlywaySchemaTest/V1IsolatedSchemaTest |
| Suite completa Failsafe con integration=true | **BUILD SUCCESS, exit 0: 1.039 casos, 1.037 aprobados, 2 omitidos, 0 fallos/errores** |
| Subconjunto económico PostgreSQL | 50 aprobados: EconomicLedgerIT 31, GatewayPhysicalAccountingIT 18, GatewayEconomicUpgradeIT 1 |
| Subconjunto de compatibilidad #182/#186 | 16 aprobados: VaultSecretStoreIT 3, CourseProviderModelsIT 4, CredentialFlowIT 2, ProviderCredentialAdminIT 3, ProviderCredentialVaultSchemaIT 4 |
| Checkstyle y PMD | Aprobados en los diez módulos, con test-compile previo; sin modificar reglas |
| jacoco:report + jacoco:check@check de app | Aprobados; 2.087 clases analizadas, umbral 90 % intacto |
| Instrucciones de app | **93,48 %: 155.535 / 166.388** |
| Líneas de app | 93,69 %: 30.019 / 32.040 |
| Ramas de app | 81,55 %: 9.500 / 11.650; no se presenta como cobertura de instrucciones |

La suite IT se repitió **completa y en una única invocación**, después de las correcciones históricas
de referencias de migración. Estos resultados no son un consolidado de intentos distintos.
Los subconjuntos de 50 y 16 están incluidos en los 1.039; no deben sumarse al total.
Las dos omisiones IT son de RagQualityCalibrationIT por ausencia de `LLM_ONNX_LOCAL_MODEL_PATH`.
No se agregaron omisiones ni se deshabilitaron pruebas. Los proveedores y datos económicos son
sintéticos; Docker, PostgreSQL/Flyway y conexiones independientes fueron reales. No hubo llamadas
comerciales, claves reales, escrituras en producción ni cambios de infraestructura compartida.

### Reproducción desde la raíz de la feature

~~~powershell
git diff --check
.\mvnw.cmd clean compile
.\mvnw.cmd verify
.\mvnw.cmd -pl app -am test '-Dtest=GatewayEconomicAdmissionFailureTest,GatewayPhysicalAccountingTest,GatewayEconomicExecutorTest,AiCallScopeTest,FlywaySchemaTest,V1IsolatedSchemaTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dintegration=true' checkstyle:check pmd:check jacoco:prepare-agent-integration@prepare-agent-integration failsafe:integration-test failsafe:verify
.\mvnw.cmd test-compile checkstyle:check pmd:check
.\mvnw.cmd jacoco:report
.\mvnw.cmd -pl app jacoco:check@check
~~~

Los goals explícitos de Failsafe permiten comprobar todos los IT cuando verify se detiene en
Surefire. **No sustituyen un verify aprobado**. test-compile resuelve primero los fixtures del
reactor para los controles estáticos. No se agregaron dependencias o reglas aisladas.
No se ejecutó Javadoc: no se marca su casilla en la plantilla de PR.

## Fallo conocido de verify: Bash en Windows

RagAlertsPromtoolTest usa ProcessBuilder con `bash` y una ruta Windows al script. El proceso
Java resuelve Bash de WSL y recibe una ruta que ese entorno no reconoce: salida 127. El test
y `scripts/validate-rag-alerts.sh` son byte a byte iguales al merge-base remoto; no invocan
el código económico del Gateway. Su diff frente a develop está vacío.

Se intentó el **test real desde Git Bash**, usando JAVA_HOME Windows y Wrapper nativo:

~~~powershell
& 'C:\Program Files\Git\bin\bash.exe' -c 'export JAVA_HOME="$(cygpath -w "$JAVA_HOME")"; export MSYS_NO_PATHCONV=1; cmd.exe /c "mvnw.cmd -pl app -am test -Dtest=RagAlertsPromtoolTest -Dsurefire.failIfNoSpecifiedTests=false"'
~~~

También falló con salida 127/ruta inexistente en el proceso hijo. Eso demuestra que cambiar
solo el shell padre no resuelve la selección de Bash realizada desde Java. No se modificaron
PATH global, scripts, tests ni configuración del repositorio.

La validación explícita del mismo script con Git Bash sí pasó, salida 0:

~~~powershell
$env:MSYS_NO_PATHCONV = '1'
& 'C:\Program Files\Git\bin\bash.exe' './scripts/validate-rag-alerts.sh'
~~~

Ese comando sirve como diagnóstico, **no convierte el test fallido en aprobado**. Se preservan
logs/XML y la comparación del test/script. La evidencia sitúa este fallo en el entorno de
invocación, externo al delta económico. Su corrección pertenece al dueño del test/entorno RAG.
No se promete que CI remoto lo ejecute: el verify.yml inspeccionado filtra main/release y no
develop; la configuración compartida queda fuera de este incremento.

## Aviso de cierre del fork de integración

Failsafe produjo BUILD SUCCESS y resumen sin fallos, pero emitió el aviso de matar el fork
30 segundos después de System.exit(0). El dump nuevo es
`2026-10-15T19-32-36_215-jvmRun1.dump`. En él:

- main espera ApplicationShutdownHooks.runHooks y Thread.join.
- SpringApplicationShutdownHook espera CountDownLatch en DefaultLifecycleProcessor.stopBeans.
- Hilos scheduling esperan conexiones Hikari dentro de RagIngestionObservationWorker y
  RagIngestionJobWorker/RagIngestionFailureReporter.

La captura prueba la espera observada, **no identifica por sí sola toda la causa raíz** ni
acredita cierre limpio de la JVM. No se modifican workers RAG ni se reduce el timeout de pruebas.
Se conserva dump/dumpstream junto a evidencia local; el diagnóstico completo de lifecycle se
coordina con sus responsables. El resultado de los casos y este aviso se informan por separado.

## Esquema combinado y migraciones

| Versión propia | Evidencia y propósito |
|---|---|
| V146 | Ledger, claims, fencing e identidad física canónica en ai_call_log |
| V147 | Reconciliación de precio desconocido, snapshot estable e idempotencia |
| V148 | Pareja credential_id/credential_scope e inmutabilidad de atribución |

FlywaySchemaTest y V1IsolatedSchemaTest verifican dos bases limpias y sus versiones,
checksums y huellas. GatewayEconomicUpgradeIT migra desde **V140** con datos de consumo,
configuración por curso y credenciales; comprueba conservación de datos, constraints y
checksums de V138/V139/V140. Las tres migraciones propias se aplican en PostgreSQL real.
No se importó V97 de #7903 ni se alteraron migraciones integradas de Picco/Moderación.

La inspección histórica del 15/10 reservaba V141 para #187. Al 16/10, V141/V142/V145
ya están integradas en develop y el bloque económico utiliza V146–V148.
La prioridad sobre la numeración de #205 fue acordada expresamente por el usuario.
No usar repair/out-of-order ni editar SQL aplicado para ocultar divergencias.
Bases experimentales que aplicaron numeraciones anteriores requieren base descartable limpia
o un plan expresamente acordado; este cierre no migra entornos compartidos ni producción.

## Matriz de invariantes y ubicación de pruebas

| Garantía / escenario | Prueba | Motor | Evidencia |
|---|---|---|---|
| Cuenta alumno/curso e identidad ambigua | EconomicModelsTest | JUnit puro | Ejecutada |
| Tarifa ausente, importes inválidos y huella | EconomicModelsTest | JUnit puro | Ejecutada |
| Uso reportado, estimado, desconocido y parcial | EconomicModelsTest + ProviderUsageContract | SDK simulado | Ejecutada |
| Refinar reporte parcial, conservar usage y rechazar contradicciones | PhysicalEvidenceRefinementTest | JUnit puro | Ejecutada |
| Precio ausente distinto de cero conocido | EconomicModelsTest | JUnit puro | Ejecutada |
| Defaults de ambos flags apagados | GatewayEconomicExecutorTest | Contexto Spring mínimo | Ejecutada |
| DB rechaza preparación: cero callbacks | GatewayEconomicExecutorTest | Fake/Mockito | Ejecutada, sin garantía SQL |
| Replay: cero callbacks adicionales | GatewayEconomicExecutorTest | Fake/Mockito | Ejecutada, sin garantía concurrente |
| Error al guardar uso: no confirmar | GatewayEconomicExecutorTest | Fake/Mockito | Ejecutada |
| INVALID conserva uso físico, sin cargo | GatewayEconomicExecutorTest | Fake/Mockito | Ejecutada |
| Timeout y cancelación retienen incertidumbre | GatewayEconomicExecutorTest | Fake/Mockito | Ejecutada |
| Respuesta tardía conserva uso sin confirmar | GatewayEconomicExecutorTest | Reloj controlado | Ejecutada |
| A→B→C comparte reserva y confirma C | GatewayEconomicExecutorTest | Fake/Mockito | Ejecutada, sin garantía SQL |
| SDK normaliza errores y respeta retries | Tres ProviderAdapterNormalizationTest | SDK simulado | Ejecutada |
| SDK usage y runtime no descartan conteos | Tres ProviderAdapterUsageTest + LangChain4jModelAdapterTest | SDK simulado | Ejecutada |
| Última unidad, dos instancias y claves repetidas | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Reclamación expirada y fencing del dueño anterior | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Autorización única e intento concurrente | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| A→B→C: tres hechos físicos, un débito | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Crash HELD versus crash EXPOSED | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Evidencia tardía y reconciliación idempotente | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Falla después de INSERT: rollback completo | EconomicLedgerIT | PostgreSQL + failpoint JDBC | Aprobado |
| Corte append-only y transacción ambiental | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Cuenta curso protege asignaciones de alumno | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado; política solo sintética |
| Observación física sin pagador y sin bypass del claim | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Recuperación sin starvation por UNKNOWN | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Conciliar precio UNKNOWN sin otro cargo y con replay concurrente | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Contención de lock con timeout transaccional y sin reserva | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Precio aplicado trazable e identidad inmutable | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado |
| Fallos de conexión en cada comando, consulta y commit | EconomicPersistenceFailureTest | Mockito + transaction manager | 15 casos aprobados; no sustituyen IT |
| Fingerprint distinto antes/después de expiración | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado; no renueva comando ajeno |
| Misma clave cambia de cuenta/cohorte | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado; identidad global inmutable |
| Confirmación y liberación repetidas concurrentemente | EconomicLedgerIT | Dos conexiones PostgreSQL | Aprobado; un evento/cargo, ningún crédito duplicado |
| Recuperación contra confirmación con claim vencido | EconomicLedgerIT | Dos conexiones PostgreSQL | Aprobado para HELD y EXPOSED |
| Retry explícito y evidencia tardía durante failover | EconomicLedgerIT | PostgreSQL/Flyway | Aprobado; nuevo hecho físico, misma operación lógica |
| Se pierde respuesta después de commit real | EconomicLedgerIT | PostgreSQL + failpoint del transaction manager | Aprobado; exposición durable, sin otro permiso |
| Rechazos por comando/motivo sin datos de usuario | GatewayEconomicExecutorTest | Mockito + Micrometer | 4 regresiones nuevas aprobadas |
| Múltiples instancias del presupuesto operativo estricto | G177/F5 | Sin implementación paralela | Bloqueado por acuerdo de autoridad |
| Identidad autenticada desde Tutor/otros módulos | Integración funcional futura | HTTP + PostgreSQL | Fuera de esta conexión interna |
| NO_AI/UNKNOWN y política de pagadores | Integración/política futura | Contrato aprobado | No se presume una decisión |
| Cola legacy saturada | AiCallLogWriter anterior | Regresión existente | Con observación activa escribe síncrono y suprime el writer del mismo intento; flag apagado conserva legacy |
| Compatibilidad integrada con #182/#186 | GatewayEconomicUpgradeIT y suites de credenciales/curso | Baseline 74c719b5, V146–V148 | Esquema limpio y upgrade probados; Vault/selección ajenos intactos |

Los tests con mocks verifican orden, fallos y ausencia de callbacks. No prueban atomicidad,
ausencia de doble cargo entre instancias ni aplicación real de Flyway. Esas garantías exigen
los IT. EconomicLedgerIT ejecutó 31 escenarios en un contenedor propio pgvector/pgvector:pg16,
con Flyway completo y adapters/conexiones independientes. La prueba no se conecta al servidor.
No acredita el piso de asignaciones del servicio administrador ni integración funcional ajena.

## Matriz del recorrido físico conectado

Todas las filas siguientes pertenecen a GatewayPhysicalAccountingIT y utilizan PostgreSQL/Flyway
reales. Los proveedores y ProviderSecretStorePort se simulan; no simulan la atomicidad SQL.

| Escenario | Invariante demostrada |
|---|---|
| Credencial COURSE, curso propagado y snapshot | Una fila canónica; tokens reportados, precio con origen y costo calculado; cero llamadas al writer legacy |
| GLOBAL y cero reportado | Cero real se distingue de ausencia; precio desconocido conserva NULL |
| Uso ausente y parcial | Estimación etiquetada; no se completan conteos parciales reportados inventando tokens |
| Vault o validate falla antes del despacho | Cero intentos físicos y cero llamadas al proveedor |
| Respuesta funcional inválida | Conserva uso, cierra INVALID y no se degrada a éxito |
| Candidatos explícitos correlacionados | Tres identidades físicas, una operación, ninguna cuenta/cargo lógico |
| Timeout y respuesta tardía | Misma fila/id, TIMEOUT conservado y tokens tardíos durables |
| DB rechaza prepare | No invoca proveedor ni writer legacy |
| Commit de prepare sin acknowledgement | Fila AUTHORIZED persiste, sin otro envío ni identidad |
| Flag apagado | Cero llamadas al puerto físico; conserva el writer previo |
| Inmutabilidad/replay de credencial | La identidad comercial no puede reescribirse o reutilizarse con otro destino |
| Worker TUTOR y streaming | Conserva curso, deployment y una identidad física |
| Lote de embeddings | Una fila por llamada del adapter; tokens de lote no se multiplican por vector |
| Retry legacy explícito | Nuevo intento, mismo root, evidencia del fallo previo conservada |
| Falla guardando evidencia del proveedor | Intención durable pendiente; no se reenvía la llamada |
| Resolución de secretos después del timeout | No entra al adapter ni inventa una llamada física |
| Selector TUTOR + LangChain runtime A503→B429→C | Tres providers/deployments/credenciales reales del fixture, un root, scopes GLOBAL/COURSE/GLOBAL y ningún duplicado |
| Fallo económico durante TUTOR | STOP, sin avanzar al siguiente candidato para eludir persistencia |

GatewayEconomicUpgradeIT parte del esquema de develop a V140, crea una credencial COURSE/VAULT,
un deployment, un override TUTOR y una fila histórica con costo/uso. Aplica únicamente las tres
migraciones propias, ejecuta validate y comprueba conservación de valores, constraints de Picco,
checksums V138/V139/V140 y estado LEGACY. EconomicLedgerIT y GatewayPhysicalAccountingIT demuestran
también el arranque desde una base vacía con todo el esquema combinado.

AiCallScopeTest prueba restauración de atribución, MDC y correlación física incluso si falla
un worker reutilizado. GatewayPhysicalAccountingTest cubre flag apagado sin consultas de precio,
scope/traza ausentes, fallo de consulta de precio, replay sin autorización y costo métrico único.
GatewayEconomicAdmissionFailureTest demuestra devolución del permiso HALF_OPEN con el breaker real,
diagnóstico único y cero consultas de precio/persistencia ante traza ausente. El fallo se
reprodujo antes del fix; la misma prueba pasó después.
Estas pruebas unitarias complementan los IT; no se presentan como garantía de concurrencia.

## Lectura de las garantías y sus límites

- La concurrencia económica usa dos adapters/conexiones independientes y locks PostgreSQL;
  los tests de mocks no se presentan como garantía de última unidad o ausencia de doble cargo.
- Una operación lógica conserva un cargo y varios intentos físicos. Timeout, fallo de red y
  respuesta tardía no equivalen a consumo cero ni autorizan liberar una reserva expuesta por TTL.
- Los tests físicos demuestran orden antes del adapter, idempotencia del registro y refinamiento
  conservador, no exactamente un envío HTTP dentro de un SDK externo.
- El ledger está probado sin caller funcional conectado; no acredita piso de asignaciones del
  administrador, política monetaria aprobada o integración económica general de otros módulos.
- La regresión con flags apagados conserva el flujo legacy. Mantener ambos false es deliberado;
  el defecto de compatibilidad de request id 128/200 debe resolverse antes de activar el camino.
- G177/F5, F7 completo, tarifas, pagadores, apertura por cohorte, activación y despliegue siguen
  pendientes externos. No se completan para cerrar este Draft.

## Evidencia documental y preservación

Se añadieron once diagramas Mermaid a la arquitectura canónica. Con los existentes revisados
en runbook/contrato técnico, doce bloques se analizaron con el parser Mermaid 12.2.0 aislado
fuera del repositorio; sin errores de sintaxis. Esto no afirma renderizado visual en todos los
clientes. Se validan rutas relativas y referencias de código en los documentos del cierre.

Logs, XML Surefire/Failsafe, resumen original de verify, JaCoCo, dump, comparación de ramas,
QA documental y body Draft se conservan localmente en metadatos Git del worktree, fuera de
`target/` y del contenido versionado. No incluyen auditoría privada ni credenciales. La PR
resume resultados y enlaza estos documentos; los logs locales no se presentan como artefactos
públicos descargables del repositorio.

Los cortes históricos y sus diarios se conservan en Git hasta bcc57ed3 y en respaldos locales;
esta consolidación no borra tests ni sustituye resultados viejos por otros retroactivos.
El 96,63 % de un baseline anterior o cifras de la rama #7903 no son el gate de este incremento.
El cierre actual registra 93,48 % y un verify fallido, con todos los IT repetidos correctamente.
