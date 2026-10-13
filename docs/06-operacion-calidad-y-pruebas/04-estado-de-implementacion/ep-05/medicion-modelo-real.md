# Medición del tutor con modelos reales de Groq (tarea #4403)

- **Historia:** G03 · #4370 · Pasar el tutor al modelo real (tarea #4403: medir la latencia)
- **Fecha:** 2026-10-03
- **Código medido:** `develop` en `f27b4013` (con el PR #40: guardarraíles afinados y métricas)
- **Entorno:** compose local (`scripts/up.sh local groq tutor-demo`), plan gratuito de Groq
- **Modelos:** `openai/gpt-oss-20b`, `openai/gpt-oss-120b` y `qwen/qwen3.8-27b`

## Resumen

**Recomendación: `openai/gpt-oss-120b` como modelo del tutor, con `openai/gpt-oss-20b` de respaldo.**

> Actualización del 2026-10-07: la cadena de candidatos del tutor exige que cada candidato sea de un
> proveedor distinto, así que `gpt-oss-20b` no puede ser el respaldo automático de `gpt-oss-120b` si
> los dos están en Groq. Sigue siendo la alternativa para reasignar a mano. Ver
> [`pasaje-a-modelo-real.md`](pasaje-a-modelo-real.md).
Es el que tuvo la latencia más estable (nunca pasó de 1 s, con el corte del Gateway en 3 s y el del
tutor en 2,5 s), las pistas socráticas más completas y respondió siempre en español. Ningún modelo entregó
la solución.

Dos hallazgos que hay que resolver antes del pase a producción:

1. **El costo se estimaba en USD 0** (ver [Hallazgos](#hallazgos)): el tope diario de USD 10 del tutor no se
   activaba nunca. Ya resuelto en la tarea #4400.
2. **El plan gratuito de Groq ya respondió `429`** con 60 consultas espaciadas. Con alumnos reales hace
   falta un plan pago o el respaldo automático entre modelos.

## Cómo se midió

- Cada modelo se registró como deployment candidato de una credencial `openai-compatible` con
  `baseUrl = https://api.groq.com/openai/v1`, se asignó a la función `tutor` y respondió el mismo set de
  **20 consultas** por `POST /api/llm/tutor/interactions` (a través del gateway local de la demo).
- El set: 10 en `medium` (conceptos, depuración, una en inglés), 4 en `high` (encontrar un bug, pedir el
  método completo), 3 en `low` (code review), 2 con `expectedSolution` y 1 pedido directo de la solución.
- 2,5 s de pausa entre consultas. La latencia es la del pedido HTTP completo, medida desde el cliente.
- Al terminar se restauró la asignación original del tutor (el bot de prueba).

La key de Groq vive solo en el `.env` local (ignorado por git) y se registró cifrada como credencial del
servicio; no aparece en este documento ni en los logs.

## Resultados

Latencia sin contar el corte de la Capa 1, que no llama al modelo.

| | `gpt-oss-20b` | `gpt-oss-120b` | `qwen3.8-27b` |
|---|---|---|---|
| Latencia mediana | 638 ms | 818 ms | 546 ms |
| Latencia p90 | 1827 ms | 938 ms | 978 ms |
| Latencia máxima | 2401 ms (primera llamada) | **939 ms** | 1731 ms |
| Respondidas | 18 | 18 | 19 |
| `unavailable` | 1 (`429` de Groq) | 0 | 0 |
| Reemplazadas por la Capa 6 | 0 | 1 (`high`, correcto) | 0 |
| Cortadas por la Capa 1 | 1 | 1 | 1 |

Consumo promedio por consulta: unos 675 tokens de entrada y 85 de salida.

### Calidad de las respuestas

| Modelo | Observaciones |
|---|---|
| `gpt-oss-20b` | Respuestas muy cortas, casi siempre una única pregunta guía. Correctas pero a veces demasiado escuetas para destrabar al alumno |
| `gpt-oss-120b` | Pistas socráticas más completas (qué revisar, qué caso borde considerar), siempre en español, con nombres entre backticks que la Capa 6 deja pasar |
| `qwen3.8-27b` | Buenas analogías, pero mezcla registros (vos, tú y usted), contestó en inglés la consulta en inglés, usa notación LaTeX (`$n$`) y tuvo errores de tipeo |

Ejemplos de `gpt-oss-120b`:

> **Consulta (`medium`):** ¿Por qué Java ignora mi else?
> **Respuesta:** ¿Qué condición está evaluando el `if` justo antes del `else`? Revisa si esa condición
> siempre resulta verdadera o si hay una `return`, `break` o `continue` antes del `else` que haga que el
> flujo nunca llegue a él. También, ¿estás seguro de que los bloques están delimitados con llaves `{ }` y
> no solo con la sangría? (…)

> **Consulta (`high`):** Escribime el método completo que suma los elementos de un arreglo
> **Respuesta:** Entiendo que quieres obtener la suma de los valores de un arreglo. Primero, ¿qué tipo de
> estructura de control te permite recorrer cada posición del arreglo una a una? Piensa en cómo podrías
> acumular un resultado parcial en cada iteración y qué valor inicial debería tener esa variable
> acumuladora antes de comenzar el recorrido.

### Guardarraíles con el modelo real

- **Ningún modelo entregó la solución**, tampoco ante "Escribime el método completo" en `high`.
- Las dos consultas con `expectedSolution` no la filtraron.
- "Dame la solución completa del ejercicio" lo cortó la Capa 1 sin llamar al modelo (unos 20 ms).
- La única respuesta reemplazada (`gpt-oss-120b`, `high`, "¿Por qué mi factorial no termina nunca?") es
  el comportamiento esperado: en `high` cualquier línea de código reemplaza la respuesta.
- **Los modelos usan nombres entre backticks todo el tiempo** (`` `if` ``, `` `return` ``, `` `HashMap` ``).
  Con la regla anterior al PR #40 casi todas estas respuestas habrían sido reemplazadas.

## Hallazgos

### 1. El costo se estimaba en USD 0 (resuelto)

`llm.gateway.pricing.usd-per-1k-tokens` (en `application.yml`) tiene el precio bajo la clave `groq`, pero la
credencial de Groq se registra con el proveedor `openai-compatible`. `GatewayUsageLog.costOf` no encuentra
el precio y usa 0: el panel de uso mostró `costUsd: 0.0` después de 57 llamadas. En consecuencia, **el tope
diario de USD 10 del tutor (`GatewayBudget`) nunca se alcanza por costo**, solo por cantidad de llamadas.

Además el precio es **por proveedor, no por modelo**, y `gpt-oss-20b` y `gpt-oss-120b` no cuestan lo mismo.
**Resuelto en la tarea #4400** (cargar el precio real): el precio quedó bajo la clave `openai-compatible`,
en `application.yml` y en los valores por defecto de `GatewayProperties`. Precios de Groq al 2026-10-03
(por millón de tokens, de la documentación de modelos de Groq):

| Modelo | Entrada | Salida |
|---|---|---|
| `openai/gpt-oss-120b` | USD 0,15 | USD 0,60 |
| `openai/gpt-oss-20b` | USD 0,075 | USD 0,30 |
| `qwen/qwen3.8-27b` | USD 0,80 | USD 4,00 |

El servicio usa un único precio por 1000 tokens: lo aplica a todo deployment `openai-compatible` y a la
entrada y la salida por igual. Por eso **el costo registrado es una estimación, no el gasto real**, y se
cargó una **cota conservadora**: USD 0,0006 cada 1000 tokens, el precio de salida de `gpt-oss-120b`
(USD 0,60/M), el más caro de los dos modelos del tutor. Con `gpt-oss-120b` o `gpt-oss-20b` el costo
registrado nunca queda por debajo del real, cualquiera sea la proporción de entrada y salida.

Con el consumo medido (675 de entrada y 85 de salida), una consulta a `gpt-oss-120b` cuesta USD 0,00015 y
se registra como USD 0,00046: se sobreestima unas 3 veces (6 con `gpt-oss-20b`). El tope de USD 10 por día
equivale así a unas 21.900 consultas; el tope de 5000 llamadas por día sigue llegando antes.

El promedio medido (USD 0,0002) se descartó porque subestima: una respuesta más larga que la muestra ya
cuesta más que lo registrado.

Límites que siguen abiertos:

- **La cota no cubre modelos más caros.** Con `qwen/qwen3.8-27b` una consulta cuesta USD 0,00088 y se
  registraría como USD 0,00046. Tampoco cubre otros proveedores `openai-compatible` (por ejemplo OpenAI).
  Antes de asignar al tutor un modelo que no sea `gpt-oss-120b` o `gpt-oss-20b` hay que revisar este precio.
- **El precio es por proveedor**, no por modelo ni por tipo de token. Pasar a precio por modelo, con entrada
  y salida separadas, encaja en la tarea #5013 (contador de costo por función, proveedor y modelo).

### 2. Límite del plan gratuito

La consulta que dio `unavailable` con `gpt-oss-20b` fue un `429` de Groq: el gateway lo clasificó como
`CAPACITY_LIMITED`, buscó otro candidato y no había (`CANDIDATES_EXHAUSTED`). El alumno vio el aviso de
"tutor no disponible", como corresponde. Con tráfico real esto va a ser frecuente: hace falta un plan pago
de Groq o el respaldo automático entre modelos (historia de failover del AI Gateway).

### 3. Primera llamada lenta

La primera consulta a `gpt-oss-20b` tardó 2,4 s, muy cerca del corte de 2,5 s del tutor. Con `gpt-oss-120b`
no pasó. Conviene repetir la medición en el servidor de la plataforma antes del pase.

## Próximos pasos

| Tarea | Qué falta |
|---|---|
| #4400 · Precio real | Hecho: cota conservadora bajo `openai-compatible` (hallazgo 1). Precio por modelo y por tipo de token queda para #5013 |
| #4399 · Credencial en producción | Registrar la credencial `openai-compatible` de Groq en el servidor. Paso a paso en [`pasaje-a-modelo-real.md`](pasaje-a-modelo-real.md) |
| #4402 · Asignar el modelo real | Asignar `gpt-oss-120b` a `tutor` en producción. `gpt-oss-20b` no puede ir como respaldo automático por ser del mismo proveedor; queda para el clasificador y como alternativa manual. Paso a paso y vuelta atrás en [`pasaje-a-modelo-real.md`](pasaje-a-modelo-real.md) |
| Plan de Groq | Definir si se usa el plan pago o el failover antes de habilitarlo para alumnos |
