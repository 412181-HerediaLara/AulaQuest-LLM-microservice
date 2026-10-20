# Generador — prueba con modelo real después del tope propio de tokens

Fecha: 2026-10-20. Épica «EP-11 · Generador de preguntas teóricas».
Prueba local, sin cambios de código, contratos, base de datos ni configuración.

## Por qué

El [tope propio de tokens del generador](2026-10-20-generador-tope-tokens.md) (PR 248) se hizo porque
con 512 tokens `gpt-oss-120b` gastaba el tope razonando y la pregunta llegaba vacía. Ese registro dejó
pendiente medirlo con el modelo real y evaluar por primera vez la calidad de lo que genera.

## Entorno

- `develop` en `8b752c068`, con el PR 248. Imagen construida desde el `Dockerfile` del repositorio.
- `compose.yaml` + `compose.generador-demo.yaml` + `compose.debug.yaml`, en un proyecto aparte.
  Productor `real` y material en memoria de la demo (`labs/html/generador-demo/material.json`, tres
  documentos de Programación III).
- Modelo: `openai/gpt-oss-120b` en Groq, con una key de prueba creada para esto. La key se cargó en el
  servicio local con el script de la persona dueña de la clave; no pasó por el repositorio ni por el chat.
- Pedidos con la identidad del gateway simulado de la demo (`admin-service`, `llm.generator.manage`) en
  la cohorte de la demo.

## Pedidos

| Pedido | Parámetros | Resultado |
|---|---|---|
| q1 | 8 preguntas, los 4 tipos, dificultad 50/25/25, unidades 1 y 2, con tema y consigna | `READY` en el primer intento, 25 s |
| q2 | 8 preguntas, opción múltiple 75 % y verdadero/falso 25 %, dificultad media/difícil, unidades 2 y 3 | `READY` en el tercer intento: dos errores sueltos del proveedor tumbaron los dos primeros |
| q3 | 8 preguntas de palabra única y desarrollo sobre la unidad 1 sola | `FAILED` con `INSUFFICIENT_MATERIAL`, sin llamar al modelo: el material no alcanzaba para 8 preguntas. Es el comportamiento esperado |

Además se regeneró una pregunta de q2 y se aprobó el conjunto de q1 (8 aprobadas, versión `APPROVED`).

## Medición del tope

Registro del AI Gateway (`llm.ai_call_log`, función `GENERATOR`, modelo `openai/gpt-oss-120b`):

| Resultado | Llamadas | Tokens de salida (mín / prom / máx) | Latencia promedio |
|---|---|---|---|
| `OK` | 25 | 194 / 658 / 1437 | ~2 s |
| `PROVIDER_ERROR` | 2 | — | — |
| `INVALID_RESPONSE` (respuesta vacía) | 0 | — | — |

- **Ninguna respuesta vacía.** Antes del tope propio fueron 5 de 7.
- **16 de las 25 respuestas usaron más de 512 tokens**: con el tope anterior habrían fallado.
- **Ninguna llegó al tope de 2048.**
- Los dos `PROVIDER_ERROR` («El proveedor no pudo completar la operación») son fallas del proveedor; el
  log no registra el código HTTP, así que no se puede saber si fueron límite de capacidad.

## Calidad de las preguntas

Se revisaron las 16 preguntas de q1 y q2, y la regenerada, contra el material de la demo.

**Lo que funciona bien**

- Todas se basan en el material, sin inventar contenido.
- Verdadero/falso y palabra única: correctas en todos los casos.
- Desarrollo: respuestas esperadas completas y fieles al material.
- Algunas están bien logradas, por ejemplo «En una estructura condicional, la sentencia if y la sentencia
  switch ambas evalúan expresiones booleanas…» (falsa), que obliga a razonar sobre el material.

**Problemas, sobre todo en opción múltiple**

| Problema | Ejemplo |
|---|---|
| Más de una opción correcta: los distractores son otras frases verdaderas del mismo fragmento | «¿Qué describen las aserciones en una prueba automática?»: la primera y la cuarta opción son correctas. Al regenerarla, quedaron cuatro opciones verdaderas |
| Opción ambigua | Excepciones no comprobadas: «Pueden omitirse sin necesidad de declararlas» también se deduce del material, además de la opción marcada |
| El enunciado nombra «el fragmento», que el alumno no ve | «Según el fragmento, ¿cuál es la característica…?», «…según el fragmento proporcionado» |
| Distractores flojos | «¿Qué sentencia elige entre varios casos?», con opciones como «estructura condicional» o «Anidar condiciones», que no son sentencias |
| Dificultad poco ajustada | «El conjunto permite elementos repetidos» marcada como media |

El docente revisa y aprueba cada pregunta antes de usarla, así que estos errores se pueden atajar, pero
le suman trabajo. Opción múltiple es el tipo que más corrección necesita.

## Conclusiones

1. **El tope propio resolvió las respuestas vacías** con `gpt-oss-120b`.
2. **Una falla aislada del proveedor sigue tumbando el pedido entero** (q2): se reintenta todo y se
   pierden las preguntas ya generadas. Confirma la mejora pendiente de marcar esa pregunta como
   `generation_failed` en lugar de fallar el pedido.
3. **La calidad de opción múltiple necesita trabajo en las instrucciones del generador**: distractores
   falsos y plausibles (no otras frases verdaderas del material) y enunciados que no mencionen «el
   fragmento». Opcionalmente, una verificación de que haya una sola opción correcta.
4. La validación de material suficiente (`INSUFFICIENT_MATERIAL`) funciona y evita llamadas inútiles.

Ninguna de estas mejoras se implementó en esta prueba. Quedan resumidas en
[el pedido de generación](../03-capacidades-de-ia/05-pedido-de-generacion.md), sección «Con un modelo real».

## Qué no cubre

- El servidor: el generador sigue apagado ahí y sin modelo asignado.
- La pantalla del front: está oculta (`GENERATOR_ENABLED = false` en el front compartido).
- Otros modelos permitidos (`gpt-oss-20b`, `qwen3.8-27b`).
