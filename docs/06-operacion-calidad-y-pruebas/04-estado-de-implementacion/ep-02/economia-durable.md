# Sprint 3 — infraestructura económica interna del Gateway

La [arquitectura canónica del Gateway](../../../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md)
explica componentes, once diagramas e integraciones. Este archivo conserva invariantes de
implementación y antecedentes; no redefine contratos ni aprueba políticas de producto.

## Estado vigente — integración de develop y frontera física

Baseline integrado el 16/10/2026: `origin/develop` en
`84fc83682935178b99eabcdd2bd972b18b085841`, incluyendo #182 y los fixes de RAG.
El rebase conserva los 26 commits propios; el HEAD anterior permanece en
`backup/pr190-before-final-integration-b224179e`. Se combinaron imports de GatewayExecutor
y dos conflictos documentales sin cambiar funcionalidades ajenas. AGENTS.md y CLAUDE.md se preservan.

Las migraciones propias definitivas de este bloque son **V146**, **V147** y **V148**.
Las V138/V139 de Picco, V140 de Moderación y V141/V142/V145 integradas se preservan sin cambios.
La coordinación del usuario prioriza V146–V148 para #190; #205 deberá adaptar su numeración.
No se modifica #205. V97 de #7903 no se importa.
Picco informó que V146–V149 de su rama ya se aplicaron en un servidor PostgreSQL persistente.
Ese servidor **no es compatible para desplegar #190** con este rango: necesita un plan
posterior coordinado. La prioridad de merge no autoriza repair, cambios de historial ni
renumerar SQL ya aplicado. Tampoco está confirmado el estado de versiones económicas anteriores.
La evidencia histórica permanece en Git; este documento consolida el contrato técnico vigente.
La matriz distingue los gates actuales y las limitaciones que siguen abiertas.

El gate vigente del 16/10 pasó: `clean verify -Dintegration=true`, Checkstyle, PMD y JaCoCo,
con 1.062 IT de app (50 económicos) y 93,6231 % de instrucciones.
La [matriz de evidencia](economia-durable-pruebas.md) distingue las omisiones existentes,
los resultados históricos y el bloqueo de despliegue del servidor persistente de Picco.

### Recorrido conectado y responsabilidad de cada frontera

1. `ModelInvocationService` abre una correlación técnica por operación, sin decidir pagador.
   La identidad se comparte entre candidatos y retries explícitos; EVALUATOR conserva su único
   deployment y TUTOR conserva su selector, deadline, prioridades y elegibilidad.
2. `GatewayExecutor` mantiene la admisión presupuestaria y el breaker existentes. Con observación
   habilitada abre una sesión por intento, antes de crear el worker.
3. `AiCallScope.propagate` lleva atribución, curso, correlación física y MDC al worker de
   `callOnce` y `TutorTimedCall`, restaurando el contexto anterior incluso ante errores.
   El contexto físico complementa AiCallScope; no lo reemplaza.
4. `ProviderInvocationGateway` conserva ProviderSecretStorePort, resolución de Vault, validación
   de credenciales, transportes HTTP y observaciones de fingerprint integrados. Solo después de
   resolver y validar la credencial, `PhysicalProviderCall` prepara el intento en PostgreSQL.
5. El intento registra proveedor/modelo/deployment y la credencial realmente utilizada.
   `credential_scope` deriva de su propietario resuelto GLOBAL/COURSE; no de un header del
   cliente ni de la cuenta lógica. Se reutilizan las columnas y el enum de V138.
6. La preparación confirma la fila AUTHORIZED antes de entrar al adapter. Un replay, un fallo
   de lectura/escritura o la pérdida del acknowledgement no permiten despacho. Después de una
   resolución de secretos tardía se vuelve a comprobar el cierre y el plazo, evitando iniciar
   un intento cuando el llamador ya agotó su espera.
7. El worker guarda el uso antes de la normalización funcional. El Gateway cierra VALID o
   INVALID después de validar; un timeout conserva incertidumbre. Una respuesta tardía refina
   uso y costo de la misma identidad, conserva TIMEOUT y no confirma saldo.
8. Con observación habilitada, GatewayUsageLog conserva buffer y métricas y desactiva su
   escritura por AiCallLogWriter. Rechazos de breaker, presupuesto o resolución de secretos
   no generan falsas filas físicas. No se usa su cola descartable para hechos económicos.

`GatewayPhysicalAccounting` es el adaptador de ejecución del recorrido real; reutiliza
PhysicalAttemptPort y la misma bitácora que GatewayEconomicExecutor. No introduce otro ledger
ni liquida cuentas de alumno/curso. `EconomicFailure` es un guardarraíl: corta retries y
failover para impedir eludir una falla contable.

### Cierre del permiso ante rechazo económico temprano

Los rechazos económicos anteriores al worker se convierten en NonTransient para reutilizar
el cierre legacy: devuelven permiso HALF_OPEN, producen un único diagnóstico y no reintentan
ni acceden al proveedor. La regresión GatewayEconomicAdmissionFailureTest usa el breaker real:
reprodujo permiso retenido antes de corregir y pasó después. LegacyTimedCall contiene el
worker extraído del ejecutor, conservando su algoritmo, timeout, clasificación e interrupción.
La extracción responde al gate de complejidad y no cambia las políticas de TUTOR/EVALUATOR.

GatewayEconomicExecutor conserva su puerto interno protegido, sin caller funcional nuevo.
Una futura integración lógica debe reutilizar identidad y autorización de la misma fila:
no envolver una llamada ya observada con otro escritor o wrapper independiente.

### Uso, precio, incertidumbre e identidad

- Chat y streaming distinguen cero reportado, uso parcial y ausencia. Si ambos conteos faltan,
  la estimación local chars/4 queda etiquetada ESTIMATED; un reporte parcial conserva sus nulls.
- Embeddings conserva el contrato legado: inputTokens=0 es ambiguo y se trata como estimación;
  el lote se registra una sola vez, con su deployment, sin multiplicar tokens por vector.
- El precio se toma exclusivamente de AiModelPricePort.findSnapshot al preparar: tasas, vigencia
  e identidad del catálogo. No se usa el precio de configuración legacy como precio físico
  comprobado. Precio ausente o uso insuficiente conserva cost_usd=NULL y calidad UNKNOWN.
- Una respuesta HTTP de error comprobada se registra FAILED. Un fallo de transporte no prueba
  ausencia de consumo: queda UNKNOWN. Los timeouts no equivalen a costo cero.
- V148 protege la pareja credential_id/credential_scope y su inmutabilidad en intentos económicos.
  No modifica la resolución de credenciales ni las constraints administrativas de Picco.
- AiCallLogRepository y AiConsumptionRepository reconocen VALID como éxito, conservando
  compatibilidad con OK histórico sin cambiar sus DTOs o contratos públicos.
- No hay garantía de exactamente un envío físico: la autorización precede al adapter, y un SDK
  puede efectuar varias requests internas. Los chats integrados usan el transporte HTTP vigente;
  los retries internos de otros adapters requieren distinguirse del retry explícito del Gateway.
- Los requests físicos necesitan X-Request-Id y traceparent presentes en MDC. Su ausencia rechaza
  el intento observado; no se inventa correlación ni se permite gasto protegido sin configuración.
- La cota transaccional de dos segundos no garantiza un deadline extremo a extremo de conexión
  y commit. Un fallo de persistencia posterior al proveedor puede dejar AUTHORIZED sin evidencia:
  se recupera como UNKNOWN, sin reenvío automático.

### Compatibilidad comprobable y pendientes de F7

El handover utilizado es la síntesis aportada por el usuario, contrastada con ADR-027,
arquitectura 14, el plan de API keys y el registro del 14/10 integrados. No se afirma haber
leído un documento externo de 652 líneas.

La atribución física y la durabilidad pertenecen al Gateway. Picco mantiene Vault, ABM,
selección administrativa, configuración por curso y frontend. Este bloque no descuenta
ai_provider_funds ni course_ai_budget, ni decide la distribución entre bolsa y asignaciones.
El acuerdo F7 debe precisar esos débitos y la presentación de calidad/desglose en reportes.
COURSE cambia la facturación comercial, no elimina el control presupuestario interno.

La cobertura conectada exige pasar por GatewayExecutor. El adapter de Calibración invoca
ProviderInvocationGateway por su contrato específico y permanece fuera de esta conexión:
necesita coordinación con su dueño para aportar sesión/identidad/admisión sin duplicar su consumo.
El streaming administrativo crea además un worker antes del Gateway; la propagación de su
contexto externo pertenece a esa integración con Picco y no se modifica unilateralmente.
Estos límites impiden considerar autorizada una activación general de observación.
Las estimaciones/sumas legacy tampoco son un contrato de costo total si existen UNKNOWN.

Siguen bloqueados F5/G177, el piso de asignaciones conectado al administrador, los pagadores,
las tarifas, la apertura por cohorte, la política monetaria de incertidumbre y la activación.
Ambos flags conservan default false; no hay OpenAPI definitivo nuevo, rutas de reconciliación,
scheduler económico, F8, cambios de servidor o migraciones productivas.

### Evidencia histórica del 15/10

La repetición final sobre código de `041e084ea0686dde7e3b1eb896207e4273d53445` aprobó la suite
completa: 1.039 IT, 1.037 aprobados y dos omitidos por falta de modelo ONNX local, sin fallos ni errores.
Incluye 50 IT económicos PostgreSQL y 16 de compatibilidad; otros cinco tests de esquema/Flyway
pasaron en la selección unitaria. Compilación, Checkstyle/PMD y control de cobertura aprobaron:
93,48 % de instrucciones. En ese corte el `verify` completo quedó **fallido** por RagAlertsPromtoolTest en
Windows. Failsafe terminó con exit 0 y un aviso de cierre forzado del fork: el dump muestra
Spring esperando detener componentes, con workers RAG esperando conexiones. Esto no acredita
un cierre limpio de la JVM ni autoriza modificar RAG. La [matriz vigente](economia-durable-pruebas.md)
conserva comandos, resultados y límites; los commits posteriores a esa cabeza técnica son documentales.

La activación del evaluador por curso de #186 proviene del baseline de sus responsables;
este incremento no cambia su funcionalidad.

## Cierre acotado para revisión Draft

| Categoría | Estado del incremento |
|---|---|
| Implementado y conectado opt-in | Registro físico por intento, uso/calidad, credencial y cierre técnico |
| Implementado y probado sin caller funcional | Ledger lógico, fencing, apertura y reconciliación internas |
| Desactivado deliberadamente | Ambos flags económicos, tarifas y cobros reales |
| Pendiente externo | G177/F5, F7, pagadores, piso de asignaciones e integraciones funcionales |
| Cierre de calidad | El resultado final y cualquier gate fallido se registran en la matriz |

Estos pendientes no amplían esta PR ni condicionan su revisión Draft desactivada. No se
conectan funcionalidades adicionales para intentar cerrar otras historias. Los antecedentes
con otra numeración y baseline permanecen en Git, sin reemplazar la evidencia actual.

## Contratos internos e invariantes de persistencia

Los puertos no son endpoints administrativos ni contratos de otro microservicio.
La [arquitectura](../../../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md)
contiene el catálogo de clases y los diagramas; aquí se precisan sus garantías de implementación.

| Modelo / puerto | Contrato relevante |
|---|---|
| EconomicAccount | STUDENT o COURSE, cohorte obligatoria; student_id solo para STUDENT; identidad determinista |
| LogicalOperation.Key | caller y operation hasta 64 caracteres, Idempotency-Key UUID y fingerprint SHA-256 canónico |
| LogicalOperation.Terms | Función, versión de tarifa e importe positivo explícitos; hasta cuatro decimales, sin valor de negocio por defecto |
| LogicalOperation.Trace | Request id hasta 128 y traceparent hasta 255, no vacíos y sin controles; compatibilidad transversal 128/200 pendiente antes de activar |
| EconomicClaim | operationId, token y generación; capacidad del dueño vigente, no identidad del usuario HTTP |
| EconomicLedgerPort | open, reserve, authorize, confirm, release, pending, recover y reconcile |
| PhysicalAttemptPort | prepare, record, recoverPhysical y reconcilePrice; comparte ai_call_log con el ledger |
| PriceSnapshot | Tasas por mil, origen y vigencia histórica; no precio fallback inventado |
| TokenUsage / PhysicalEvidence | Procedencia explícita, refinamiento compatible y rechazo de conteos/resultados contradictorios |

La futura integración debe autenticar caller, cuenta y fingerprint antes de construir el
comando. Un curso en AiCallScope no demuestra autorización de una cuenta ni selecciona pagador.
No se confía en una identidad monetaria enviada libremente por el frontend.

### Transacciones, locks e idempotencia

JdbcEconomicLedgerAdapter ejecuta cada comando en una transacción propia REQUIRES_NEW.
Rechaza transacciones ambientales de otros casos de uso: confirmar una intención económica
no puede depender del commit posterior de una operación funcional. La llamada al proveedor
ocurre fuera de esas transacciones. Las queries tienen cota de dos segundos, que no sustituye
un deadline de conexión/commit extremo a extremo.

EconomicOperations usa el mismo lock PostgreSQL por cohorte que la infraestructura V91 y
bloquea la fila de operación. Los comandos físicos sin ledger se serializan por operación.
Esto funciona entre conexiones/instancias; un synchronized en Java no se presenta como
garantía distribuida. Las constraints de unicidad y los guards SQL son defensa adicional.

- La clave (caller, operation, idempotency_key) no puede cambiar cuenta, fingerprint, términos
  o atribución. El conflicto se detecta antes de renovar o autorizar.
- Un replay de reserve no concede otro claim vivo. HELD vencido puede reclamarse con token
  nuevo y generación incrementada, si todavía hay capacidad; el dueño viejo queda cercado.
- authorize exige claim vigente, estado HELD/EXPOSED, capacidad vigente y ausencia de otro
  AUTHORIZED. Su true nuevo se confirma antes de la red; false de replay jamás autoriza envío.
- confirm exige intento propio VALID y claim vigente. Repetir el mismo ganador ya confirmado
  devuelve sin otro cargo/evento. Una primera confirmación con claim vencido se rechaza.
- release directo solo libera HELD sin exposición. Repetir su cierre before-dispatch es
  idempotente. Una reserva EXPOSED exige reconciliación explícita; no se libera por TTL.
- La evidencia física tardía puede refinarse sin conceder al dueño viejo capacidad de liquidar.
  Grabar un hecho del proveedor y autorizar un cargo son comandos diferentes.

### Capacidad y apertura histórica: mecanismo sin política de activación

El mecanismo lee las fuentes de asignación existentes; no crea una segunda bolsa de dinero.
Las siguientes fórmulas describen el núcleo probado con datos sintéticos, no aprueban qué
funcionalidad debe consumir cada cuenta:

| Cuenta | Capacidad base del núcleo |
|---|---|
| STUDENT | Última allocated_usd de student_ai_allocation para alumno/cohorte |
| COURSE | Último total_usd de course_ai_budget menos la suma de asignaciones estudiantiles vigentes |
| Disponible | Capacidad base menos débito histórico declarado y operaciones HELD/EXPOSED/CONFIRMED de la cuenta |

CONFIRMED sigue descontando como cargo definitivo; RELEASED deja de descontar.
El corte de apertura contiene cutoff, historical_debit_usd y evidencia inmutables por cuenta.
No se permite apertura futura ni cambiar un corte existente con otro significado.
No se reconstruye automáticamente el ledger sumando ai_call_log: físico y lógico tienen
semánticas distintas y podrían duplicar gasto histórico. El plan de apertura conciliada por
cohorte requiere aprobación y control operacional posterior.

La serialización por cohorte permite consultar/validar capacidad coherentemente, pero el
administrador de asignaciones todavía no protege retenciones lógicas al reducir una
asignación. Ese piso debe integrarse con su dueño antes de activar cargos; no se modifica
CourseBudgetService desde esta PR. No hay garantía de esa integración funcional por los
tests del núcleo.

### Una sola bitácora física

V146 agrega cuentas, operaciones y eventos propios, y amplía ai_call_log; V147 protege la
reconciliación de precio desconocido; V148 preserva credential_id/credential_scope de #182.
No se modifican migraciones integradas. El upgrade parte de V145 y aplica solo V146–V148.
Las bases persistentes que pudieron aplicar versiones económicas antiguas requieren inventario
y un plan de compatibilidad aprobado antes de desplegar; su estado sigue sin confirmarse.

| Registro | Invariante |
|---|---|
| ai_call_log.id | Una identidad estable por entrada protegida al adapter |
| gateway_operation_id + attempt_sequence | Secuencia única compartida entre candidatos/retries explícitos |
| economic_operation_id | Solo para intento con reserva lógica; NULL en observación independiente |
| AUTHORIZED | Intención durable; no prueba que se haya enviado la petición |
| OBSERVED / UNKNOWN | Evidencia recibida / pendiente recuperado; outcome y calidad son ejes separados |
| usage_quality | REPORTED, ESTIMATED o UNKNOWN; no convertir ausencia en cero reportado |
| cost_quality | CALCULATED, ESTIMATED o UNKNOWN; NULL si falta sustento |
| LEGACY | Filas del camino previo, preservadas sin adjudicarles las nuevas garantías |
| gateway_economic_events | Auditoría append-only de transiciones; no otro consumo que deba sumarse |

La pareja de credencial y el destino son inmutables; no se guardan secretos, su referencia
privada de Vault ni prompts/respuestas. El precio conocido no se reemplaza. reconcilePrice
solo completa uno inicialmente desconocido con snapshot válido al occurred_at y referencia;
repetir idéntica evidencia es idempotente, una contradicción se rechaza.
Los totales legacy con SUM son subtotales conocidos si hay UNKNOWN, no un presupuesto estricto
ni una factura conciliada.

### Recuperación y reconciliación

EconomicRecovery.recover procesa HELD vencidos y los libera si no hubo autorización; EXPOSED
se conserva, marcando intentos AUTHORIZED pendientes como UNKNOWN. StandalonePhysicalAttempts
recupera pendientes físicos sin cuenta con SKIP LOCKED. Los lotes admiten 1–500 elementos;
los intentos UNKNOWN ya clasificados no deben impedir avanzar a otros pendientes.

pending devuelve metadatos de seguimiento. reconcile exige operación EXPOSED vencida,
generación vigente, resolución CONFIRMED/RELEASED y referencia de evidencia explícita.
No decide por sí mismo la política monetaria de incertidumbre. No hay worker económico
programado, endpoint público ni procedimiento de producción habilitado en este incremento.
Un crash después de commit sin acknowledgement no se interpreta como rollback ni habilita
otra llamada. Un timeout tampoco garantiza cancelación física del proveedor.

## Flags y superficie deliberadamente desactivada

| observation-enabled | charging-enabled | Comportamiento |
|---|---|---|
| false | false | Camino legacy; sin acceso al núcleo económico por los nuevos ejecutores |
| true | false | Observación física en recorridos cubiertos, sin cargo lógico; activación general todavía no aprobada |
| true | true | Habilita técnicamente el puerto protegido, pero no agrega caller funcional ni aprueba políticas |
| false | true | El núcleo de cargos rechaza MISSING_CONFIGURATION; no permite un atajo económico |

Los defaults son false/false. El camino protegido exige cuenta abierta, términos explícitos,
admisión operativa y deadline. No hay tarifas oficiales ni elección automática de pagador.
El núcleo no completa G177/F5, no modifica sus tablas/puertos y no implementa débitos F7.
Un nuevo wrapper lógico no debe volver a registrar una llamada ya observada: coordinar la
autorización y escritura canónica al acordar esa integración.

## Trazabilidad y antecedentes preservados

La recuperación de #7903 fue selectiva: no se importaron V97, contratos HTTP ni cambios
funcionales de Tutor; su worktree original quedó limpio en ce6019a4 con sus trece commits.
La feature conserva el trabajo propio y los originales previos a los rebases mediante
referencias locales de preservación. Este cierre agrega documentación, sin reescribirlos.

Los informes privados no se publican. Los cortes anteriores de este documento y de la matriz
se conservan en Git, por ejemplo en bcc57ed3, además de snapshots/reportes en el directorio
administrativo local del worktree. Referencias antiguas a colisiones V138/V139, Docker no
disponible o conexión física pendiente son antecedentes, no estado vigente.
La matriz actual conserva las invariantes y declara el resultado de los gates finales sin
extrapolar cobertura entre baselines. Este archivo no sustituye un ADR de producto ni cierra
historias en Taiga.
