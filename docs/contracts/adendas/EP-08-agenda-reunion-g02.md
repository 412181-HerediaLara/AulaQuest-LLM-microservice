# Agenda · Reunión G03 (llm-service, moderador) ↔ G02 (chat + notificaciones)

> **REEMPLAZADA (2026-10-06)** por [`../CONTRATO-MODERACION-LLM-CHAT.md`](../CONTRATO-MODERACION-LLM-CHAT.md): los puntos de esta
> agenda están cerrados ahí. Se conserva como historia.

> Fecha: 2026-09-30 · Objetivo: **firmar la adenda 1.2.0** ([`EP-08-moderation-context-severity.md`](EP-08-moderation-context-severity.md)) — `INT-01`.
> Cada punto trae **nuestra propuesta**. G02 responde ✅ acepta / ✏️ cambia / ❌ rechaza.
> Fuente de los choques: historias de G02 en Taiga (HU4/1–HU4/5, épica #16).

## 🧠 En una línea

Ustedes marcan con su diccionario qué mensajes son sospechosos; nosotros los verificamos con IA y les
devolvemos **pasa / no pasa / esperá** + **qué tan grave**. Todo lo demás (avisos, apelación, evidencia) es de ustedes.

## 1. Quién hace qué

| # | Tema | Propuesta G03 | G02 |
|--:|---|---|:-:|
| 1 | **Solo candidatos** (D-1) | Nos llaman solo con los mensajes que su diccionario marcó. El resto se publica sin pasar por nosotros. (HU4/1 dice "todo mensaje"; HU4/5 ya habla del pre-filtro de G02) | ☐ |
| 2 | **Lista de disparo** (D-2) | El diccionario incluye amenazas y acoso **sin insultos** ("sé dónde vivís", "a la salida") | ☐ |
| 3 | **Spam, compartir soluciones, base64** | Los cubre **su diccionario** (HU4/2). omni y Llama Guard no detectan eso. Nosotros cubrimos insultos, acoso, amenazas, sexual y violencia | ☐ |
| 4 | **Circuito humano** (D-3) | Apelación, incidentes, retención y purga son de G02 (HU4/4, HU4/5). Cuando se firme, borramos nuestro código de eso y **dejamos de emitir `MESSAGE_UNBLOCKED`** | ☐ |
| 5 | **Aviso de ALTA** (D-4) | Lo disparan ustedes: desde la respuesta directa **y** desde el evento diferido si un PENDING termina en ALTA. Nosotros no mandamos notificaciones | ☐ |

## 2. El pedido (`POST /api/llm/moderation/v1/decisions`)

| # | Tema | Propuesta G03 | G02 |
|--:|---|---|:-:|
| 6 | **Id del mensaje** | `idempotency_key` = su `mensaje_id` (UUID). El evento lo devuelve como `messageId` | ☐ |
| 7 | **Contexto** (D-7) | `context` con posiciones `-2`, `-1` y `+1` (el `+1` es opcional), máximo 512 caracteres por mensaje | ☐ |
| 8 | **Idiomas** | Campo opcional `language`: `es` \| `en` \| `pt` (por defecto `es`). Lo probamos y calibramos para los tres. "Encuestas" (`origen`) queda para más adelante | ☐ |
| 8b | **Origen del mensaje** | Campos **opcionales** `course_id`, `sender_id` y `sender_role`. La cola de re-moderación los necesita para particionar por curso (`curso_cohorte_id`, regla de plataforma) y auditar. ¿Nos mandan el id del **curso** o el de la **cohorte**? ¿Pueden mandar el rol en cada pedido? Sin ellos guardamos NULL y todo sigue andando | ☐ |

## 3. La respuesta

| # | Tema | Propuesta G03 | G02 |
|--:|---|---|:-:|
| 9 | **Cuándo se bloquea** | **BAJA nunca bloquea.** `BLOCK` solo con severidad MEDIUM o HIGH, según nuestros umbrales calibrados | ☐ |
| 10 | **Nombres de severidad** | En inglés: `LOW` / `MEDIUM` / `HIGH`, iguales en la API y en Kafka (estándar Kafka). Ustedes traducen en la UI | ☐ |
| 11 | **Categoría** | Campo nuevo `category` con valores generales (`OFFENSIVE`, `HARASSMENT`, `THREAT`, `SEXUAL`, `VIOLENCE`), **solo para el panel del docente/ADMIN, nunca para el alumno** | ☐ |
| 12 | **`decision_id`** | Siempre viene, también en `ALLOW` | ☐ |

> Los puntos 8, 10 y 11 cambian el contrato: **1.2.0 → 1.3.0**. Si se aceptan, publicamos el YAML y los ejemplos el jueves.

## 4. Si la IA está caída

| # | Tema | Propuesta G03 | G02 |
|--:|---|---|:-:|
| 13 | **PENDING** | Si ningún proveedor contesta en 800 ms, respondemos `PENDING`. **Nunca `ALLOW` automático** | ☐ |
| 14 | **Qué hace G02 con PENDING** | Muestra "en revisión" (no "no se pudo enviar") y espera nuestro evento. Opcional: reintentar con la **misma** `idempotency_key`, que devuelve la última decisión sin volver a gastar cuota | ☐ |
| 15 | **Su timeout** | Si su llamada vence sin respuesta, lo tratan como `PENDING` y no publican | ☐ |

## 5. Kafka

| # | Tema | Propuesta G03 | G02 |
|--:|---|---|:-:|
| 16 | **Topic y clave** | `MODERATION_DECISION_RESOLVED` va por **`llm.events`**, clave `messageId`. Filtran por `eventType` con su propio consumer group. ¿Quién crea el topic en el broker? | ☐ |
| 17 | **Sobre** | 6 campos: `eventId`, `eventType`, `eventVersion: 1`, `timestamp`, `producer`, `payload`. Payload en camelCase: `messageId`, `decision`, `severity`, `category`, `decisionId`, `resolvedAt` | ☐ |
| 18 | **Reversiones del docente** (H05-08) | G02 publica `MODERATION_DECISION_REVERSED` con `decisionId` + texto **anonimizado** + contexto, para que recalibremos | ☐ |

## 6. Cierre

- Seguridad: principal de servicio `chat-service`, scope `llm.moderation.decide`, siempre por el Gateway.
- Latencia: p95 ≤ 1,2 s del lado de G02 (el nuestro corta a los 800 ms).
- Firma: nombre + fecha en la adenda. Guardamos el SHA-256 del YAML para el chequeo en CI (`INT-02`).
- Próximo paso: el viernes 02/10 probamos la conexión (ellos llaman por el Gateway + consumen `llm.events`).

| Equipo | Nombre | Fecha |
|---|---|---|
| G03 `llm-service` | | |
| G02 chat + notificaciones | | |
