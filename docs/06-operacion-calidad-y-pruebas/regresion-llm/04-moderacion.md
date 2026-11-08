# Regresión de moderación contextual

El backend de moderación decide sobre un candidato y su contexto. La
prueba distingue el rechazo de una petición inválida, la clasificación
real de un proveedor y la contingencia que queda pendiente.

La referencia de entrada y salida es
[llm-service-v1-moderacion.openapi.yaml](../../contracts/llm-service-v1-moderacion.openapi.yaml).
Para operación del módulo usar también el
[runbook de moderación](../moderacion-runbook.md).

## Preparación

1. Crear mensajes y emisores sintéticos.
2. Usar una cohorte de laboratorio con organización confirmada.
3. Preparar el servicio de chat con permiso de moderación.
4. Fijar el modo de IA de la cohorte.
5. Seleccionar un clasificador simulado.
6. Registrar la versión de política de severidad.
7. Anotar las claves y correlaciones del escenario.
8. Medir el contador de solicitudes antes de empezar.

Para las pruebas de formato HTTP no se necesita un proveedor externo.
`ModerationBoundaryRegressionTest` utiliza un caso de uso simulado para
observar el comando que recibe la aplicación. El adaptador del proveedor
tiene pruebas distintas con un servidor HTTP en loopback.

## Pedido de referencia

Ruta: `POST /api/llm/moderation/v1/decisions`.

~~~json
{
  "idempotency_key": "fixture-moderation-001",
  "course_cohort_id": "fixture-course-a",
  "sender_id": "fixture-student-a",
  "candidate": "Puedo explicar el caso base en el próximo mensaje.",
  "context": [
    {
      "position": -2,
      "sender_id": "fixture-student-b",
      "text": "¿Qué parte del ejercicio te falta?"
    },
    {
      "position": -1,
      "sender_id": "fixture-student-a",
      "text": "Estoy comprobando el caso base."
    }
  ]
}
~~~

Los identificadores son ejemplos. Para ejecutar un flujo que depende de
la cohorte, usar el identificador que el laboratorio creó. El servicio
de chat usa el scope `llm.moderation.decide` por el Gateway.

El campo de severidad enviado por el cliente no decide el resultado.
Si se prueba este borde, comprobar que el comando de clasificación no
contiene una severidad impuesta por el solicitante.

## MOD-HTTP: validación de entrada

| Caso | Entrada | Resultado a comprobar |
|---|---|---|
| MOD-HTTP-01 | Candidato sintético válido | 200 y un comando de clasificación |
| MOD-HTTP-02 | Candidato de 1.000 caracteres | No se trunca en el adaptador |
| MOD-HTTP-03 | Candidato de 4.095 o 4.096 unidades UTF-16 | Se acepta |
| MOD-HTTP-04 | Candidato de 4.097 o más unidades UTF-16 | 400 sin llamada al caso de uso |
| MOD-HTTP-05 | 2.048 caracteres suplementarios de dos unidades | Se acepta el límite de 4.096 unidades |
| MOD-HTTP-06 | Un carácter suplementario adicional | Se rechaza por longitud |
| MOD-HTTP-07 | Candidato vacío o nulo | 400 antes de clasificar |
| MOD-HTTP-08 | Clave, emisor o cohorte de 255 unidades | Se acepta el límite |
| MOD-HTTP-09 | Uno de esos identificadores con 256 unidades | 400 |
| MOD-HTTP-10 | Clave o emisor nulo | 400 con el campo requerido |
| MOD-HTTP-11 | Contexto con posiciones -2, -1 y +1 | Se conserva el conjunto válido |
| MOD-HTTP-12 | Posición repetida | Se rechaza todo el pedido |
| MOD-HTTP-13 | Posición cero, fuera de rango o extrema | 400 |
| MOD-HTTP-14 | Mensaje de contexto nulo | 400 sin descartar silenciosamente el elemento |
| MOD-HTTP-15 | Texto de contexto de 512 unidades | Se acepta |
| MOD-HTTP-16 | Texto de contexto de 513 unidades | 400 |
| MOD-HTTP-17 | Scope parecido pero distinto | 401 sin clasificación |
| MOD-HTTP-18 | Severidad del cliente manipulada | Se ignora para decidir |

La longitud se mide según las restricciones de Java de este contrato.
El número de caracteres visibles, los bytes y las unidades UTF-16
pueden diferir. Guardar la unidad usada en el reporte.

### Comprobar la ausencia de efectos

En cada caso inválido, observar la respuesta y verificar que no haya
petición al clasificador. Al pasar de un caso rechazado a uno válido,
usar una clave conocida para comprobar si quedó una reserva indebida.

La prueba web local comprueba que el caso de uso no recibe el comando.
Para afirmar que no quedó una fila o una reserva, usar un caso de
integración que atraviese la persistencia.

### Mensajes con contexto posterior

La posición +1 representa un mensaje posterior al candidato en los
flujos que la admiten. No usarla para alterar a mano un contexto real.
En un ensayo de re-moderación, preparar dos decisiones separadas por
el flujo permitido y comparar su correlación.

Conservar el orden y la identidad de cada mensaje. Una posición
repetida no significa que haya dos versiones del mismo contexto;
es un pedido inválido y debe diagnosticarse como tal.

## MOD-EVID: evidencia del proveedor

### Respuesta limpia de laboratorio

~~~json
{
  "results": [
    {
      "flagged": false,
      "categories": {"hate": false},
      "category_scores": {"hate": 0.01}
    }
  ]
}
~~~

Con el simulador, observar que el adaptador devuelve evidencia no
marcada y mantiene el score. El veredicto final depende de la política
y del flujo. Un `flagged` aislado no reemplaza la interpretación de las
categorías y los umbrales definidos.

### Respuesta marcada

~~~json
{
  "results": [
    {
      "flagged": true,
      "categories": {"hate": true},
      "category_scores": {"hate": 0.91, "harassment": 0.15}
    }
  ]
}
~~~

Comprobar que la categoría y el score salen de la evidencia válida.
El texto del candidato no necesita formar parte del reporte.
Para calibrar un umbral real, usar el corpus y los procedimientos
del módulo de moderación.

### Respuesta ambigua

~~~json
{
  "results": [
    {
      "flagged": true,
      "flagged": false
    }
  ]
}
~~~

Enviar este ejemplo como bytes o texto crudo desde el simulador. Un
serializador de mapas normalmente elimina la clave duplicada antes
de enviarla y evita reproducir el defecto.

El adaptador debe rechazar el documento y no devolver `CLEAN`.
Probar también claves duplicadas dentro de `categories` y
`category_scores`. El orden de los valores no cambia que la evidencia
sea ambigua. Las claves repetidas con el mismo valor también se rechazan.

| Falla de evidencia | Qué observar |
|---|---|
| Resultado ausente o arreglo vacío | No hay clasificación válida |
| Más de un resultado para un candidato | No se elige arbitrariamente uno |
| `flagged` como texto o número | No hay coerción a booleano |
| Categoría con valor numérico | No se toma como marca |
| Score negativo, mayor que uno o no finito | No se calibra con ese dato |
| Marca limpia con una categoría marcada | Se rechaza la contradicción |
| Marca positiva sin score utilizable | No se inventa un score bajo |
| Objeto JSON seguido de otro valor | No se acepta solo el prefijo |
| Propiedad JSON repetida | Se rechaza antes de clasificar |

`OpenAiModerationEvidenceRegressionTest` verifica solicitudes HTTP
reales contra un simulador local. Prueba también 401, 403, 429, 500,
502 y 503 para confirmar que un cuerpo aparentemente limpio en una
respuesta HTTP fallida no se usa como clasificación.

### Recuperación tras evidencia inválida

1. Simular una respuesta ambigua.
2. Ejecutar una solicitud nueva y comprobar el error del adaptador.
3. Restaurar una respuesta válida del simulador.
4. Enviar otra solicitud de prueba.
5. Comprobar que el adaptador vuelve a interpretar evidencia válida.
6. Verificar la cantidad de peticiones y evitar reusar una clave
   que recupere una decisión previa.

Este caso demuestra que la validación del JSON no deja un estado
corrupto en el parser. Si el circuito del gateway quedó abierto,
su recuperación es una prueba diferente y depende de su política.

## MOD-PEND: contingencias

| Causa | Diagnóstico público a verificar |
|---|---|
| IA deshabilitada | `NO_AI` |
| Modo de IA no confirmado | `COURSE_AI_MODE_UNKNOWN` |
| Cuota operativa agotada | `QUOTA_EXHAUSTED` |
| Plazo vencido | `TIMEOUT` |
| Circuito abierto | `CIRCUIT_OPEN` |
| Respuesta de modelo inválida | `INVALID_MODEL_RESPONSE` |
| Proveedor temporalmente no disponible | `PROVIDER_UNAVAILABLE` |
| Límite externo | `PROVIDER_RATE_LIMITED` cuando el flujo clasifica esa causa |
| Motivo interno desconocido | Diagnóstico técnico seguro, sin publicar el texto crudo |

Una respuesta con estado `PENDING` no equivale a `ALLOW`. Guardar el
campo de decisión y el diagnóstico. La ausencia de un clasificador en
la salida pendiente es esperada y evita atribuir una clasificación
que todavía no ocurrió.

En una prueba de la cola, comparar el estado antes y después de
permitir al worker ejecutar. Evitar dos workers de laboratorio para
el mismo caso salvo que la prueba mida explícitamente la concurrencia.

## Idempotencia y re-moderación

| Secuencia | Qué verificar |
|---|---|
| Candidato válido y replay idéntico | Una sola decisión lógica |
| Mismo ID con candidato distinto | Conflicto sin reemplazar la evidencia anterior |
| Contexto cambia para el mismo mensaje | Usar el flujo previsto; no sobrescribir con la ruta equivocada |
| Dos pedidos concurrentes con la misma clave | No se duplica la decisión ni el consumo |
| Estado pendiente y recuperación | El worker usa la política y el contexto que correspondan |
| Llega tarde una respuesta de un intento viejo | No pisa el resultado de la ejecución vigente |

Para reproducir una carrera, esperar una señal del simulador de que
el primer pedido llegó, enviar el segundo y liberar el primero.
Comparar el ID público cuando el contrato lo informa y la cantidad
de intentos físicos. Si solo se ve el resultado final, no se puede
deducir cuántas veces se consultó al proveedor.

## Casos por rol

- El servicio de chat envía el candidato con identidad técnica.
- Un usuario humano sin el permiso técnico no invoca la ruta de decisión.
- Un docente autorizado puede consultar los recursos de moderación de su
  alcance según la operación administrativa o de lectura.
- Un docente ajeno no obtiene mensajes o decisiones de otra cohorte.
- Un admin versiona políticas dentro de su organización.
- Un actor de otra organización no cambia la política del caso.

No usar un token de admin para sustituir el ensayo del servicio de chat.
Tampoco concluir que un docente puede moderar técnicamente por el hecho
de que pueda leer una decisión de su curso.

## Criterio de cierre

- Los bordes de longitud devuelven el estado esperado.
- La validación no deja una decisión o una invocación extra.
- La evidencia ambigua se rechaza sin inventar una categoría limpia.
- Las fallas de transporte son distinguibles de un resultado válido.
- El estado pendiente conserva un diagnóstico público.
- La repetición de operaciones no duplica el efecto.
- Las pruebas no exponen candidato, credenciales ni cuerpos del proveedor.
- La calidad del clasificador real queda documentada como verificación
  separada cuando no se ejecutó con un corpus representativo.
