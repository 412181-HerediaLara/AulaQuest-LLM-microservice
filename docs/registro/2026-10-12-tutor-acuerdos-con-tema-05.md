# Tutor — acuerdos y respuestas a Tema 05 para el cierre de su sprint

Fecha: 2026-10-12. Épica «G03 — Tutor». Responde el pedido consolidado de Tema 05 del
2026-10-11 por sus US #6397, #6401, #6405 y #6409.
Estado: respuesta enviada el 2026-10-11. Este registro deja en el repositorio qué se respondió,
qué quedó comprometido y qué no se va a hacer en este sprint.

Cómo leerlo: **hoy** significa que está en el código de `develop` y se leyó para responder, sin
volver a ejecutarlo. **Comprometido** es trabajo de Tema 07 con fecha en este sprint.
**No previsto** es algo que no existe y no se va a cambiar en este sprint.

## Compromisos de Tema 07

| Compromiso | Estado |
|---|---|
| Devolver `origin` e `incident_reason` en la respuesta del tutor (su tarea #6408) | **Cumplido.** Integrado en `develop` el 2026-10-12 (`59e6364b`), contrato 3.9.0. Ver [el registro del cambio](2026-10-12-tutor-origen-y-motivo-en-la-respuesta.md) |
| Pruebas de que `expected_solution` no se filtra, con un marcador sintético, y registrar solo el tipo de error cuando el modelo falla (su tarea #6568, casos P01 a P08) | **Cumplido**, tarea #8294. Ver [el registro de las pruebas](2026-10-12-tutor-privacidad-de-la-solucion-de-referencia.md) |

El resto de lo respondido describe cómo funciona hoy el tutor.

## 1. Metadatos e incidentes (#6408)

- Se aceptan los dos campos opcionales y el valor nuevo `codigo_reemplazado`.
- Precisión que se les hizo: `origin: model` puede venir con motivo. Cuando solo se oculta el
  código, el origen es `model` y el motivo `codigo_oculto`.
- Orden de despliegue acordado: Tema 05 primero, para que su persistencia nueva ya exista cuando
  lleguen los campos.

## 2. Continuidad e idempotencia (#7670)

| Pregunta | Hoy |
|---|---|
| Tema 05 cierra el intento durante la consulta | `llm-service` no consulta el estado del intento. El pedido aceptado termina, guarda la respuesta y completa la clave. No hay cancelación remota. No hay una prueba que corte la conexión a mitad de la llamada |
| Alcance de la clave | Operación, servicio llamador, alumno y clave |
| Qué se compara | Intento, desafío, cohorte, alumno, mensaje, riesgo y conversación. `expected_solution` no entra |
| Retención | No vence: no hay purga de esa tabla |
| Misma clave y mismo cuerpo, ya completada | Devuelve lo guardado. No llama al modelo, no audita y no descuenta cuota |
| Misma clave, original en curso | `409` |
| Misma clave, otro cuerpo | `422` |
| Pedido rechazado con `429` | La clave se libera |
| Se pierde la respuesta en el camino | El servicio termina igual. Se recupera reenviando la misma clave con el mismo cuerpo. No hay otro endpoint |
| `unavailable` | Es terminal: `200`, guardado bajo la clave. Un reintento real necesita una clave nueva y consume cuota |

Límite conocido que se les declaró: si el servicio o la base fallan entre reservar la clave y
completarla, la clave queda respondiendo `409` y no se recupera sola.

**No previsto:** un mecanismo para retener una consulta varios segundos en el proveedor de
prueba. El modelo de prueba lento demora 250 ms fijos. Se les sugirió seguir usando su doble de
prueba para ese caso.

## 3. Privacidad de la solución de referencia (#6568)

- Hoy `expected_solution` se usa solo en el guardarraíl de salida, en memoria. No entra al prompt
  ni al historial, no se guarda, no entra a la auditoría ni a la huella de idempotencia, y no hay
  camino hacia el material del curso. Es lectura de código: las pruebas son el compromiso de arriba.
- Punto que hoy no cumple: cuando el modelo no responde, el log registra el mensaje de la
  excepción del proveedor. Se corrige junto con las pruebas.
- Cuando la salida coincide con la referencia, Tema 05 recibe el texto fijo de reemplazo con
  `state: completed`. Se guarda el reemplazo, nunca el original.
- Límite declarado: la detección es estructural. No detecta una fuga parcial menor, una
  explicación en prosa ni una traducción a otro lenguaje.

**No previsto:** un tope de tamaño propio para `expected_solution`. Hoy no hay tope y no se trunca;
el límite efectivo es el de autoría de Tema 05 (65.536 bytes). Agregar un rechazo sería un cambio
de contrato.

## 4. Contexto, identidad y transporte (#7669)

- Campos obligatorios: `attempt_id`, `challenge_id`, `course_cohort_id`, `learner_id`, `message` y
  `risk_level`. Opcionales: `conversacion_id` y `expected_solution`.
- El tutor no recibe enunciado ni código del alumno. Sumarlos sería otro cambio de contrato.
- Lo implementado es un POST síncrono, sin streaming y sin código del IDE.
- Al reutilizar una conversación se verifican alumno, desafío y cohorte. **No se verifica el
  intento**: si Tema 05 quiere una conversación por intento, la sostiene su cliente.
- Identidad: servicio `practical-challenge-service` con scope `llm.tutor.interact`. La audiencia
  la valida el API Gateway. `conversacion_id` no se renombra.
- Matrícula: según confirmó Tema 05, la verifica la plataforma al abrir el intento. Queda el
  límite ya documentado en `ep-05/tutor-como-funciona.md`.

## 5. Política, riesgo y enforcement (#6402, #6403, #6404)

- El riesgo lo fija Tema 05; `llm-service` lo recibe y no lo deriva. El tutor no conoce la
  modalidad del desafío.
- Pasar su modalidad de hackathon a `medium` no requiere cambios de Tema 07 y no hay objeción.
- No existe un campo de política por desafío ni su versión. Un `risk_level` ausente o desconocido
  se rechaza con `422`. La brecha que ellos llaman P11 permanece.
- El enforcement pedagógico real necesita un modelo real asignado al tutor.

**No previsto:** un caso de regresión para su issue sobre el falso rechazo de un pedido legítimo
de pista. El punto donde puede confundirse es el clasificador de intención, y medirlo con sentido
requiere el modelo real.

## 6. Cuotas, reset y espera (#6410, #6569, #6412)

Son valores por defecto de configuración. **Tema 07 confirmó qué está implementado; no aprobó
valores**: eso corresponde a Backoffice y a Plataforma.

| Cuota | Valor por defecto | Ámbito | Almacenamiento | Reset |
|---|---|---|---|---|
| Por desafío | 15 | Alumno, cohorte y desafío, sumando intentos | Durable | No tiene |
| Diaria | 60 | Alumno | En memoria, por instancia | 00:00 UTC |
| Por intento | No existe | — | — | — |

| Caso | Consume la diaria | Cuenta para el tope por desafío |
|---|---|---|
| Corte del guardarraíl de entrada | No | No |
| Corte del clasificador de intención | Sí | No |
| Respuesta del modelo, con o sin intervención de salida | Sí | Sí |
| `unavailable` | Sí | Sí |
| Repetición de una clave completada | No | No |
| Pedido rechazado con `429` | No | No |

- Limitación declarada del piloto: la cuota diaria se pierde al reiniciar y no se comparte entre
  réplicas.
- Las dos cuotas responden `429` con el mismo `type`. Solo la diaria trae `Retry-After`.
- Tiempos: 2,5 s del tutor contra 3 s del API Gateway. Los 2,5 s cubren el clasificador y la
  llamada al modelo, no el guardarraíl de salida, el guardado ni la serialización. No es un SLA.

## Pendiente con Tema 05 y con otros equipos

| Qué | De quién depende |
|---|---|
| Sesión de prueba conjunta por el API Gateway | Tema 05, quien opere el servidor y la integración del cambio de metadatos |
| Propagación de `Retry-After` por el API Gateway: su código no la quita, pero no está probada | Prueba conjunta |
| Ratificación de los valores de cuota | Backoffice y Plataforma |
| Qué hace su cliente con un `incident_reason` que no conoce | Tema 05. Ver [la revisión de compatibilidad](2026-10-12-compatibilidad-con-tema-05.md) |
