# Moderación con mucho volumen: problema y solución

> **Fecha:** 2026-10-15 · **Estado:** propuesta para discutir; nada implementado · **Para:** G03 (llm-service), G02 (chat/notificaciones) y el equipo del API Gateway
> **Relacionado:** el contrato (§2, reglas 7 y 8; D-8 y D-9) y `docs/contracts/moderacion-corpus/README.md` (la corrección del diccionario es lo que hace
> crecer el volumen) y la PR [2026-P4-BE/tpi-notifications#176](https://github.com/2026-P4-BE/tpi-notifications/pull/176),
> que ya amplía el diccionario.

---

## 1. El problema en una línea

**El moderador está preparado para que los proveedores de IA fallen, pero no para recibir muchos mensajes a la vez.**
Cuando corrijamos el diccionario, la cantidad de consultas a la IA se multiplica, y hoy no hay nada que la regule.

## 2. Por qué ahora importa

El diccionario existe para que la IA no reciba los mensajes fáciles de clasificar. Hoy casi no le manda nada (3 de
cada 160 casos), así que el volumen no se nota. Pero eso es justamente lo que está mal: las amenazas y los mensajes
dudosos no llegan a la IA.

Al corregirlo, la IA pasa a ver todo lo dudoso. Estimación para un examen con **120 alumnos** (lo que exige el
proyecto, RF-NFR-03) que mandan **1 mensaje por minuto** cada uno:

| Diccionario | Mensajes que llegan a la IA | ¿Alcanza el proveedor principal (~2 por minuto)? |
|---|---|---|
| Hoy | ~2 por minuto | Sí, pero porque la IA casi no se usa |
| Con los términos dudosos como SUSPECT | **~58 por minuto** | No: se satura en segundos |
| Además con los disparadores de amenaza | **~79 por minuto** | No: todo depende del segundo proveedor, cuyo límite **no está medido** |

**La seguridad no se rompe:** un mensaje que no se pudo verificar queda «en revisión» y nunca se publica solo.
**Lo que se rompe es la experiencia:** en un pico, muchos mensajes pueden quedar «en revisión» varios minutos.

## 3. Qué protecciones hay hoy

| Dónde | Protección | Qué hace en un pico |
|---|---|---|
| Chat | Límite de envío por usuario | Frena a un alumno que manda en ráfaga |
| Chat | Caché y diccionario | Solo lo dudoso llega a la IA |
| Chat | Retención en revisión | Si la IA no responde, el mensaje espera y no se publica |
| Gateway | 64 llamadas simultáneas como máximo por servicio, timeout de 3 s | El exceso se rechaza al instante y chat lo deja «en revisión» |
| llm-service | Corte por proveedor (1,8 s) y circuit breaker | Si un proveedor se satura, pasa al otro; si los dos caen, responde «en revisión» al instante |
| llm-service | Corte total de 2,1 s | Ninguna consulta tarda más de eso |
| llm-service | Cola de revisión en la base | Guarda lo que no se pudo decidir y lo reintenta (10 cada 2 s, 5 intentos, hasta 24 h). Funciona con varias instancias y tiene métricas |
| llm-service | Idempotencia por mensaje | Los reintentos de chat no vuelven a gastar cuota si el mensaje ya se decidió |

## 4. Qué falta (causas)

| # | Hueco | Efecto en un pico |
|---|---|---|
| V1 | **No hay un límite propio hacia los proveedores.** Existe uno configurado (`resilience4j.ratelimiter.contextualModeration`, 200 por minuto), pero ningún componente lo usa | Nos enteramos del límite cuando el proveedor ya rechaza (429), y el breaker se abre de golpe |
| V2 | **La cola no respeta la cuota.** El ritmo por proveedor (`calls-per-minute`) solo se usa al completar respuestas guardadas | Cuando un proveedor vuelve, la cola le manda unas 300 consultas por minuto, lo vuelve a saturar y el ciclo se repite |
| V3 | **Las consultas nuevas y la cola compiten por la misma cuota** | Un mensaje nuevo puede quedar «en revisión» porque la cola gastó la cuota en mensajes viejos |
| V4 | **El Gateway comparte el límite de 64 llamadas** entre todo llm-service: tutor, evaluador, RAG y moderación | Un pico del tutor puede dejar sin lugar a la moderación, y al revés |
| V5 | **Chat reintenta 3 veces en 10 s** sin respetar `Retry-After`, sin variar la espera y sin circuit breaker propio | Con llm-service saturado, la carga se triplica en el peor momento |
| V6 | **Cada consulta ocupa un hilo hasta 2,1 s** en llm-service, y en chat dentro de una transacción de base | Con mucho volumen se agotan los hilos o las conexiones antes que la cuota |
| V7 | **No hay meta de capacidad ni prueba de carga** | No sabemos cuánto aguantamos ni el límite real del segundo proveedor (omni) |
| V8 | **No hay alerta de saturación** pensada para el docente o el admin | Nadie se entera de que los mensajes están tardando hasta que los alumnos se quejan |

## 5. Solución

### 5.1 Meta de capacidad (contrato y documento 15)

Acordar y escribir en el contrato un objetivo medible, por ejemplo:

| Indicador | Meta en un pico de examen |
|---|---|
| Mensajes por minuto que entran a chat | 120 (120 sesiones, RF-NFR-03) |
| Tiempo de respuesta p95 de la consulta a la IA | ≤ 2,5 s |
| Mensajes que quedan «en revisión» | ≤ 5 % |
| Tiempo máximo en revisión | ≤ 5 minutos |
| Cola vaciada después del pico | ≤ 15 minutos |

### 5.2 Presupuesto de llamadas por proveedor (llm-service, V1-V3)

1. **Conectar el limitador** al camino en vivo, uno por proveedor, con su cuota real (safeguard ~2 por minuto; omni a
   medir). Sin espera: si no hay cupo, se pasa al siguiente proveedor al instante y, si ninguno tiene cupo, se responde
   «en revisión».
2. **Reservar cupo para lo nuevo:** por ejemplo, el 70 % de la cuota para consultas en vivo y el 30 % para la cola.
   La cola usa también lo que sobre de la parte en vivo.
3. **La cola respeta el ritmo** de cada proveedor y procesa primero los mensajes más viejos, sin superar la cuota.
4. **Todo configurable desde el backoffice:** cuotas, reparto en vivo/cola y ritmo, en el grupo «Cuotas» del documento 15.
   El admin ve cuánta cuota se está usando.

### 5.3 Separar la moderación en el Gateway (equipo del Gateway, V4)

Darle a `/api/llm/moderation/**` su propio límite de llamadas simultáneas, separado del tutor y del evaluador. Así un
pico de un lado no bloquea al otro.

### 5.4 Reintentos que no empeoren la carga (chat, V5 y V6)

- Respetar `Retry-After` cuando llega un 429 o un 503.
- Variar la espera entre reintentos al azar, para que no reintenten todos a la vez.
- **Circuit breaker en chat:** si llm-service está saturado, dejar el mensaje «en revisión» directamente, sin llamar.
  La cola de llm-service lo va a resolver igual.
- Hacer la llamada fuera de la transacción de base (corrección C11).

### 5.5 Plan para exámenes

1. **Aviso previo:** el contrato (§10) ya pide que chat avise a llm-service antes de un pico. Hacerlo un paso fijo
   del calendario de exámenes.
2. **Más capacidad ese día:** clave paga del proveedor principal o más peso para omni durante el examen.
3. **Más instancias de llm-service:** el servicio y la cola ya funcionan con varias instancias.

### 5.6 Visibilidad (V8)

- En el **Resumen del backoffice:** consultas por minuto, cuota usada por proveedor, mensajes en revisión y
  antigüedad del más viejo.
- **Alerta al admin** si los mensajes en revisión superan la meta durante más de N minutos (configurable).

### 5.7 Prueba de carga (V7)

1. Con los **proveedores simulados** (perfil `demo` de llm-service) y 120 sesiones: medir p95, porcentaje «en
   revisión», tiempo en revisión y cuánto tarda en vaciarse la cola.
2. Una prueba corta con los **proveedores reales** para conocer el límite de omni.
3. Repetirla cada vez que cambie el diccionario de forma importante, porque cambia el volumen.

## 6. Pasos

| Paso | Qué | Dueño | Listo cuando |
|---:|---|---|---|
| 1 | Acordar la meta de capacidad (5.1) y agregarla al contrato | G02 + G03 | Firmada |
| 2 | Prueba de carga inicial con proveedores simulados | G03 | Hay números de base |
| 3 | Limitador por proveedor y reparto en vivo/cola (5.2) | G03 | La cola nunca supera la cuota |
| 4 | Reintentos y breaker en chat (5.4) | G02 | Con llm-service saturado, la carga no se multiplica |
| 5 | Límite propio para la moderación en el Gateway (5.3) | Gateway | Un pico del tutor no afecta a la moderación |
| 6 | Métricas y alerta en el backoffice (5.6) | G03 | El admin ve la saturación antes que los alumnos |
| 7 | Medir el límite real de omni y decidir el plan de exámenes (5.5) | G03 | Plan escrito |
| 8 | Repetir la prueba de carga | G03 + G02 | Se cumple la meta de 5.1 |

## 7. Criterios de aceptación

1. Con 120 mensajes por minuto, el p95 de la consulta es ≤ 2,5 s y ≤ 5 % queda «en revisión».
2. Ningún mensaje queda «en revisión» más de 5 minutos durante el pico.
3. Cuando un proveedor vuelve después de una caída, la cola no lo satura otra vez.
4. Un pico del tutor no hace que la moderación responda «en revisión».
5. Con llm-service caído, chat no reintenta en ráfaga: deja los mensajes en revisión y se recupera solo.
6. El admin ve en el backoffice la cuota usada y los mensajes en revisión, y recibe una alerta si se supera la meta.
