# Verificación del consumo y de los permisos de IA

Esta guía cubre los cambios de presupuesto operativo del tutor, conciliación de consumo por organización, renovación del permiso de IA de la cohorte y precondiciones de calibración. Los contratos vigentes de HTTP y Kafka siguen en [docs/contracts](../contracts/).

El [paquete de regresión operativa](regresion-llm/README.md) amplía los casos
de tutor, calibración, evaluación, moderación y aislamiento con procedimientos
de laboratorio y pruebas focalizadas.

## Preparar el entorno

Usá una base de LLM y un broker descartables. Cargá una cohorte con dueño confirmado, un profesor miembro, un alumno y un administrador. Para comprobar el aislamiento, agregá otra organización y un profesor que no sea miembro. Los ejemplos de esta guía usan modelos simulados y material de prueba. Las identidades en las solicitudes deben salir del Gateway del laboratorio.

| Dependencia | Qué necesita el escenario |
|---|---|
| Courses | Dueño de la cohorte, membresía y estado de IA consultables. El simulador debe permitir cambiar el estado y devolver un 503 controlado. |
| Users | Permiso efectivo del profesor y del administrador. Para consultar una nota delegada, el alumno necesita `llm.my-evaluation.read` en la organización de la nota. |
| Backoffice | Valor efectivo de PAR-14 para la organización de una calibración de curso, o valor global para una corrida de plataforma. |
| PostgreSQL | Esquema de LLM migrado y datos propios de la corrida. Los reportes se pueden contrastar con consultas de solo lectura. |
| Kafka | Tópicos propios del laboratorio. Los eventos de práctica deben incluir organización, identificación del evento y trazas válidas. |
| Modelos | Tutor y evaluador simulados. La moderación puede usar las respuestas grabadas del perfil `moderacion-fake`. |

Guardá el commit, la fecha UTC, el rol, la ruta, el resultado y el delta en llamadas al proveedor. Para errores, guardá el código estable y la correlación. Los prompts, las credenciales, el texto del alumno y las soluciones esperadas quedan fuera del reporte.

## Presupuesto operativo del tutor

La política activa de `TUTOR` es la última versión vigente de `gateway_budget_policies` de la organización para el período `UTC_DAY`. El gateway la lee al admitir cada llamada de plataforma. El reporte de uso del gateway muestra el mismo límite de llamadas y costo que consulta la admisión. Si la organización no tiene una versión para el tutor, aplica el valor base del gateway.

La versión nueva modifica el límite del día en curso. El consumo ya acumulado se conserva. Bajar el límite por debajo del consumo existente impide la siguiente invocación. Subirlo permite volver a admitir llamadas dentro del nuevo saldo.

La decisión toma en cuenta las llamadas terminadas y las del tutor que están en curso en la misma instancia. El permiso se libera al terminar el intento de gateway, también ante errores, cortes de plazo o rechazo del circuito. Una llamada exitosa registra los tokens que informa el proveedor. La admisión compara el costo y los tokens ya registrados con sus límites. Una respuesta en curso puede superar el saldo restante de tokens o USD.

Al iniciar, se reconstruye el acumulado del día UTC por organización y función desde `ai_call_log`. Si el proveedor informó solo uno de los componentes de tokens, se conserva ese valor conocido. El límite se vuelve a leer desde la política persistida de la organización. Los permisos en curso se mantienen separados por organización y período. La coordinación cubre una instancia de LLM. Para varios procesos, queda pendiente una reserva compartida antes de garantizar un tope agregado de llamadas simultáneas.

### Secuencia de reproducción

1. En una cohorte de prueba con IA habilitada, obtener el estado de `TUTOR` en `GET /api/llm/admin/gateway/usage` con la identidad de servicio autorizada.
2. Versionar la política mediante `PUT /api/llm/admin/gateway/budget-policies/TUTOR` como administrador humano. Enviar una razón de prueba, `X-Request-Id` y `traceparent`. En una base vacía, usar `max_calls=1` y valores positivos para `max_tokens` y `max_cost_usd`.
3. Consultar `GET /api/llm/admin/gateway/budget-policies` y comprobar que la versión activa tiene el límite nuevo. Consultar el estado operativo y verificar el mismo límite.
4. Enviar una interacción válida por la integración de práctica. Verificar que llega al modelo y que el consumo aumenta en una llamada.
5. Repetir el mismo pedido con la misma clave de idempotencia. La respuesta es la guardada y el consumo permanece igual.
6. Enviar un pedido nuevo. El tutor debe responder con la contingencia de presupuesto y no despachar otra invocación. Si se registra el rechazo en el gateway, distinguí ese registro de una llamada física al proveedor.
7. Repetir el escenario con dos solicitudes simultáneas cuando queda un solo lugar. Identificar cada pedido con su propia clave.
8. Reiniciar la instancia del laboratorio en el mismo día UTC y repetir el paso 6. El límite vigente y el uso anterior deben seguir aplicándose.
9. Versionar una política con un límite mayor y comprobar que un pedido nuevo vuelve a ser admitido.

| Borde | Resultado |
|---|---|
| Límite de llamadas en cero | Ninguna nueva llamada de plataforma al tutor. |
| Límite reducido por debajo del uso actual | Rechazo antes del despacho. Se conserva el historial. |
| Falla antes de llamar al proveedor | El permiso local queda disponible para el siguiente pedido. |
| Reintento con cuerpo distinto y la misma clave | Error de idempotencia. |
| Credencial personal o proveedor en proceso | Se conserva la exclusión del presupuesto de plataforma. |
| Profesor intenta versionar la política | Se deniega la operación administrativa. |

La cuota por desafío, la cuota diaria por alumno, el presupuesto operativo y el saldo financiero individual son controles distintos. Para atribuir un rechazo, verificar cuál se agotó y en qué punto del flujo ocurrió.

## Estado de IA y vencimiento de la caché

Cursos confirma el permiso de la cohorte. El cliente de LLM reutiliza la respuesta positiva mientras esté vigente. Una vez vencida, necesita otra confirmación. Ante un error de renovación, una respuesta positiva anterior deja de habilitar gasto. Un rechazo previo puede mantenerse durante el backoff. Una respuesta 404 elimina la autorización previa para esa cohorte.

| Caso | Resultado a comprobar |
|---|---|
| Cursos devuelve IA habilitada | Un mensaje válido puede llegar al modelo. |
| Cursos falla con confirmación positiva aún vigente | Se mantiene el comportamiento dentro del TTL. |
| Cursos falla al vencer el TTL | Se entrega contingencia sin una nueva llamada al modelo. |
| Cursos se recupera con IA deshabilitada | La cohorte continúa sin despacho. |
| Cursos se recupera con IA habilitada | El primer pedido posterior al backoff vuelve a consultar y puede despachar. |
| Falla una cohorte y otra conserva confirmación | El permiso se decide por cohorte. |
| Evento de invalidación y fallo de renovación | Se exige confirmación nueva. |

Medí el resultado con una clave nueva para cada pedido. Un reintento idempotente puede devolver una respuesta anterior aunque la cohorte ya tenga otro estado.

La ruta M2M de interacciones usa el servicio confiable y el scope del tutor. El contrato devuelve 401 cuando falla esa identidad o ese scope. Un delegado presente y distinto del alumno sigue siendo motivo de rechazo. La autenticación de roles docentes para leer recursos del curso se prueba aparte.

## Conciliar los reportes de consumo

La organización guardada en una llamada conserva precedencia. Cuando el registro histórico carece de organización, los reportes agregados y por usuario consultan al dueño confirmado de su cohorte en `course_organizations`. Una fila histórica sigue sin aparecer si falta un dueño verificable. Las llamadas sin cohorte se incluyen únicamente si tienen organización explícita. Las filas no se reescriben para resolver la lectura.

Para conciliar una ventana, usá sus límites UTC y el mismo valor de `include_non_ai` en la API y en el SQL. El extremo superior es exclusivo. Esta consulta devuelve totales por función y resultado para la organización del reporte. Las variables deben cargarse con valores del laboratorio mediante `psql -v`.

```sql
BEGIN READ ONLY;

SELECT l.function_key,
       l.outcome,
       count(*) AS calls,
       sum(l.input_tokens) AS input_tokens,
       sum(l.output_tokens) AS output_tokens,
       sum(l.cost_usd) AS recorded_cost_usd
FROM llm.ai_call_log l
LEFT JOIN llm.course_organizations o
       ON o.course_id = l.course_cohort_id
WHERE l.occurred_at >= :'from_utc'::timestamptz
  AND l.occurred_at < :'until_utc'::timestamptz
  AND (:'include_non_ai'::boolean OR l.course_ai_enabled IS DISTINCT FROM false)
  AND (
       coalesce(l.organization_id, o.organization_id) = :'organization_id'::uuid
  )
GROUP BY l.function_key, l.outcome
ORDER BY l.function_key, l.outcome;

ROLLBACK;
```

Para investigar filas que siguen excluidas, filtrar por `course_cohort_id IS NOT NULL`, `organization_id IS NULL` y ausencia de dueño en el registro. Revisar la señal de propiedad que llega de Cursos. Si se confirma el dueño, el registro de la cohorte permite recuperar la fila en el informe. Una discrepancia entre un dueño explícito de una fila y el registro de Cursos requiere investigar los datos de origen.

### Casos de conciliación

| Fila | Resultado en el reporte de organización A |
|---|---|
| Lleva organización A | Incluida. |
| Lleva organización B | Excluida. |
| Histórica sin organización, cohorte verificada de A | Incluida desde que se conoce el dueño. |
| Histórica sin organización, cohorte verificada de B | Excluida. |
| Histórica sin organización y cohorte sin dueño conocido | Excluida. |
| Sin cohorte y sin organización | Excluida de los reportes de organizaciones. |

Al comparar un reporte por curso con uno de administrador, considerá el intervalo, la organización, los filtros de IA y la separación de llaves personales. El costo registrado y el débito financiero son datos distintos. La liquidación tiene sus propias banderas de activación y su propio libro.

## Calibración y PAR-14

Una corrida necesita un modelo seleccionado, una credencial activa, una rúbrica publicada y un conjunto de referencia válido. El permiso de calibrar se verifica con Cursos. La IA desactivada puede coexistir con un permiso de calibración cuando Cursos informa una solicitud pendiente válida.

El ejecutor obtiene PAR-14 antes de reservar cuota o enviar casos al modelo. Conserva esos umbrales durante la corrida para que todas sus comparaciones usen la misma configuración. En una corrida de curso se usa la organización confirmada de la cohorte. La corrida de plataforma usa el valor global.

Si Backoffice no entrega un valor efectivo, el detalle de la corrida devuelve `CALIBRATION_DEPENDENCY_UNAVAILABLE` con una referencia a PAR-14. Así se puede distinguir de una respuesta inválida del modelo. La corrida fallida por esa precondición no crea una reserva ni invoca al proveedor.

| Caso | Verificación |
|---|---|
| Profesor miembro, datos publicados y PAR-14 válido | Encolar, observar el estado hasta el resultado y contrastar las llamadas y la reserva de cuota. |
| Mismo pedido y misma clave | Recupera la corrida encolada. El contador de corridas no aumenta. |
| Profesor ajeno o alumno | Denegación. Ninguna nueva corrida. |
| Falta PAR-14 | Falla de dependencia antes de reservar e invocar. |
| Cursos no autoriza la calibración | Falla de permiso, con su diagnóstico correspondiente. |
| Cuota agregada agotada | La corrida falla sin invocar el modelo. |
| Modelo devuelve estructura inválida | El diagnóstico identifica la respuesta inválida, sin exponer su contenido. |
| Falla un caso después de recibir una respuesta anterior | Se concilian las llamadas con respuesta y sus tokens. Si no hubo ninguna respuesta, se libera la reserva. |
| Backoffice se recupera | Con la configuración confirmada, ejecutar una corrida nueva según el flujo del profesor. |

Una corrida en estado `PASSED` es un resultado de evaluación. La activación de la calibración se verifica mediante su operación correspondiente.

## Regresión cruzada de evaluación y moderación

| Flujo | Casos mínimos |
|---|---|
| Evento de práctica válido | Publicar `ATTEMPT_CLOSED` con evidencia. Verificar una sola nota, la organización y la correlación en la salida. |
| Entrega duplicada | Reenviar el mismo evento y volver a publicar el intento con otro ID. Verificar que no se duplica la nota. |
| Intento sin evidencia | Verificar el evento de no evaluación y ausencia de despacho al modelo. |
| Evento inválido | Verificar el rechazo con causa segura. Los contenidos del alumno quedan fuera de la salida de error. |
| Lectura de nota | El alumno delegado con permiso lee su nota. Una consulta de otro alumno devuelve 404. |
| Moderación | Probar candidato benigno, entrada vacía, 4.096 y 4.097 caracteres. Verificar el ID con reintento y el rechazo de un texto distinto con la misma clave. |
| Proveedor indisponible | Distinguir la respuesta de contingencia o pendiente de un resultado exitoso de clasificación. |

Usá los scripts del laboratorio y las pruebas existentes para los escenarios que ya cubren. El resultado del perfil de moderación grabado verifica el flujo de la decisión. Para medir la calidad del clasificador real hacen falta el corpus y la configuración operativa del proveedor.

## Evidencia y cierre

```bash
./mvnw clean compile
./mvnw verify
./mvnw jacoco:report
git diff --check
```

En Windows usá `mvnw.cmd`. La suite focalizada puede incluir `GatewayTutorBudgetPolicyTest`, `GatewayCourseAiEnabledClientTest`, `TutorWebMvcContractComprehensiveTest`, `RealCalibrationExecutorTest` y `AiConsumptionPlatformRowsIT`. La última requiere un PostgreSQL descartable y se ejecuta con Failsafe.

Anotá por separado qué pasó en el laboratorio, qué corroboraste con datos del despliegue y qué dependencias todavía faltan. Al cerrar, eliminá los contenedores y datos descartables y verificá que el servicio activo siga saludable.
