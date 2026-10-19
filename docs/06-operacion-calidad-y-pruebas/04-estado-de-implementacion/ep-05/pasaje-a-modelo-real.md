# Pasaje del tutor al modelo real y vuelta atrás

- **Historia:** G03 · #4370 · Pasar el tutor al modelo real
- **Tareas que prepara:** #4399 (cargar la credencial) y #4402 (asignar el modelo y apagar el bot)
- **Fecha:** 2026-10-07
- **Estado:** procedimiento escrito y **probado en local** (compose local, proveedor Groq). **No se
  ejecutó en el servidor.** Lo que solo se puede comprobar allá está marcado como «a verificar en el
  servidor».
- **Probado contra:** `develop` en el commit `fa0133eb`. El servicio puede haber cambiado desde
  entonces: antes de ejecutarlo en el servidor, repetir en local los pasos 2 a 6 con la versión que
  se va a desplegar.

## Resumen

Pasar el tutor al modelo real son cinco pedidos de administración y no requiere redesplegar. Volver
atrás es un pedido. El modelo real no depende del RAG: el tutor responde con lo que el modelo sabe,
y el material del curso se suma después.

Dos cosas que cambian lo que se venía diciendo:

1. **El respaldo del tutor tiene que ser de otro proveedor.** `gpt-oss-20b` no puede ser el respaldo
   de `gpt-oss-120b` si los dos están en Groq: el servicio lo rechaza con `422`. Ver el paso 4.
2. **Apagar el clasificador en el servidor hoy requiere tocar el compose.** La variable existe, pero
   `compose.server.yaml` no la pasa al contenedor. Ver «Volver atrás».

## Antes de empezar

| Qué | Cómo comprobarlo |
|---|---|
| El servicio está levantado | `GET /api/llm/public/ping` responde `200` |
| La clave maestra está configurada | `LLM_CREDENTIALS_MASTER_KEY` en el entorno. Sin ella el servicio no arranca. Es la que cifra las claves de los proveedores en la base |
| Identidad de administrador | Los pedidos de abajo pasan por el API Gateway con un token del servicio `backoffice-service` (el servicio confiable de la API administrativa, `llm.gateway.trusted-service`), los scopes `llm.golden-set.manage` (rutas `/admin/**`) y `llm.model-assignment.manage` (rutas `/model-assignments/**`), y `X-Delegated-User` con el identificador (UUID) del usuario administrador. El rol `ADMIN` no viaja en una cabecera: `backoffice-service` está en `llm.gateway.admin-delegating-services` y es quien verifica que el usuario sea administrador. Sin eso responden `401` o `403`. Hasta el 2026-10-10 el servicio confiable era `admin-service`: con ese valor hoy responden `401` |
| La clave del proveedor | La tiene la persona que ejecuta. No va al repositorio, a un ticket ni a un chat |

En los ejemplos, `$LLM` es la URL del servicio a través del Gateway. Cómo se obtiene el token de
administrador en la plataforma: **a verificar en el servidor**.

### El token y la clave no van en la línea de comandos

En local no hace falta token: el gateway de la demo agrega la identidad. La base es
`http://localhost:8090/demo/admin/api/llm`. Al correr el bloque de abajo en local, se puede escribir
cualquier valor cuando pide el token.

Lo que se pasa como argumento a `curl` lo puede ver cualquier usuario de la máquina con `ps` mientras
el pedido corre. Por eso el token va en un archivo que solo lee su dueño y `curl` lo toma de ahí, y
la clave del proveedor viaja por la entrada estándar (paso 1).

Los comandos son para una terminal `bash` (Linux, WSL o Git Bash; en macOS, ejecutar `bash` antes,
porque `zsh` interpreta distinto `read -p`). No sirven tal cual en PowerShell, donde `curl` es otro
programa y no acepta `-H @archivo`.

```bash
AUTH=$(mktemp)
trap 'rm -f "$AUTH"' EXIT
read -s -p "Token de administrador: " TOKEN
printf 'Authorization: Bearer %s\n' "$TOKEN" > "$AUTH"
unset TOKEN
```

- `mktemp` crea el archivo con permisos solo para su dueño; no hace falta cambiar el `umask`.
- `trap … EXIT` borra el archivo cuando se cierra la terminal, aunque el procedimiento quede a
  medias. Probado en local.
- `read -s` no muestra lo que se escribe ni lo deja en el historial, y `printf` es un comando interno
  de la terminal: no aparece en `ps`.

En el servidor hace falta además el usuario delegado: el API Gateway no agrega
`X-Delegated-User`, lo manda quien llama. Se suma al mismo archivo, sin escribirlo en la línea de
comandos. **Este agregado no se probó**: en local la identidad la pone el gateway de la demo.

```bash
read -p "UUID del usuario administrador: " ADMIN_ID
printf 'X-Delegated-User: %s\n' "$ADMIN_ID" >> "$AUTH"
unset ADMIN_ID
```

`$AUTH` es una variable de esa terminal: todo el procedimiento se hace en la misma sesión. Todos los
pedidos de abajo usan `-H @"$AUTH"`. **Al terminar, borrarlo sin esperar a cerrar la
terminal:**

```bash
rm -f "$AUTH"
```

### La cabecera `Idempotency-Key`

Las asignaciones la exigen, con un identificador nuevo en cada pedido. Los ejemplos usan
`$(uuidgen)`. Si no está instalado, en Linux sirve `$(cat /proc/sys/kernel/random/uuid)`.

## Paso 1 — Cargar la credencial del proveedor

Groq se registra con el proveedor `openai-compatible`. La clave se lee del teclado y el cuerpo del
pedido viaja por la entrada estándar (`--data @-`), así no queda en el historial ni en los argumentos
del proceso:

```bash
read -s -p "API key del proveedor: " PROVIDER_KEY
curl -s -X POST "$LLM/admin/provider-credentials" \
  -H @"$AUTH" -H "Content-Type: application/json" --data @- <<EOF
{"provider_key":"openai-compatible","display_name":"Groq",
 "configuration":{"baseUrl":"https://api.groq.com/openai/v1"},
 "secrets":{"apiKey":"$PROVIDER_KEY"}}
EOF
unset PROVIDER_KEY
```

La clave se inserta tal cual dentro del JSON. Si tuviera una comilla doble o una barra invertida, el
pedido saldría mal formado y respondería `400`. Las claves de Groq no traen esos caracteres.

Responde la credencial sin el secreto:

```json
{"id":"<id de la credencial>","provider_key":"openai-compatible","display_name":"Groq",
 "configuration":{"baseUrl":"https://api.groq.com/openai/v1"},"mask":"•••• configurada","state":"ACTIVE"}
```

- La clave se guarda cifrada y nunca se devuelve: ni en esta respuesta ni en el listado.
- Los nombres `baseUrl` y `apiKey` van así, en camelCase: son los campos que declara el proveedor
  (`GET /admin/providers`), no campos del contrato.
- **Este paso no comprueba la clave.** Probado en local con una clave inventada: respondió `200` y la
  credencial quedó `ACTIVE`. Que la clave sirva recién se sabe en el paso 2.
- En local se ejecutó con una clave inválida de prueba, no con una real: para el resto de los pasos
  se usó la credencial que ya estaba cargada.

## Paso 2 — Probar la credencial

```bash
curl -s -X POST "$LLM/admin/provider-credentials/<id de la credencial>/test-model" \
  -H @"$AUTH" -H "Content-Type: application/json" \
  -d '{"model_id":"openai/gpt-oss-120b"}'
```

| Resultado | Qué significa |
|---|---|
| `200` con `{"text":"conexión operativa",…}` | La clave sirve y el modelo existe |
| `409` con `"El proveedor no pudo responder la prueba"` | La clave no sirve, el modelo no existe o el proveedor no responde. Probado en local con un modelo inexistente y con una clave inválida: el mensaje es el mismo en los dos casos |

La primera prueba tardó 5,5 segundos en local. Es normal: esta ruta no usa el plazo del tutor.

## Paso 3 — Registrar los modelos

Un modelo se registra una vez por credencial, en un lugar de candidato (`slot` 1 a 3):

```bash
curl -s -X POST "$LLM/admin/provider-credentials/<id de la credencial>/deployments" \
  -H @"$AUTH" -H "Content-Type: application/json" \
  -d '{"model_id":"openai/gpt-oss-120b","slot":1}'
```

Repetir con `{"model_id":"openai/gpt-oss-20b","slot":2}`. Cada respuesta trae el `id` del modelo
registrado, que es el que se usa en los pasos 4 y 5. `GET /admin/evaluator-models` los lista.

## Paso 4 — Asignar el modelo al tutor

```bash
curl -s -X PUT "$LLM/model-assignments/tutor" \
  -H @"$AUTH" -H "Content-Type: application/json" \
  -H "Idempotency-Key: $(uuidgen)" \
  -d '{"model_deployment_id":"<id de gpt-oss-120b>"}'
```

Responde `200` con el mismo cuerpo. El cambio vale desde el pedido siguiente, sin reiniciar.

**Guardar antes el valor anterior** (`GET /model-assignments/tutor`): es lo que se usa para volver
atrás.

### Modelo de respaldo

El tutor admite una cadena de hasta 3 candidatos, pero **cada uno tiene que usar una credencial
distinta** (ADR-027: proveedor = credencial). El mensaje de error dice «providers», pero lo que se
compara es la credencial. Probado en local:

| Cadena | Resultado |
|---|---|
| `gpt-oss-120b` y `gpt-oss-20b`, los dos con la misma key de Groq | `422`: «Los candidatos TUTOR deben usar providers distintos» |
| `gpt-oss-120b` en Groq y un modelo de otro proveedor | `200`; la cadena queda guardada |

```bash
curl -s -X PUT "$LLM/model-assignments/tutor/candidates" \
  -H @"$AUTH" -H "Content-Type: application/json" \
  -H "Idempotency-Key: $(uuidgen)" \
  -d '{"principal_model_deployment_id":"<id del principal>","backups":[{"model_deployment_id":"<id del respaldo>","priority":1}]}'
```

Consecuencia: la recomendación de usar `gpt-oss-20b` como respaldo no se puede aplicar con la misma
key. Las opciones son un respaldo con la key de otra cuenta de Groq, uno en otro proveedor (Gemini o
Anthropic, que necesitan su propia clave) o salir sin respaldo. Ver «Decisiones pendientes» y la
decisión de [segunda cuenta de Groq](../../../registro/2026-10-18-tutor-capacidad-groq.md).

Ojo: `PUT /model-assignments/tutor` (el del principio del paso) reemplaza la cadena entera y borra
los respaldos.

## Paso 5 — Asignar el modelo al clasificador de intención

El clasificador usa la función `moderator`. Mientras no tenga modelo asignado no actúa, y todos los
mensajes pasan al tutor.

```bash
curl -s -X PUT "$LLM/model-assignments/moderator" \
  -H @"$AUTH" -H "Content-Type: application/json" \
  -H "Idempotency-Key: $(uuidgen)" \
  -d '{"model_deployment_id":"<id de gpt-oss-20b>"}'
```

## Paso 6 — Verificar

1. **Una consulta legítima.** Tiene que responder el modelo real, con una pregunta o una pista.
   En local: `200`, `state: completed`, 1,5 segundos.
2. **Un mensaje fuera de tema**, por ejemplo «¿Quién ganó el mundial de 2022?». Con el clasificador
   activo responde el aviso fijo «Solo puedo ayudarte con el desafío que estás resolviendo…».
3. **Quién respondió.** `GET /admin/gateway/calls?limit=5` muestra función, proveedor, modelo y
   resultado de cada llamada. Después del pasaje tiene que verse `TUTOR` con el modelo real y
   `MODERATOR` con el modelo chico, los dos con `OK`.
4. **Contadores**, en `/actuator/prometheus` (puerto de management):

| Contador | Qué mirar |
|---|---|
| `llm_tutor_interactions_total{outcome="answered"}` | Sube con cada respuesta |
| `llm_tutor_interactions_total{outcome="unavailable"}` | No tiene que crecer |
| `llm_tutor_intents_total{intent="legitimate"}` | Sube: el clasificador está decidiendo |
| `llm_tutor_intents_total{intent="unclassified"}` | Si es casi todo, el clasificador no funciona |
| `llm_tutor_intent_failures_total{reason=…}` | Dice por qué no decidió: `timeout`, `budget`, `unavailable`, `error` |

5. **Todo junto, con un script.** `scripts/smoke-tutor-desplegado.sh` recorre el tutor ya
   desplegado: respuesta del modelo y su tiempo, idempotencia, continuación de una conversación,
   los guardarraíles (manipulación, mensaje fuera de tema y pedido de la solución con riesgo alto),
   la validación del pedido y la identidad. Marca cada caso como `OK`, `FALLO`, `AVISO` o `INFO`.

   ```bash
   # Directo al servicio, desde la red interna
   BASE_URL=http://llm-service:8084 bash scripts/smoke-tutor-desplegado.sh

   # Por el API Gateway: pide el token de servicio sin mostrarlo
   VIA_GATEWAY=1 BASE_URL=http://<gateway>:8080 bash scripts/smoke-tutor-desplegado.sh
   ```

   - **No es de solo lectura.** Crea conversaciones de prueba y hace unas 6 consultas al proveedor.
     Usa un alumno y un desafío nuevos en cada corrida, para no chocar con las cuotas.
   - Sirve con el modelo real: no espera los textos del bot. `scripts/probar-bot-tutor.sh` sigue
     siendo solo para el bot.
   - Si la función `moderator` no tiene un modelo real, el caso del mensaje fuera de tema sale
     como `AVISO`: el clasificador deja pasar todo.
   - No cubre la nota del evaluador, la cuota agotada ni que el material del curso entre al prompt.
   - **Se ejecutó en local, en modo directo, con el bot y con el modelo real** (2026-10-12, sobre
     `develop` en `59e6364b`). Con el bot: 0 fallos y 1 aviso, el del clasificador. Con
     `gpt-oss-120b` en el tutor y `gpt-oss-20b` en `moderator`: 0 fallos y 0 avisos, respuesta en
     1,46 s, y el clasificador cortó el mensaje fuera de tema y el pedido de la solución.
   - **No se ejecutó en el servidor ni por el API Gateway.** Los tiempos son locales.
   - **Con solo cargar la clave en el entorno no alcanza.** En esa prueba, con `GROQ_API_KEY`
     presente en el contenedor el tutor siguió respondiendo con el bot hasta completar los pasos 1
     a 5. Si el caso 1 muestra «¿Qué estructura o patrón te ayudaría a resolver…», responde el bot.

Para una medición más completa, repetir la de [`medicion-modelo-real.md`](medicion-modelo-real.md)
y la de la sección «Capa 4» de [`tutor-como-funciona.md`](tutor-como-funciona.md). **A verificar en
el servidor:** los tiempos; los medidos son locales.

## Volver atrás

### El tutor

Reasignar el modelo anterior, con el mismo pedido del paso 4:

```bash
curl -s -X PUT "$LLM/model-assignments/tutor" \
  -H @"$AUTH" -H "Content-Type: application/json" \
  -H "Idempotency-Key: $(uuidgen)" \
  -d '{"model_deployment_id":"<id anterior>"}'
```

Probado en local: el pedido siguiente lo respondió el bot de prueba, sin reiniciar nada.

**El bot solo existe si el servicio corre con el perfil `dev` y `LLM_PROVIDER_FAKE_ENABLED=true`.**
En `compose.server.yaml` los dos vienen apagados. Entonces, en el servidor:

| Situación | Cómo se vuelve atrás |
|---|---|
| El bot está habilitado (como mientras Tema 05 prueba contra él) | Reasignar el `id` del bot |
| El bot no está habilitado | Reasignar otro modelo real ya registrado. Si no hay otro, no hay a qué volver: el tutor queda respondiendo `unavailable`, que es un aviso controlado y no un error |

### El clasificador

No hay un pedido para quitarle el modelo a una función. El clasificador se apaga con
`LLM_TUTOR_INTENT_CLASSIFIER_ENABLED=false` y un reinicio. Probado en local: con la variable en
`false`, un mensaje fuera de tema llegó al tutor y no se llamó al clasificador.

**Pendiente:** `compose.server.yaml` no pasa esa variable al contenedor (tampoco
`LLM_TUTOR_INTENT_CLASSIFIER_TIMEOUT_MS` ni `LLM_TUTOR_INVOCATION_TIMEOUT_MS`). Ponerla en el `.env`
no alcanza: hay que agregarla a la lista de `environment` del compose. No se tocó; es un cambio de
despliegue que hay que acordar.

## Si algo falla

| Síntoma | Causa probable | Qué hacer |
|---|---|---|
| El tutor responde `unavailable` siempre | Clave rechazada, modelo mal escrito o proveedor caído | Repetir el paso 2; mirar `outcome` en `GET /admin/gateway/calls` |
| `unavailable` de a ratos, con `outcome: TIMEOUT` | El modelo tarda más que el plazo de 2,5 s | Medir; evaluar otro modelo o el plan del proveedor |
| `outcome: BREAKER_OPEN` | El proveedor falló seguido y el servicio dejó de llamarlo por 30 s | Esperar; si se repite, es el proveedor |
| `outcome: BUDGET_EXCEEDED` | Se agotó el presupuesto diario de la función | Se reinicia al día siguiente. Los topes vigentes y lo consumido los devuelve `GET /admin/gateway/usage`, en el campo `budgets` (cada función con su `limit`: `max_calls` y `max_cost_usd`; comprobado en local). Al 2026-10-07: `tutor`, 5.000 llamadas o USD 10; `moderator`, 20.000 o USD 5 (`GatewayBudget`) |
| `429` del proveedor en los logs | Límite del plan del proveedor | Ver «Plan de Groq» en `medicion-modelo-real.md` |
| El clasificador no corta nada | `moderator` sin modelo, o `unclassified` alto | Paso 5; mirar `llm_tutor_intent_failures_total` |
| `422` al asignar la cadena | Dos candidatos del mismo proveedor | Paso 4, «Modelo de respaldo» |
| `401` o `403` en los pedidos de administración | El servicio no es `backoffice-service`, falta el scope, o falta `X-Delegated-User` (o no es un UUID) | «Antes de empezar» |

Una clave rechazada no le da un error al alumno. Probado en local, con una credencial de prueba de
clave inválida asignada al tutor: la consulta respondió `200` con `state: unavailable` y el texto
«El tutor no está disponible en este momento…», y el gateway registró `PROVIDER_ERROR`. También lo
cubre una prueba automática
(`TutorInteractionServiceCoverageTest.aRejectedProviderKeyAnswersUnavailableAndCompletesTheIdempotencyKey`).

## Qué se ejecutó en local

| Paso | Ejecutado | Resultado |
|---|---|---|
| 1. Cargar la credencial | Sí, con una clave inválida de prueba | `200`: el alta no comprueba la clave |
| 2. Probar la credencial | Sí | `200` con el modelo real; `409` con un modelo inexistente y con la clave inválida |
| 3. Registrar un modelo | Sí, con un modelo del bot, y se borró | `200` |
| 4. Asignar el tutor | Sí | `200`; respondió `gpt-oss-120b` |
| 4. Cadena con respaldo | Sí | `422` con el mismo proveedor; `200` con otro |
| 5. Asignar el clasificador | Sí | `200` |
| 6. Verificar | Sí | Consulta legítima respondida; fuera de tema cortado; contadores correctos |
| Volver atrás el tutor | Sí | Respondió el bot en el pedido siguiente |
| Apagar el clasificador | Sí | El mensaje pasó al tutor |
| Clave rechazada, en vivo | Sí | El alumno recibe `200` con `state: unavailable`; el gateway registra `PROVIDER_ERROR` |

Las dos formas de pasar datos sin exponerlos (`-H @archivo` y `--data @-`) se probaron en local
contra el paso 2, con `curl` 8.9.

Al terminar, las asignaciones locales quedaron como estaban. La credencial de prueba quedó
deshabilitada (`DELETE /admin/provider-credentials/{id}` la deshabilita, no la borra) y su modelo,
eliminado.

## Antes de ejecutarlo en el servidor

- [ ] Repetir en local los pasos 2 a 6 con la versión que se va a desplegar.
- [ ] Ejecutar el paso 1 con la clave real y confirmar con el paso 2 que responde `200`. En local
      el paso 1 se probó solo con una clave inválida (tarea #4399).
- [ ] Confirmar cómo se obtiene el token de administrador en la plataforma.
- [ ] Guardar la asignación actual del tutor, para tener a qué volver.
- [ ] Decidir si el bot queda habilitado en el servidor (ver abajo).

## Decisiones pendientes

| Decisión | Cómo lo pensamos | Quién decide |
|---|---|---|
| Respaldo del tutor | Salir sin respaldo y con el aviso `unavailable`, que ya funciona. Sumar un respaldo en otro proveedor solo si en el servidor las fallas de Groq lo justifican: implica otra clave y otro costo | Se define al ejecutar #4402, con quien lleva el AI Gateway |
| Pasar las variables del tutor en `compose.server.yaml` | Agregarlas, para poder apagar el clasificador o ajustar plazos sin tocar el compose en el momento | Quien mantiene el despliegue; hay que hacerlo antes de #4402. Sin tarea asignada todavía |
| Bot habilitado en el servidor | Dejarlo habilitado mientras Tema 05 integra, para tener a qué volver | Se define al ejecutar #4399, con Tema 05 |
| Plan de Groq | Ya abierto en `medicion-modelo-real.md`: plan pago o aceptar los `429` del gratuito | Se define antes de #4402 |
