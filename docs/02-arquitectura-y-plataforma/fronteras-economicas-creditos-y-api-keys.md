# Fronteras económicas: Créditos, API keys y consumo institucional

Lectura canónica del cierre del 2026-10-27, contrastada con develop
`6df79eed075c8dcbf9fd190eb06d1dc64b518c28` y las correcciones A/B/C de esta entrega.
No aprueba nuevas políticas, despliegues ni activación económica. Los textos de
incrementos anteriores conservan su fecha y alcance; no sustituyen estas fronteras.

Fuentes: [precedencia documental](../00-gobierno-y-evolucion/01-fuentes-de-verdad-y-convenciones.md),
[decisión prospectiva](../registro/2026-10-20-presupuesto-individual-prospectivo.md),
[ADR-029](../00-gobierno-y-evolucion/adr/ADR-029-key-personal-del-docente-en-mas-funciones.md)
y [contrato de Créditos](../contracts/equipos/creditos-estudiantes.md).

## Cuatro magnitudes distintas

| Magnitud | Autoridad | Lo que no demuestra |
|---|---|---|
| Saldo de asistencia del alumno/cohorte | Ledger USD, aperturas conciliadas, asignaciones, reservas y liquidaciones | Saldo de tokens o crédito real de un proveedor |
| Bolsa distribuible de cohorte | `course_ai_budget`, asignaciones y compromisos financieros canónicos | Techo universal de toda la IA del curso |
| Costo físico | `ai_call_log`: intento, uso, precio aplicado, calidad y atribución | Débito estudiantil ni factura conciliada del proveedor |
| Fondos declarados de proveedor/key | Declaraciones y consumo registrado; saldo aproximado informativo | Financiación de una cohorte ni capacidad comercial garantizada |

USD conserva la autoridad. `CREDITS_V1` presenta 100.000 Créditos por USD sin margen,
con cálculo decimal en backend. No hay wallet ni saldo persistido independiente en Créditos.
ADMIN fija la bolsa; el docente autorizado distribuye dentro de ella; el alumno consume
asistencia imputable. Tener una key USER no concede permisos para ampliar la bolsa.

```mermaid
flowchart TD
  Request[Actor, cohorte, dominio y trazas autenticados] --> Admission{Asistencia protegida}
  Admission -->|ENFORCE y cohorte/flujo habilitados| Envelope[Cuenta alumno/cohorte y sobre canónico]
  Admission -->|Otros recorridos| Existing[Controles institucionales u operativos existentes]
  Envelope --> Select[Seleccionar cada etapa]
  Existing --> Select
  Select --> Personal{Key personal admitida}
  Personal -->|sí| User[Despacho personal sin capacidad de cargo estudiantil]
  Personal -->|no| System[Destino del sistema]
  User --> Result{Resultado}
  Result -->|válido| Reply[Respuesta]
  Result -->|rechazo o fallo previo comprobado| System
  Result -->|incierto| Stop[Sin segunda inferencia del Tutor personal]
  System --> Authorize[Si hay asistencia protegida: precio y capacidad antes del envío]
  Authorize --> Physical[Hecho físico y evidencia de uso]
  User --> Physical
  Physical --> Link{Enlace financiero estudiantil}
  Link -->|sí| Settlement[Liquidación neta y retención incierta]
  Link -->|no| OnlyPhysical[Registro físico sin débito individual]
  Settlement --> Credits[Proyección CREDITS_V1]
  Declared[Fondos declarados] --> Informative[Saldo aproximado por key]
  Physical -.-> Informative
```

## Piso de asignación y bolsa

El comando absoluto USD y su variante en Créditos usan exclusivamente el compromiso
financiero de `gateway_economic_account_usage`: histórico conciliado + liquidaciones
netas + reservas activas. No usan `sum(ai_call_log.cost_usd)` como deuda del alumno.
Una cuenta inexistente no adquiere consumo financiero por tener llamadas físicas.
Las aperturas históricas requieren evidencia explícita; no se importa ni recobra el log.

`CourseBudgetService` lee los pisos registrados con `LogicalBalanceGuard.recordedStudents`
y `recordedCourse` dentro de la misma transacción y lock de cohorte. Proteger hechos ya
registrados no habilita admisiones ni cobra en OFF/OBSERVE. Los accesos opt-in anteriores
del guard conservan su semántica; el comando absoluto no los usa como autoridad financiera.
Las restricciones SQL de V165 siguen vigentes, sin modificar migraciones.

La capacidad distribuible resta asignaciones y compromisos propios/excesos no cubiertos;
no vuelve a restar consumo ya respaldado por asignaciones. Las recargas son incrementos;
las asignaciones absolutas reemplazan el total. Conservan idempotencia, auditoría y
serialización PostgreSQL. Cubrir una deuda con asignación no compromete dos veces su exceso.

Los DTO USD informativos anteriores conservan sus estadísticas físicas, incluso su
`minimum_usd` informativo de lectura. Ese valor anterior no sustituye el piso validado
por el comando ni la cuenta CREDITS_V1. Un error de mínimo del comando informa la
obligación financiera real con los campos y errores existentes. No sumar reservas
a consumo ni reaplicar ajustes o recargas que ya están incluidos en el ledger.

## Credenciales y resultado incierto

| Scope | Propiedad y selección | Administración humana |
|---|---|---|
| GLOBAL | Credencial reutilizable por configuraciones del sistema de varias cohortes | ADMIN |
| COURSE | Credencial limitada a su cohorte; configuración del sistema | Mutación ADMIN; lectura docente autorizada |
| USER | Propiedad del docente; reutilizable mediante activaciones explícitas por cohorte/uso | Solo el dueño administra su key |

Vault conserva secretos; la base guarda referencias/versiones/máscaras. Rotar no crea
otra asignación de Créditos. La configuración de sistema usa override de cohorte o,
si corresponde, hereda global. Eso no autoriza fallback silencioso desde un override
a respaldos globales ajenos. El fallback personal es la excepción específica documentada.

Los usos personales son `generator`, `tutor`, `moderator` (clasificador del tutor),
`authoring`, `practical_grader`, `open_answer_grader`, `agent` y `evaluator`.
El generador distingue al docente solicitante; los otros usos comparten activación
de cohorte y prevalece la última. El agente tiene activación propia aun heredando TUTOR.
El evaluador personal exige el mismo modelo calibrado activo. Calibración institucional,
embeddings, chat RAG y moderación social no admiten esa activación personal.

Una key con dueño despacha bajo `PersonalKeyCall`: conserva evidencia física y excluye
ese intento del cargo individual y de los contadores `GatewayBudget`. La identidad del alumno
como contexto no cambia al pagador físico de la key. El tope personal observado compara
gasto USER conocido por alumno/cohorte con asignación total; no es una reserva atómica,
no usa el saldo restante y no garantiza un máximo ante concurrencia o costos desconocidos.

En Tutor, un rechazo explícito, una key omitida/no usable y una falla comprobada durante
preparación permiten considerar el sistema. Un timeout posterior al despacho, transporte
incierto o resultado desconocido no permiten otra inferencia con la key del sistema.
La observación interna distingue preparación del adapter; no agrega campos HTTP/Kafka.
No se evade cancelación, guardarraíl o rechazo económico mediante otra key.
El generador teórico personal conserva error sin fallback; las otras funciones mantienen
sus fronteras y degradaciones existentes según ADR-029. No se redefine el failover general
entre candidatos del sistema.

El fallback del sistema revalida capacidad y precio antes de enviar. Las etapas auxiliares
del sistema conservan su cuenta aunque la respuesta principal sea personal. Una respuesta
inválida puede haber tenido costo físico: no equivale a inferencia gratuita. La evidencia
tardía refina el mismo intento; no se fabrica otro cargo o identidad por replay.

## Matriz de atribución y controles

| Recorrido | Key personal | Cargo estudiantil del sistema | Otros controles actuales |
|---|---|---|---|
| Tutor del alumno | `tutor` | Generación y auxiliares facturables dentro de asistencia protegida | Modo IA, guardarraíles, cadena y topes operativos |
| Clasificador del tutor | `moderator`, separado de tutor | Sí, si forma parte de esa asistencia | Plazo y degradación del clasificador |
| Embeddings de asistencia | No | Si son externos y están ligados a la asistencia; local certificado sin retención monetaria | Destino, bindings y límites técnicos |
| Asistente del IDE con la key del alumno (tutor socrático, `ASSISTED`/`AGENT`, práctica) | Key del alumno (`STUDENT`), nunca la del docente | No: la llamada va fuera de `IndividualBudgetInvocation` y de los créditos | Topes por paso, tope de tokens por desafío, `turn_id` fijo (sin tope de cantidad de pasos); ADR-034 |
| Agente | `agent`, solo generación | Alumno protegido: recuperación/generación del sistema; docente verificado: institucional | Identidad y cuotas propias |
| Chat RAG | No hereda key personal de tutor | Alumno protegido: embeddings/respuesta; docente: sin cargo individual | Propiedad de conversación y modo IA |
| Evaluación de uso del tutor | `evaluator`, mismo modelo calibrado | No por llevar identidad estudiantil | Calibración, diferido, cuota y `CourseBudgetGate` |
| Corrector de abiertas | `open_answer_grader`; `evaluator` en el caso documentado sin modelo propio | No | Revisión docente y compuerta institucional |
| Inferencia de corrección práctica | `practical_grader` | No | Presupuesto de inferencia por cohorte/ventana, separado de `course_ai_budget` |
| Generador teórico y autoría práctica | `generator` / `authoring` | No | Cuotas/topes; autoría consulta compuerta de cohorte |
| Asistente del evaluador, Golden Set y sugerencia de rúbrica | Fuera del alcance personal documentado | No | Límites del recorrido institucional |
| Moderación social | No | No | Presupuestos/colas/moderación existentes |
| Ingesta y reindexación | No | No | Trabajos, modo IA y límites de ingesta; atribución de material/cohorte |
| Calibración, shadow y mantenimiento | Calibración institucional no admite USER | No | Cuotas y reservas operativas de sus módulos |

La función técnica EMBEDDING o TUTOR por sí sola no determina pagador. Se requieren
dominio, actor y capacidad financiera explícita. El scope de credencial tampoco
demuestra por sí solo un débito. Un proceso institucional puede registrar costo USD
positivo sin tener asiento en la cuenta COURSE ni en la cuenta estudiantil del ledger.

Fuentes verificables de la matriz: [limpieza de capacidad institucional en AiCallScope](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/gateway/AiCallScope.java),
[admisión individual explícita](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/gateway/economy/IndividualBudgetInvocation.java)
y [selección y usos personales](../../app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/PersonalKeyRouting.java).
Las entradas específicas se encuentran en `TutorEconomicGate`, `RagChatService`,
`AgentMentionService`, `AttemptEvaluationService`, `GatewayOpenAnswerJudge` y
`GatewayPracticalGraderModel`; las pruebas económicas del
[registro del cierre](../registro/2026-10-27-cierre-economico-creditos-keys.md)
contrastan las fronteras físicas y financieras.

`CourseBudgetGate`, apagado por defecto, suma costo físico acumulado de cohorte;
no reserva toda la IA y permite continuar ante fallo de consulta. El evaluador puede
estacionarse antes de intentar una key personal; autoría/abiertas tienen sus caminos
personales específicos. No se modifica ese control en este cierre ni se anuncia
como límite global. No se añade otro presupuesto institucional.

La restauración diaria de `GatewayBudget` excluye snapshots USER y credenciales con
dueño identificado, además de ONNX local, conservando sus filas físicas. Mantiene
la selección anterior de éxitos/costos registrados y la ventana desde medianoche UTC.
Una fila sin evidencia de key no se reclasifica como personal. Estos contadores
operativos no son el ledger financiero ni una garantía distribuida de gasto exacto.

## Key propia del alumno en el asistente (ADR-034)

Una llamada de `/assistant/steps` con la key del alumno (alcance `STUDENT`) **queda fuera de los créditos de la
plataforma**: no pasa por `IndividualBudgetInvocation`, no reserva ni liquida partidas, corre como llamada personal
(`PersonalKeyCall`, sin topes de `GatewayBudget` ni cobro) y su fila de `ai_call_log` lleva `credential_scope = STUDENT`,
que las consultas de consumo de créditos y de la restauración diaria dejan afuera, igual que a las keys USER. El
reporte de la key personal del docente (`USER`) no cambia. Lo que sí rige: los topes por paso
y el tope de tokens por desafío (el asistente no tiene tope de cantidad de pasos), el clasificador (con la key del sistema, que se cobra como siempre) y el guardarraíl de salida.
El alumno paga el uso con su proveedor; la plataforma no garantiza el saldo de esa key ni la repone.

## Aislamiento por organización (PR 3, 2026-11)

Cada magnitud de este documento pertenece a **una organización**: la bolsa del curso, los fondos
declarados, las credenciales y el costo físico. Reglas que reemplazan cualquier lectura de
"global" o "de la plataforma" en las secciones anteriores:

- Una key `GLOBAL` es de la organización que la creó. Los fondos que se declaran sobre ella y su
  consumo solo los ve y los usa esa organización.
- No hay fallback a una key de otra organización ni a una de plataforma. Una organización sin
  keys no tiene IA, salvo las keys de curso y las personales.
- La key personal sigue al docente entre organizaciones y la paga el docente; la fila de consumo
  queda con la organización del curso donde se usó.
- El historial de consumo no se reescribe: una fila registrada sin organización queda como se
  registró y no se informa a ninguna organización.
- Las filas nuevas llevan siempre organización (trigger `zz_require_organization_id`, que no
  toca las filas viejas con NULL). Quedan fuera el catálogo y las tablas de consumo,
  auditoría y eventos que pueden registrarse sin organización.
- `ai_model_price` y `model_adapters` siguen siendo globales: no son dato de nadie.

## Activación, calidad y límites

| Modo individual | Efecto |
|---|---|
| OFF | Sin nueva admisión PROVIDER_COST; continúan controles y registro anteriores según sus flags |
| OBSERVE | Observación durable requerida; sin crédito automático ni nuevos débitos; charging incompatible |
| ENFORCE | Cohortes seleccionadas, inicialización única, reserva previa y liquidación por evidencia |

ENFORCE exige precios/destinos verificados, corte, referencia, importe inicial, cohortes,
observación, charging, protección y recuperación. RAG/agente requieren además selección
de flujo. El GET no inicializa crédito. Fuera de cohortes seleccionadas no se aplica
enforcement individual. Este cierre no cambia flags ni acredita el runtime del servidor.

La cuenta conserva costos parciales y retenciones inciertas. Las revisiones aplican
solo deltas; deuda tardía no desaparece por apagar admisiones. `UNLINKED` no significa
gratis; FIXED no se divide entre intentos; `known_cost_usd` no es total exacto si faltan
costos. No se garantiza desglose por desafío para historia consolidada/sin atribución.
El attempt_id de llamadas es un intento físico, no necesariamente un intento pedagógico.

No existe financiación de bolsa desde fondos declarados de una key, consulta universal
de saldo real del proveedor ni comprobación conjunta de solvencia entre keys/cursos.
Varias keys pueden compartir capacidad del proveedor; no deben sumarse como fondos
independientes garantizados. Las lecturas y recargas de Créditos no cambian esos fondos.
