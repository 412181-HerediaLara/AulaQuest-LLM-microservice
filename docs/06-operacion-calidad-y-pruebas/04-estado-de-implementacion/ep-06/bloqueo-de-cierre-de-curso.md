# Evaluador · Bloqueo de cierre de curso con evaluaciones pendientes

> Estado al 2026-10-11. Cubre las tareas #5017, #5019 y #5020 de la US #4996 y
> prepara el conteo de calibración de #7804, sin activar la compuerta ni cerrar esa tarea.
> Queda pendiente la #5018: el acuerdo escrito con el servicio de cursos y su implementación
> del bloqueo de cierre. El endpoint de consulta existe; su habilitación para Cursos sigue pendiente.

## Flujo mientras la integración con Cursos está pendiente

1. Tema 05 emite `ATTEMPT_CLOSED` al terminar un intento.
2. El evaluador procesa la conversación y publica el resultado; si no puede evaluar, difiere
   y reintenta según el límite configurado.
3. Al agotar los reintentos, el intento queda pendiente y **hoy no hay un camino acordado para
   reprocesarlo**. `llm-service` lo volvería a evaluar si recibiera otro `ATTEMPT_CLOSED` del
   mismo intento con un `eventId` nuevo, pero Tema 05 no tiene ese reenvío: admite un solo
   `ATTEMPT_CLOSED` por intento y no vuelve a publicar uno ya enviado (revisado en su rama
   `develop` el 2026-10-11). Cambiar solamente la configuración tampoco lo reinicia.
4. Está pendiente que Cursos consulte los pendientes y aplique el bloqueo antes de cerrar.
   Hasta implementarlo, podría cerrar la cohorte aunque falten resultados. `llm-service` no
   aplica por sí mismo ese bloqueo.

Esto no bloquea la regresión de seguridad #5008 ni agrega llamadas a Cursos en la evaluación.
Supone que las integraciones existentes siguen funcionando: la consulta de membresía utilizada
para autorización docente es una dependencia distinta del nuevo control de cierre.
La implementación del bloqueo en Cursos está pendiente; las pruebas locales solo verifican el conteo.
El conteo incluye la cola de calibración (#7804), pero su activación sigue pendiente:
la compuerta permanece apagada y el worker aún no evalúa ni completa esas filas.
Además, la compuerta solo encola intentos que traen el desafío, y el `ATTEMPT_CLOSED` que
Tema 05 publica por defecto todavía no lo incluye: mientras no activen su formato ampliado,
esa cola queda vacía y el conteo coincide con el de diferidos.

## Qué hace

El endpoint informa cuántos intentos de un curso siguen sin nota. Está pendiente que Cursos
lo integre en su operación de cierre:

```
GET /api/llm/courses/{courseId}/pending-evaluations/count
```

```json
{ "course_cohort_id": "…", "pending_count": 3, "oldest_pending_at": "2026-10-08T14:30:00Z" }
```

- `courseId` es el identificador de curso-cohorte, igual que en el resto de las rutas de curso.
- Con cero pendientes responde `200` con `pending_count` 0 y sin `oldest_pending_at`.
- No devuelve datos de alumnos.
- `llm-service` solo informa. **Está pendiente que Cursos implemente el bloqueo y la auditoría
  del cierre.** Acá queda un log por consulta, con el servicio llamador, el curso y el conteo;
  no una auditoría.

El endpoint anterior, `GET /courses/{courseId}/pending-evaluations`, no cambió: sigue listando la
cola de calibración para el docente.

## Qué cuenta como pendiente

Se cuentan intentos únicos sin evaluación publicada de dos colas. Para diferidos se conserva
el criterio existente: `llm.deferred_evaluations` con estado distinto de `COMPLETED`:

| Estado | ¿Cuenta? | Por qué |
|---|---|---|
| `DEFERRED` | Sí | Todavía no tiene nota. Si el curso se cierra y el reintento falla, el alumno queda sin nota en un curso cerrado. |
| `RUNNING` | Sí | Igual que el anterior. |
| `RETRY_EXHAUSTED` | Sí | Ya no se resuelve solo: necesita que alguien lo reprocese. |
| `COMPLETED` | No | Tiene nota. |

La parte de diferidos comparte el predicado del listado docente
(`TeacherEvaluationQueryAdapter.UNSCORED_DEFERRED`). El total puede ser mayor que ese listado
porque también incluye la cola de calibración, visible en el endpoint docente de pendientes.

Para calibración se incluyen `llm.pending_evaluations` en `QUEUED` y `RUNNING`; se excluyen
`COMPLETED`, `FAILED` y los intentos que ya tienen evaluación publicada. El curso/cohorte se
obtiene de `challenge_calibration_assignments.course_id`.

Un intento presente en ambas colas cuenta una sola vez: `COUNT(DISTINCT attempt_id)` sobre
la unión. `oldest_pending_at` es la fecha más antigua entre las filas incluidas, usando
`created_at` para diferidos y `queued_at` para calibración. Con cero pendientes no se devuelve fecha.

Para diferidos, la consulta cuenta **todo lo que no está completado**, en lugar de nombrar los tres estados. Es a
propósito: si alguna vez se agrega un estado nuevo, ese intento cuenta como pendiente y el curso no
se cierra. Para algo que existe para bloquear, es preferible equivocarse hacia ese lado.

El bloqueo se levanta solo: cuando la evaluación se publica, el intento deja de contar.

## La respuesta es una foto, no un bloqueo

El conteo dice cuántos pendientes hay **en el momento de la consulta**. No reserva ni bloquea nada.
Consultar y cerrar son dos pasos de dos servicios distintos, así que entre uno y otro puede
aparecer un pendiente nuevo: por ejemplo, un intento que se cierra justo después y cuya evaluación
se difiere.

Acciones pendientes de implementación en Cursos:

- Consultar **inmediatamente antes** de cerrar, dentro de la misma operación de cierre.
- No guardar el resultado ni reutilizar uno anterior.

Eso achica la ventana, pero no la elimina: no hay una transacción que abarque a los dos servicios.
Es un límite aceptado. Cerrarla del todo exigiría que el cierre del curso impida antes que entren
intentos nuevos; ese control corresponde a Cursos y sigue pendiente.

## Quién puede llamarlo

Es una consulta de servicio a servicio, por el API Gateway:

- `llm.evaluation.pending.trusted-service` (variable `LLM_EVALUATION_PENDING_TRUSTED_SERVICE`):
  el servicio que puede consultar. Por defecto es `course-service`. Si se configura vacío, toda
  llamada responde `401`, incluido el acceso local de desarrollo, y cursos no puede archivar
  cohortes (la consulta es fail-closed).
- `llm.evaluation.pending.required-scope`: `llm.evaluation.pending.read` por defecto. Lo tiene
  que habilitar el equipo del API Gateway.
- El usuario delegado (`X-Delegated-User`) es **opcional**. Si viene, queda en el log. Si viene
  pero no es válido, responde `403`.

| Situación | Respuesta |
|---|---|
| Servicio y scope correctos | `200` |
| Otro servicio, sin el scope, o sin servicio configurado | `401` |
| `X-Delegated-User` presente pero inválido | `403` |

Para esto se agregó `GatewayIdentitySupport.requireServiceOnly`, que exige solo servicio y scope.
Los métodos existentes, que además exigen un usuario delegado, no cambiaron.

## Decisiones tomadas

Acordadas con el responsable de la épica el 2026-10-09.

| Decisión | Motivo |
|---|---|
| Cuentan los tres estados sin nota, sin excepciones | La US dice que un diferido con reintento programado «dentro de la ventana acordada» no cuenta. Esa excepción deja pasar justo el riesgo que se quiere evitar, y la ventana no está definida en ningún lado. **Es un desvío respecto del texto de la historia.** |
| Endpoint nuevo en lugar de cambiar el existente | El existente lista otra cola, para otro actor. Cambiarlo rompería a quien ya lo usa. |
| Sin prefijo `/internal/` en la ruta | No existe en el repositorio: toda ruta privada vive bajo `/api/llm/**` y entra por el API Gateway. |
| `401` cuando falta el servicio o el scope | Es lo que responde el resto del servicio. |
| Un curso inexistente responde `200` con cero | Este servicio no conoce los cursos: no puede distinguirlo de un curso sin pendientes. |
| No se audita cada consulta | Es una lectura frecuente que no cambia estado. El registro del bloqueo es de quien lo aplica. |
| Sin migración | `deferred_evaluations` ya tiene índice por cohorte. |

## Limitaciones conocidas

- **Entre la consulta y el cierre puede aparecer un pendiente.** Ver la sección «La respuesta es una
  foto, no un bloqueo».
- **Durante una caída del evaluador, ningún curso afectado se puede cerrar** hasta que se resuelvan
  los intentos diferidos. Es el comportamiento buscado.
- **Un intento que agotó sus reintentos bloquea el curso hasta que alguien lo reprocese.** No se
  resuelve solo, y hoy no existe un mecanismo para reprocesarlo: ver el punto 3 del flujo.
- **Los avisos que terminan en la dead-letter no se cuentan.** Un `ATTEMPT_CLOSED` rechazado nunca
  llega a la cola de diferidos: ni el que vino mal formado ni el que se rechazó por otro motivo
  aunque trajera el curso válido (por ejemplo, un desafío sin calibración asignada). Ese intento
  no tiene nota y el bloqueo no lo ve. Cuando la dead-letter guarde el curso en sus metadatos
  (tarea #5007), ese segundo caso se podría contar.
- **La compuerta de calibración sigue apagada.** Se prepara la lectura de esa cola, sin
  habilitar el encolado ni modificar el worker. El worker actual solo pasa filas a `RUNNING`;
  todavía no las evalúa ni completa.
- **Una fila de calibración en `RUNNING` cuenta, y hoy no sale nunca de ese estado.** Se cuenta
  porque el intento sigue sin nota. Cuando el worker evalúe y cierre esas filas, van a pasar a
  `COMPLETED` o `FAILED`, que no cuentan. Hasta entonces, con la compuerta encendida, una fila
  en `RUNNING` dejaría el curso con un pendiente permanente. Por eso #7804 no debe cerrarse ni
  la compuerta activarse hasta que ese flujo esté completo.
- **La lectura no limpia las colas.** Publicar una nota excluye el intento del conteo aunque
  quede una fila antigua; no modifica sus estados ni sustituye el trabajo pendiente del worker.

## Pendientes

| Pendiente | Quién decide | Nuestra posición |
|---|---|---|
| Acuerdo escrito con el servicio de cursos (#5018) | Servicio de cursos | Que consulten antes de cerrar, rechacen el cierre con pendientes, y no cierren ante un error o una demora nuestra. |
| Nombre del servicio llamador | Servicio de cursos | Sin valor inventado: se configura cuando lo confirmen. |
| Habilitar el scope `llm.evaluation.pending.read` | Equipo del API Gateway | Igual que `llm.evaluation.read`. |
| Ajustar el texto de la US sobre la «ventana» | Product Owner | La evidencia es la descripción del pull request. |
| Cómo se reprocesa un intento que agotó sus reintentos | Tema 05 y equipo del evaluador | Sin acuerdo. Tema 05 no reenvía `ATTEMPT_CLOSED`; hace falta definir quién lo dispara y por qué vía. |
| Que la cola de calibración reciba intentos | Tema 05 | Depende de que activen el `ATTEMPT_CLOSED` con el desafío. |

## Pruebas

- `GatewayIdentitySupportTest`: servicio y scope sin delegado, con delegado válido, con delegado
  inválido, otro servicio, sin scope, sin llamador y acceso local.
- `PendingEvaluationAuthorizationTest`: servicio configurado, y rechazo de toda llamada cuando no
  hay servicio configurado.
- `PendingEvaluationCountServiceTest`: devuelve el conteo del puerto y deja el log de la consulta,
  con y sin usuario delegado.
- `CoursePendingEvaluationCountIT`, contra la base real: curso con pendientes en los tres estados,
  curso sin pendientes, intento con nota que no bloquea, bloqueo que se levanta al publicarse,
  aislamiento entre cursos, coincidencia con el listado docente, usuario delegado opcional y
  llamadores no autorizados. Para #7804 agrega `QUEUED`/`RUNNING` de calibración, estados
  finales excluidos, aislamiento por la asignación del desafío, deduplicación entre colas,
  fecha más antigua y exclusión por nota publicada sin modificar las filas originales.

El registro y la evidencia de la preparación están en
[`conteo de calibración #7804`](../../../registro/2026-10-11-evaluador-conteo-calibracion.md).
