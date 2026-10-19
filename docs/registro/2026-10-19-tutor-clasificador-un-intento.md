# Tutor — el clasificador de intención vuelve a tener un solo intento

Fecha: 2026-10-19. Épica «G03 — Tutor», capa 4, US #10761.
Sin cambios de contratos, base de datos ni configuración.

## Por qué

La capa 4 clasifica la intención del mensaje con la función `moderator` del AI Gateway antes de
llamar al modelo del tutor. Desde que se creó (2026-10-05) tiene **un solo intento** con tope de
1 segundo: lo que tarda se descuenta de los 2,5 segundos del turno, y si no llega, el mensaje pasa
al tutor sin clasificar.

El 2026-10-13 todas las funciones salvo el tutor empezaron a pasar por `FallbackInvocationExecutor`
(camino de respaldos globales). Ese camino reintentaba toda función que no fuera el tutor, así que
el clasificador volvió a tener hasta **3 intentos de 1 segundo**, más pausas: hasta unos 3,4 s, más
que el turno entero.

En la [prueba del servidor del 17/10/2026](2026-10-17-tutor-prueba-en-servidor.md) se vio una vez
(F1): el clasificador tardó 1616 ms en 2 intentos y al modelo del tutor le quedaron unos 94 ms. El
alumno recibió «el tutor no está disponible». Fue 1 caso de 35 mensajes que pasaron por la capa 4.

## Qué cambia

| Dónde | Qué |
|---|---|
| `FallbackInvocationExecutor.retries` | Regla única de reintento: no reintentan el tutor (tiene su propia cadena) ni `moderator`. `ModelInvocationService` usa la misma regla |
| `FallbackInvocationExecutor` | Con una función sin reintento, los respaldos globales comparten el tope de la llamada: cada respaldo recibe solo el tiempo que quedó, y si no queda nada no se prueba |

Resultado: el clasificador usa como máximo 1 segundo en total, y el modelo del tutor siempre
conserva al menos unos 1,5 segundos.

## Qué no cambia

- **La seguridad del tutor.** Las seis capas siguen iguales y en el mismo orden. Que un mensaje que
  el clasificador no llega a decidir pase al tutor ya era la regla (ver
  [cómo funciona el tutor](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-05/tutor-como-funciona.md),
  capa 4); las capas 1, 2 y 6 siguen activas.
- Qué mensajes se bloquean y los avisos que ve el alumno.
- Las demás funciones (evaluador, generador, moderación social): siguen reintentando como antes,
  con el tope completo en cada respaldo.

## Efectos esperables

- Menos «tutor no disponible» por plazo agotado.
- Algunos mensajes más sin clasificar: si el modelo del clasificador falla una vez, ya no se
  reintenta. Se ve en `llm.tutor.intents` con `unclassified` y en `llm.tutor.intent.failures`.
- Menos costo: no se pagan reintentos del clasificador.

## Pruebas

`ModelInvocationClassifierAttemptsTest`, con una política de tres intentos como la del servidor:

- El clasificador hace un solo intento por el camino de respaldos globales. Sin el cambio hacía 3.
- Otra función (`generator`) sigue haciendo 3.
- El respaldo del clasificador recibe solo lo que quedó del tope; si el principal agotó el tope,
  el respaldo no se prueba.
- Los respaldos de otras funciones conservan el tope completo.
