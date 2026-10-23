# Sprint 3 — infraestructura económica interna del Gateway

## Créditos — incremento de lectura 4.14.0

Se agrega CREDITS_V1 (100.000 créditos/USD), derivado centralmente del ledger actual.
No cambia inicialización, recargas, pagadores, reservas, costos ni enforcement.
STUDENT usa /me/ai-consumption y su historial; ADMIN consulta política, cuenta,
historial y llamadas durables. PROFESSOR consulta proyecciones aditivas de Créditos
y USD de sus cohortes/alumnos, con autorización de lectura de Courses y auditoría;
no obtiene acceso ADMIN. Las APIs monetarias previas continúan.
Ver [contrato](../../../contracts/equipos/creditos-estudiantes.md)
y [handoff](../../../contracts/equipos/handoff-integracion-creditos.md).
No activar flags ni volver a sembrar precios o migraciones para usar esta proyección.
La verificación desplegada debe comprobar SHA, Gateway, Courses y auditoría; IT local
no la sustituye. Los apartados posteriores conservan la evidencia de incrementos previos.

## Cierre de integración — 2026-10-23

Base auditada del incremento: develop `81dedd076`, OpenAPI 4.10.0, Flyway V177.
Al resolver la PR #278 se reconcilió con develop `c3ccc049b`, que incorpora #274,
#276 y #282 y llega a V180. #230, #252, #257 y #265 siguen integradas.
La aclaración HTTP de esta rama se publica como 4.13.1, preservando esos contratos;
no implica despliegue ni activación. Los gates anteriores son históricos y no validan
este árbol. La evidencia propia se agrega a [la matriz](economia-durable-pruebas.md).

El chat estudiantil RAG exige M2M confiable, scope, delegado explícito coincidente con
learner_id e inscripción activa. Conserva docente y propiedad de conversación antes
del replay/historial, incluso con flags económicos apagados. El docente no utiliza
el saldo de un estudiante indicado en el body.

El embedding local certificado por el motor se excluye del sobre monetario y conserva
su registro físico sin retención financiera. La ausencia de tarifa externa no se
interpreta como gratuidad. Tutor personal USER conserva la política #265: costos
separados, auxiliares del sistema reservados y fallback autorizado atómicamente.
El tope personal es observado, no una garantía de gasto duro ante concurrencia o NULL.

Las secciones FIXED e incrementos anteriores debajo conservan contexto histórico:
sus menciones a políticas comerciales aún pendientes no sustituyen las decisiones
prospectivas aprobadas ni describen el estado actual de PROVIDER_COST.

## Cierre multidominio — implementación original, 2026-10-21

Base histórica: develop `9765fe851` (#252 mergeada); el incremento se integró mediante #257.
No acredita un despliegue. La evidencia de pruebas se mantiene en [la matriz](economia-durable-pruebas.md).
El incremento no crea otro ledger ni modifica la contabilidad histórica de Tutor.

### Política funcional (#7914)

Fuente: [decisiones prospectivas de Facu comunicadas por el usuario](../../../registro/2026-10-20-presupuesto-individual-prospectivo.md).
No consta acta firmada ni aprobación institucional adicional; no se atribuyen firmas.

| Función/recorrido real | Iniciador | Pagador/cuenta | Agotamiento y alternativa | Evidencia de imputación |
|---|---|---|---|---|
| Tutor y su clasificador de intención | Alumno | Alumno + cohorte | 429, sin otro despacho; recarga autorizada | Identidad, membresía, idempotencia e intentos |
| Agente: recuperación y generación | Alumno vía chat-service | Alumno + cohorte | 429 explícito, no abstención por falta de saldo | Mensaje, fingerprint íntegro y claim con token |
| Chat RAG: embedding y respuesta | Alumno vía servicio confiable | Alumno + cohorte | 429 explícito; guard estudiantil conectado en 4.13.1 | Delegado explícito, membresía, conversación propia, clave e intentos |
| Tutor personal USER activado por docente | Alumno | Docente; fuera del saldo individual | Tope personal vigente; fallback al sistema solo con admisión financiera | Activación, revisión y registro físico USER; no se inventa tarifa |
| Embedding ONNX certificado en proceso | Flujo de asistencia | Sin factura externa | Sin débito ni retención; sigue sujeto a validación técnica | Motor/modelo efectivos y registro físico, sin tarifa ficticia |
| practical_grader | Proceso académico | Curso/institución | Fuera del saldo del alumno; límites institucionales separados | Dominio institucional y V177 |
| Embeddings de asistencia | Heredado del flujo | Misma cuenta del alumno | Misma reserva; no inferir pagador de EMBEDDING | Scope original y destino físico |
| Ingesta/reindexación de RAG | Docente o worker de material | Curso | Conservar diferido/NO_AI existente, sin consultar saldo del alumno | Trabajo y cohorte del material |
| Evaluador y corrector institucional | Proceso académico | Curso/plataforma | Conservar cuotas, diferido y revisión vigentes | Operación académica; no identidad estudiantil heredada |
| Moderación de seguridad | Sistema | Curso/plataforma | Preservar decisión/retención; nunca cobrarla al alumno | Dominio de moderación; scope financiero individual excluido |
| Calibración | Docente/administración | Curso/plataforma del recorrido vigente | No añadir otra reserva de corrida | Corrida e intento físico |
| Generación institucional de material/Golden Set | Docente/administración | Curso/plataforma | Conservar límites operativos; no imputar al alumno | Job y propósito institucional |
| Shadow, benchmark y mantenimiento | Plataforma | Plataforma | Fuera de admisión individual | Propósito interno explícito |
| Desafío personalizado | Alumno, si existe consumidor imputable | Política de alumno/cohorte | No se inventa consumidor productivo para completar el tablero | Integración productiva no localizada: pendiente explícito |

### Identidad, reservas y compatibilidad

`MultidomainBudgetGate` delega en `IndividualBudgetInvocation`. Cada raíz RAG/agente tiene
namespace propio; sus invocaciones hijas comparten cuenta, no attempt_id. La autorización física
y la liquidación continúan en V165. Un replay no autoriza un nuevo despacho.

El agente valida identidad antes de revelar un replay. En cohortes protegidas verifica también
la declaración docente contra Courses antes de excluirla del saldo: un alumno no elude el cobro
cambiando sender_role a teacher, aun con el guard legacy en observación. Un docente real de
esa cohorte conserva el recorrido no imputable a alumnos. No se activa el flag global de
identidad legacy ni se amplían servicios/scopes. El fingerprint incluye servicio, mensaje,
cohorte, alumno, hilo, rol y texto completo; no se reconstruye desde mention_text truncado.
La finalización/liberación usa token de propietario. Un registro histórico sin fingerprint
suficiente produce conflicto en enforcement, sin recobro ni sobreescritura del resultado viejo.
La retención funcional no elimina la identidad durable del ledger.

RAG valida propietario de conversación antes de historial/caché/gasto y excluye la caché
conversacional compartida del nuevo flujo protegido. La ingesta no hereda ese pagador.
La corrección de guard estudiantil está autorizada expresamente para este cierre. La activación
de RAG_CHAT en un entorno sigue requiriendo verificación de Gateway/Courses y autorización operativa.

La admisión normal no sobrecompromete saldo. Costos tardíos excepcionales se registran completos,
con deuda auditada y bloqueo posterior; esto reemplaza el criterio histórico absoluto de #7917,
sin cambiar la política aprobada ni liberar EXPOSED por timeout. NULL no es cero.

### Disponibilidad económica y rotación

V167 guarda disponibilidad por credencial/revisión, no fondos ni otra autoridad de saldo.
El adapter compatible distingue los códigos explícitos insufficient_quota y billing_hard_limit_reached
de un rate limit genérico. Los cuerpos de error no se persisten ni se registran.
La cadena mantiene prioridad administrativa entre candidatos elegibles; los bindings requieren precio
específico y destino verificado. Fallback genérico no habilita cargos.

La prueba existente POST /admin/provider-credentials/{id}/test-model conserva su autorización y DTO.
Solo una inferencia explícita exitosa puede reabrir la suspensión observada, con auditoría y comparación
de revisión/token; listar modelos o una respuesta cacheada no acreditan fondos. Una suspensión nueva
durante la prueba no se elimina. No hay reapertura automática por alumnos.

El breaker distingue revisión pública de credencial: configuración, versión de Vault y rotación.
No se calcula ni expone una huella de la API key. Los estados viejos no se aplican a la revisión nueva.
La caché de Vault continúa versionada; no se añade Kafka ni un bus de invalidación.

### Configuración y operación

| Variable | Default | Efecto |
|---|---|---|
| LLM_GATEWAY_ECONOMY_MULTIDOMAIN_FLOWS | Vacío | Selección explícita AGENT_MENTION/RAG_CHAT, subordinada a modo ENFORCE y cohortes existentes |
| LLM_GATEWAY_ECONOMY_CREDENTIAL_AVAILABILITY_ENABLED | false | Suspensión compartida por cuota económica explícita |

OFF/OBSERVE no crean créditos o cargos multidominio. Conservar también observación, recuperación,
protección y bindings exigidos por el modo individual. No se precargan precios ni saldos reales.
El temporizador llm.gateway.invocation.stage distingue credential (resolución del secreto),
preparation (validación del adapter) y provider (ejecución del adapter); no es una medida end-to-end
ni del total de admisión JDBC. No usa etiquetas de alumno, credencial o endpoint.

La aprobación del código no habilita servidores. Activación: cadena Flyway íntegra, todos los
escritores actualizados, precios/destinos verificados, identidad y Courses reales, datos sintéticos,
acuerdos de consumidores y evidencia integrada. #10366, Closed en Taiga, registra una regularización
histórica del servidor, mientras documentos anteriores conservan advertencias V146–V149 divergentes.
Son evidencias de cortes distintos: no se afirma divergencia actual ni compatibilidad del candidato.
El responsable del entorno debe aportar SHA y validación de historial/checksums actuales en lectura.
No repetir las operaciones históricas, usar repair ni certificar ese entorno desde Testcontainers.

F5/#177 y el acuerdo de ownership F7 continúan externos. Los fondos declarados de proveedor/key
no se restan otra vez del saldo individual ni se convierten en saldo real conocido del proveedor.

### Seguimiento de Taiga: propuestas, no escrituras acreditadas

Proyecto 1804026, épica #170/367417. El inventario auditado el 2026-10-22 contiene 37 US
y 225 tareas; 10 US no Done y 35 tareas no Closed. No se reconstruyó ese inventario en
este incremento: solo se releyeron los diez elementos propios afectados. La skill vigente
permite estados y comentarios con aprobación por fila; las descripciones/criterios son
propuestas, no ediciones autorizadas por esa skill. No expone creación de tareas, aunque
el usuario tenga add_task. No se usa API directa ni otra vía para eludirlo.

Lecturas puntuales del cierre, responsable 855555; ninguna escritura aplicada. Las
recomendaciones Ready for test se condicionan al gate definitivo y a todos sus criterios:

| Tarea | Versión leída | Estado actual | Propuesta | Límite/evidencia a presentar |
|---|---:|---|---|---|
| #7914 | 3 | In progress | Sin cambio | Matriz vigente; firma formal de Producto no acreditada, no inventarla. |
| #7915 | 4 | In progress | Sin cambio | Recorridos de alumno cubiertos; criterio de todas las funciones/curso sigue ligado a F5. |
| #7916 | 3 | In progress | Ready for test si gate PASS | HTTP 429, flags OFF, RAG y composición personal/sistema; sin merge todavía. |
| #7917 | 3 | In progress | Sin cambio; criterio propuesto | Reservas normales atómicas y deuda excepcional tardía aprobada; no «saldo nunca negativo». |
| #7918 | 4 | In progress | Ready for test si gate PASS | Proveedor simulado, PostgreSQL, corte sin despachos y regresiones económicas. |
| #7919 | 3 | In progress | Sin cambio | Ejemplos 429/409/503 publicados en runbook; referencia/aceptación de consumidores pendiente. |
| #9873 | 5 | Closed | Sin cambio | Proponer numeración vigente y evidencia clean/upgrade; no reabrir ni cerrar otra vez. |
| #9888 | 3 | In progress | Sin cambio | Falta acuerdo explícito F7 con Picco. |
| #9890 | 3 | In progress | Sin cambio | Aclarar discrepancia título/criterio; no inventar autoridad F5. |
| #9891 | 2 | New | Sin cambio | Adaptador F5 no iniciado sin acuerdo. |

Antes de una escritura: releer estados reales, relación con la épica, responsable y
version; mostrar matriz con commit/prueba, obtener aprobación de filas y confirmación
MCP, aplicar solo el campo permitido y verificar resultado. Esta lectura no aprueba
transiciones. No pasar Closed antes del merge ni Done mientras falten criterios.

La aprobación del plan no sustituye la aprobación por fila de la skill taiga-backlog.
Estas ediciones propias se presentaron y permanecen pendientes; no se cambiaron estados,
responsables, descripciones ni comentarios en Taiga durante su preparación:

| Tarea / versión consultada | Fragmento propuesto | Respaldo y límite |
|---|---|---|
| #7917 / v3 | La admisión normal no sobrecompromete mediante reservas atómicas. Evidencia tardía puede producir deuda excepcional íntegra y auditada; saldo insuficiente bloquea nuevas admisiones. Conservar idempotencia y concurrencia. | Decisión de Facu y aclaración expresa del usuario; reemplaza solo «saldo nunca negativo». |
| #9873 / v5 | Probar base limpia, upgrade V140→cadena final vigente y los cortes cubiertos por GatewayEconomicUpgradeIT; preservar checksums y datos anteriores. Economía histórica V146–V148, correlación V157, PROVIDER_COST V165. Este cierre no agrega migraciones. | Renumeraciones aprobadas; no reducir el objetivo de compatibilidad ni editar SQL aplicado. |
| #7914 / v3 | Referenciar la matriz de funciones de este documento y las decisiones registradas de Facu. No consta acta firmada ni aprobación institucional adicional. | Conservar los criterios válidos; una firma oficial realmente exigible sigue pendiente, no se presume obtenida. |

Antes de aplicar cualquier fila: releer responsable/estado/version, confirmar la aprobación,
enviar solo el campo autorizado y releer. Conflicto o 403 deja la operación pendiente.
El responsable de esas tres tareas es 855555; #9873 ya está Closed, las otras In progress.

| Trabajo | Recomendación condicionada al gate/merge | Pendiente que no debe ocultarse |
|---|---|---|
| #7914, #7919 | Ready for test cuando documento y validación estén completos y se apruebe la fila de transición | #7914 no acredita firma institucional; #7919 requiere aceptación de consumidores, no solo ejemplo HTTP. |
| #7915–#7918 | Mantener In progress si falta un criterio; proponer Ready for test solo sobre alcance completo acreditado | La corrección HTTP no cierra F5 ni crea consumidores inexistentes. Un IT no es E2E desplegada. |
| #9873 | Conservar Closed; preparar criterio actualizado y evidencia clean/upgrade | Testcontainers no certifica el historial persistente del entorno candidato. |
| #9888 | In progress | Acuerdo F7 con Picco no confirmado. |
| #9890 / #9891 | In progress / New | F5/G177: no implementar otro adaptador hasta acordar la autoridad. |
| #10357, #10359, #10360 | Evidencia de rotación/caché/métricas para sus responsables | No reasignar ni cerrar trabajo de Picco o tareas sin asignar. |
| #10132–#10134, #10364, #8180 | Propuesta/evidencia para coordinación | ADR-027 y delegación no se redefinen unilateralmente. |
| #10117, #10367, #8172 y dependencias de integración | Validación externa | Courses/Gateway/Back Office reales y aceptación correspondiente. |

No se crearon tareas artificiales ni IDs. Si surge un entregable nuevo no duplicado, su
ficha deberá especificar US existente de #170, criterio verificable, propietario 855555 y
New/In progress, pero quedará sin crear hasta habilitar una herramienta MCP apropiada.
Closed/Done exigen merge comprobado en develop, criterio completo, aprobación por fila y
relectura de versión. La inconsistencia administrativa de #10340 no se corrige automáticamente.

## Presupuesto individual prospectivo — implementación 2026-10-20

Base de este incremento: `2e6c6ae4fcae40960f950ac2f37ad61bc261e029`, incluido #249.
La aprobación del plan por el usuario autoriza las ampliaciones de persistencia y OpenAPI
descritas aquí; no autoriza activar cobros ni desplegar sobre bases persistentes.

El ledger canónico ahora distingue `FIXED` (compatibilidad histórica) y `PROVIDER_COST`.
El segundo agrupa operaciones hijas por solicitud, reserva antes del clasificador/retrieval
y liquida cada intento físico con costo sustentado, incluidos fallos y failover. No crea
una segunda wallet ni redefine los reportes informativos. El flujo conectado en este
incremento es **Tutor**; RAG directo/agente, indisponibilidad económica compartida y los
trabajos institucionales ampliados corresponden a la segunda PR, posterior al merge de esta.

Estado operativo: OFF por defecto. OBSERVE exige observación durable y no genera crédito
automático ni débitos. ENFORCE exige cohorte seleccionada, inscripción activa, corte
prospectivo, importe inicial, mínimo y bindings explícitos de tarifa/destino. La asignación
inicial usa la bolsa existente; puede quedar PENDING_POOL. Una asignación anterior, incluso
cero, impide un segundo importe inicial. No se recobran filas históricas de `ai_call_log`.
Los débitos históricos conciliados existentes se conservan.

La migración económica nueva es **V165**. Inicialmente se publicó como V163 en esta rama;
al integrar develop `7802790b1809281821cfd9b4ff2a8437b5d4ad24`, se trasladó a V164 por
la V163 de RAG (`DEFERRED_NO_AI`). Después se integró #245 en develop
`9feac7f2bc8abe694db796cfa3811002ae0914a8`, con su metadata RAG en **V164**, no en la
V162 candidata que había anunciado antes del merge. Se mueve únicamente nuestro SQL a V165,
sin cambios funcionales; V163/V164 RAG quedan intactas. #245 ya no es una dependencia de merge
pendiente. No usar outOfOrder, repair ni modificar SQL ya aplicado. Los datos anteriores
conservan modalidad FIXED y no se ocupan los huecos V155/V162. Las pruebas previas que citan
V163/V164 económicas son históricas; no acreditan V165 ni esta integración.

No existe evidencia de despliegue persistente de nuestras antiguas V163/V164 económicas:
esta sesión solo las aplicó a contenedores efímeros. Si alguien desplegó esos HEAD fuera de esas pruebas,
su entorno requiere verificar la cadena y coordinar compatibilidad antes de actualizar;
la renumeración del código no corrige ni acredita automáticamente esa base.

Curso NO_AI/UNKNOWN: el corte de Tutor incorporado desde develop responde `ai_disabled`
antes de clasificar, buscar material o entrar a la admisión económica. Incluso con ENFORCE
no genera asignación inicial, cuenta, reserva, débito ni despacho. Conserva auditoría y replay
del resultado sin IA. El flujo AI_ENABLED mantiene la admisión de la asistencia completa.

### Invariantes financieras

- Saldo: asignado − histórico conciliado − liquidaciones netas − reservas pendientes.
  Dinero financiero a ocho decimales; créditos administrativos conservan cuatro decimales.
- Bolsa de cohorte como techo: no descontar otra vez de ella el consumo cubierto por
  asignaciones; sí proteger compromisos propios del curso y excesos individuales no cubiertos.
- Lock único de cohorte, transacciones cortas sin red, reserva/autorización/hecho físico
  atómicos. Los triggers protegen financiación comprometida aunque se apaguen admisiones.
- Transferir reserva del sobre al intento no reserva dos veces. Las entradas por evidencia
  son append-only; refinamientos aplican solamente el delta y pueden ser negativos.
- Uso parcial liquida solo lo sustentado y retiene incertidumbre; NULL no es cero.
  Costo tardío superior se registra completo, puede generar deuda y bloquea nuevos despachos.
- Cerrar el flujo libera sobre no utilizado, nunca retenciones expuestas. Recuperación
  idempotente cierra sobres vencidos sin reenviar al proveedor ni devolver dinero incierto.
- `VALID` es calidad técnica, no precio conocido. PROVIDER_COST puede entregar una respuesta
  válida con retención pendiente; FIXED conserva confirmación contra ganador VALID.
- Rechazos financieros son ProblemDetail 429/409/503, no respuestas pedagógicas exitosas.
  El replay del Tutor conserva el rechazo original; después de recargar se usa una clave nueva.

`TutorEconomicGate` separa esa frontera de la conversación y sus guardarraíles. Las agrupaciones
internas de autoría, saldo y activación son inmutables; JsonUnwrapped mantiene el JSON plano
de OpenAPI. `llm.gateway.economy.http.rejections{reason}` cuenta respuestas HTTP rechazadas,
incluidos replays: no representa intentos físicos, admisiones nuevas ni débitos. No sumar
esa métrica con contadores financieros para inferir gasto.

### Activación no productiva: precondiciones y configuración

1. Validar SHA candidato y cadena Flyway completa, incluido el upgrade desde V161. El servidor
   informado con V146–V149 divergentes sigue **no acreditado**; no se interviene su historial.
2. Actualizar todos los escritores del presupuesto antes de ENFORCE. Un escritor anterior
   no conoce retenciones PROVIDER_COST. Tener Courses y auditoría disponibles; verificar
   identidad y sanitización del Gateway real. No utilizar headers fabricados en la demo.
3. Preparar cohorte/alumnos sintéticos activos, bolsa y selección administrativa de modelos
   mediante los contratos existentes. No insertar datos en producción ni conceder crédito con GET.
4. Configurar primero `LLM_GATEWAY_ECONOMY_OBSERVATION_ENABLED=true` y
   `LLM_GATEWAY_ECONOMY_INDIVIDUAL_MODE=OBSERVE`, con charging false. Verificar atribución y
   precios sin débitos. Los fondos declarados de proveedor/credencial siguen informativos.
5. Tras autorización operativa, establecer `LLM_GATEWAY_ECONOMY_INDIVIDUAL_MODE=ENFORCE`,
   `LLM_GATEWAY_ECONOMY_CHARGING_ENABLED=true`, `LLM_GATEWAY_ECONOMY_ENABLED_FUNCTIONS=TUTOR`,
   `LLM_GATEWAY_ECONOMY_BALANCE_PROTECTION_ENABLED=true`,
   `LLM_GATEWAY_ECONOMY_RECOVERY_ENABLED=true` y observación true. Configurar explícitamente
   `LLM_GATEWAY_ECONOMY_INDIVIDUAL_INITIAL_ALLOCATION_USD`,
   `LLM_GATEWAY_ECONOMY_INDIVIDUAL_MINIMUM_AVAILABLE_USD` (default 0),
   `LLM_GATEWAY_ECONOMY_INDIVIDUAL_ACTIVATION_CUTOFF` (UTC ya iniciado),
   `LLM_GATEWAY_ECONOMY_INDIVIDUAL_ACTIVATION_REFERENCE` y
   `LLM_GATEWAY_ECONOMY_INDIVIDUAL_COHORTS` (UUID separados por coma).
6. Proporcionar mediante configuración externa Spring autorizada la lista
   `llm.gateway.economy.individual.prices`. Cada binding requiere `deployment-id`,
   `credential-id`, `configuration-sha256`, `price-source=ai_model_price:<UUID>`,
   `limits.max-input-tokens`, `limits.max-output-tokens` y
   `limits.token-bound=BYTE_BPE`. Corte/referencia/cohortes se agrupan en
   `individual.activation`; las variables de entorno escalares anteriores no cambian.
   La huella se calcula con `ProviderCostQuotes.configurationFingerprint` sobre la
   configuración pública exacta, sin secretos. No inventar huellas ni precios de ejemplo
   para un destino real. `compose.server.yaml` propaga los escalares; no monta por sí solo
   el archivo de bindings. El operador debe preparar el montaje/configuración externa y
   recrear el contenedor; esta implementación no ejecuta esos pasos.
7. El primer vertical acepta únicamente destinos `openai-compatible` con cota BYTE_BPE
   certificada por el responsable del destino: bytes UTF-8 + margen de framing y máximo de
   salida efectivamente enviado. No es una garantía para cualquier tokenizer/protocolo.
   Sin binding, tarifa específica vigente, coincidencia de configuración o cotas suficientes,
   no se despacha. Cambios de URL/configuración, credencial o revisión de precio requieren
   revalidar el binding. Un fallback genérico nunca habilita enforcement.
8. Comprobar inicial único, consumo de clasificador y generación (embeddings cuando retrieval
   esté habilitado), replay sin proveedor, agotamiento, recarga y nuevo consumo. Contrato y
   responsabilidades de Back Office en su documento canónico; no afirmar E2E por mocks locales.

Rollback operativo: deshabilitar nuevas admisiones con modo OFF y charging false; mantener
observación, protección y recuperación para evidencia/compromisos pendientes. No borrar
cuentas, entradas ni historial. OFF no perdona deudas ni resuelve costos desconocidos.
La recuperación exige scheduling real; fail-fast comprueba su infraestructura, no su salud continua.
No degradar al binario anterior después de crear operaciones PROVIDER_COST: ese lector no
conoce sus términos ni retenciones. El rollback descrito es de flags sobre el binario nuevo,
no una reversión de migraciones ni del historial.

## Antecedente: cierre posterior a #190/#205/#211 integradas

En ese incremento la conexión técnica existía en GatewayLogicalInvocation/GatewayLogicalSession, limitada
a la llamada principal de Tutor y detrás de flags false más enabled-functions vacío.
No hay implementación productiva de GatewayEconomicPolicyPort ni aperturas automáticas.
El contrato de presupuestos permanece INFORMATIVE y no se publica un nuevo 429.
La política comercial de pagador, unidad, tarifa y agotamiento sigue pendiente.

El intento físico comparte identidad, snapshot y evidencia con el ledger: se usa prepare
sin cargo o authorize con claim, nunca ambos. Una reserva agrupa el failover completo y
se confirma una vez contra el ganador VALID; EXPOSED no se libera por timeout.
La protección opt-in de asignaciones lee los compromisos bajo la transacción administrativa.
V157 amplía solo los dos request_id a 200; V146–V156 integradas permanecen intactas.
Es la misma ampliación autorizada expresamente en el plan aprobado, renumerada desde V155
para respetar el V156 ya integrado; no se amplía el DDL. #210 y #209 ya forman parte de
develop y el upgrade conjunto se valida desde V152, V154 y V156 sin outOfOrder.
La matriz separa este nuevo incremento de la validación histórica de #211 y de los resultados
anteriores al merge 22be770. Protección y recuperación técnicas son opt-in y no autorizan cobros.

La [arquitectura canónica del Gateway](../../../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md)
explica componentes, once diagramas e integraciones. Este archivo conserva invariantes de
implementación y antecedentes; no redefine contratos ni aprueba políticas de producto.

## Antecedente histórico de #190 — integración de develop y frontera física

Baseline integrado el 16/10/2026: `origin/develop` en
`84fc83682935178b99eabcdd2bd972b18b085841`, incluyendo #182 y los fixes de RAG.
El rebase conserva los 26 commits propios; el HEAD anterior permanece en
`backup/pr190-before-final-integration-b224179e`. Se combinaron imports de GatewayExecutor
y dos conflictos documentales sin cambiar funcionalidades ajenas. AGENTS.md y CLAUDE.md se preservan.

Las migraciones propias definitivas de este bloque son **V146**, **V147** y **V148**.
Las V138/V139 de Picco, V140 de Moderación y V141/V142/V145 integradas se preservan sin cambios.
En ese corte la coordinación priorizó V146–V148 para #190; #205 posteriormente se integró
con V149–V152. No se modifica #205. V97 de #7903 no se importa.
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
   `credential_scope` deriva de su propietario resuelto GLOBAL/COURSE/USER; no de un header del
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

GatewayEconomicExecutor conserva su puerto interno protegido y añade la sesión compartida
del consumidor principal de Tutor: no hay otro escritor ni una segunda autorización física.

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

La cobertura general pasa por GatewayExecutor. Calibración conserva su frontera específica
de #206 y abre la misma sesión física por intento sin entrar de nuevo al presupuesto del
Gateway. Su cuota de corrida no cambia. El outcome de una respuesta cruda queda UNKNOWN,
sin atribuirle una validación académica que todavía no ocurrió ni producir un cargo lógico.
El streaming administrativo crea además un worker antes del Gateway; este cierre propaga
explícitamente su atribución, raíz física y trazas, sin cambiar su contrato ni selección.
Estos límites impiden considerar autorizada una activación general de observación.
Las estimaciones/sumas legacy tampoco son un contrato de costo total si existen UNKNOWN.

El piso de asignaciones está conectado opt-in al administrador bajo su lock de cohorte.
Siguen bloqueados F5/G177, los pagadores,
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
| Conexión técnica opt-in | Ledger y consumidor principal de Tutor; apertura y reconciliación siguen explícitas |
| Desactivado deliberadamente | Ambos flags económicos, tarifas y cobros reales |
| Pendiente externo | G177/F5, F7, pagadores, aperturas históricas y causalidad HTTP no persistida de Calibración |
| Cierre de calidad | El resultado final y cualquier gate fallido se registran en la matriz |

Estos pendientes no autorizan activar cargos. La evidencia de V155/ce5d77b es histórica,
no sustituye el gate del HEAD corregido de #211 con V157 y los cambios de #215.
La matriz registra el resultado vigente y sus omisiones. No se certifica el servidor
divergente ni la resolución del riesgo F5 de cuota. Los antecedentes con otra numeración y
baseline permanecen identificados como históricos, sin reemplazar la evidencia actual.

## Contratos internos e invariantes de persistencia

Los puertos no son endpoints administrativos ni contratos de otro microservicio.
La [arquitectura](../../../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md)
contiene el catálogo de clases y los diagramas; aquí se precisan sus garantías de implementación.

| Modelo / puerto | Contrato relevante |
|---|---|
| EconomicAccount | STUDENT o COURSE, cohorte obligatoria; student_id solo para STUDENT; identidad determinista |
| LogicalOperation.Key | caller y operation hasta 64 caracteres, Idempotency-Key UUID y fingerprint SHA-256 canónico |
| LogicalOperation.Terms | Función, versión de tarifa e importe positivo explícitos; hasta cuatro decimales, sin valor de negocio por defecto |
| LogicalOperation.Trace | Request id hasta 200 (V157) y traceparent hasta 255, no vacíos y sin controles |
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

La serialización por cohorte permite consultar/validar capacidad coherentemente. Con charging
habilitado, CourseBudgetService consulta el histórico y HELD/EXPOSED/CONFIRMED bajo ese mismo
lock y transacción. El mínimo de alumno es max(consumo físico legacy, compromiso lógico),
no su suma. Las cuentas COURSE comprometen la parte no asignada de la bolsa. RELEASED no
retiene capacidad. balance-protection-enabled mantiene esos pisos aunque charging esté apagado;
con protección apagada no se leen pisos y permanece el camino legacy.
Esta conexión no abre cuentas históricas ni activa cobros por sí sola.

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
No decide por sí mismo la política monetaria de incertidumbre. Existe un worker técnico opt-in
(recovery-enabled=false por defecto), sin endpoint público ni procedimiento de producción habilitado.
Un crash después de commit sin acknowledgement no se interpreta como rollback ni habilita
otra llamada. Un timeout tampoco garantiza cancelación física del proveedor.

## Flags y superficie deliberadamente desactivada — modalidad FIXED histórica

| observation-enabled | charging-enabled | Comportamiento |
|---|---|---|
| false | false | Camino legacy; sin acceso al núcleo económico por los nuevos ejecutores |
| true | false | Observación física en recorridos cubiertos, sin cargo lógico; activación general todavía no aprobada |
| true | true | Requiere protección, función conectada y una política preparada al arranque; solo Tutor principal está conectado, sin política productiva |
| false | true | Configuración inválida al arranque; no permite un atajo económico |

Los defaults son false/false. El camino protegido exige cuenta abierta, términos explícitos,
admisión operativa y deadline. No hay tarifas oficiales ni elección automática de pagador.
El núcleo no completa G177/F5, no modifica sus tablas/puertos y no implementa débitos F7.
Un nuevo wrapper lógico no debe volver a registrar una llamada ya observada: coordinar la
autorización y escritura canónica al acordar esa integración.

La protección usa un flag separado, también false por defecto. Para una futura habilitación,
encender protección antes de admitir cargos y conservarla al apagar charging mientras existan
compromisos. No se ejecuta esa habilitación en este trabajo. La recuperación puede continuar con
admisión/observación apagadas: procesa HELD y pendientes físicos, nunca resuelve EXPOSED.
Este núcleo fijo no crea otra autoridad de presupuesto. Las ampliaciones PROVIDER_COST y
V166/V167 están descritas en el apartado multidominio; ver también arquitectura y runbook.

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
