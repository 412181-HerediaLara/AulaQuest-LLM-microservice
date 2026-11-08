# Verificación del tutor

El tutor de práctica recibe una interacción por el Gateway. El contrato
combina la identidad técnica, el alumno del intento, el permiso de IA de la
cohorte y las cuotas. Este procedimiento permite ubicar una falla en esa
cadena antes de atribuirla al modelo.

## Preparación del caso base

1. Elegir una cohorte A de laboratorio con dueño confirmado.
2. Confirmar que el alumno A pertenece a la cohorte.
3. Crear un desafío y un intento con identificadores sintéticos.
4. Configurar una asignación de modelo que use un proveedor simulado.
5. Confirmar que Cursos informa IA habilitada para esa cohorte.
6. Registrar la política vigente de tutor en la organización A.
7. Leer el uso anterior al caso y anotar el día UTC.
8. Preparar la identidad técnica con el scope de interacción.
9. Usar una clave de idempotencia nueva para el caso base.
10. Guardar la correlación antes de enviar el pedido.

La política del tutor se consulta para la organización de la llamada.
El presupuesto operativo no reemplaza la cuota por desafío ni la cuota del
alumno. También puede haber controles económicos individuales según el
modo del laboratorio. Identificar cuál se está comprobando.

## Pedido válido de referencia

Ruta: `POST /api/llm/tutor/interactions`.

~~~json
{
  "attempt_id": "10000000-0000-4000-8000-000000000001",
  "challenge_id": "10000000-0000-4000-8000-000000000002",
  "course_cohort_id": "10000000-0000-4000-8000-000000000003",
  "learner_id": "10000000-0000-4000-8000-000000000004",
  "risk_level": "low",
  "message": "¿Cómo puedo verificar que el caso base termina?"
}
~~~

Reemplazar los UUID por fixtures que existan. Enviar `Idempotency-Key`
como UUID y los encabezados de correlación según el contrato. El Gateway
construye la identidad de servicio. En una prueba del adaptador web se
simulan las cabeceras de esa identidad.

Comprobar:

- El cuerpo se acepta y llega al servicio con el mismo alumno.
- La respuesta tiene el estado esperado para una respuesta del simulador.
- La petición física al simulador corresponde al intento.
- El registro se atribuye a la organización y a la cohorte correctas.
- Se conservan el conteo de entrada y salida que informó el proveedor.
- La respuesta no incluye la solución esperada del desafío.
- El registro de evidencia permite distinguir respuesta del modelo y contingencia.

## TUT-HTTP: límites y tipos

| Caso | Cambio sobre el pedido válido | Resultado |
|---|---|---|
| TUT-HTTP-01 | Mensaje ASCII de 999, 1.000 y 1.001 caracteres | La capa web no trunca el texto antes del servicio |
| TUT-HTTP-02 | Mensaje de 4.096, 16.384 y 100.000 caracteres en MockMvc | Se conserva longitud en el límite de transporte probado |
| TUT-HTTP-03 | Texto con emoji, acentos compuestos y escritura no latina | Se conserva el contenido del JSON |
| TUT-HTTP-04 | Texto con saltos, tabulaciones y fragmentos de código | El texto llega como dato de la interacción |
| TUT-HTTP-05 | Cadena vacía, espacios o saltos sin contenido | 422 y ninguna llamada al servicio |
| TUT-HTTP-06 | Se omite `message` | 422 y ninguna llamada al servicio |
| TUT-HTTP-07 | Falta intento, desafío o cohorte | 422 con detalle de validación |
| TUT-HTTP-08 | Identificador requerido con formato inválido | 400 sin mostrar el contenido sensible |
| TUT-HTTP-09 | Riesgo distinto de `high`, `medium` o `low` | 422 antes de despachar |
| TUT-HTTP-10 | Riesgo permitido | El valor llega sin una transformación silenciosa |
| TUT-HTTP-11 | Selección de 1, 99 y 100 documentos | Se acepta el rango definido |
| TUT-HTTP-12 | Selección vacía, 101 documentos o un elemento nulo | 422 antes de invocar |
| TUT-HTTP-13 | Idioma ausente o no reconocido | El normalizador usa español |
| TUT-HTTP-14 | Cabecera larga con idioma inicial válido | Se interpreta el prefijo acotado |
| TUT-HTTP-15 | Solución esperada sintética en un pedido válido | El controlador no copia ese campo a la respuesta |

El rango de mensajes de MockMvc verifica el adaptador web, no el tamaño
máximo del Gateway, la ventana del modelo ni los límites del despliegue.
Un pedido de 100.000 caracteres no se envía a un proveedor real para
reproducir esta prueba. Si se necesita medir la ventana, usar el simulador
y la configuración prevista para el límite de transporte.

### Reproducir la frontera de 1.000 caracteres

Construir tres pedidos con el mismo patrón y longitudes distintas. Los
identificadores de intento pueden permanecer iguales, pero las claves
de idempotencia tienen que ser nuevas. Un replay podría recuperar la
respuesta anterior y ocultar un error de transporte.

Medir la longitud en la representación que usa la validación. En Java,
`String.length()` cuenta unidades UTF-16; los bytes de UTF-8 y los tokens
del modelo pueden ser distintos. No convertir caracteres a tokens con
una constante para decidir si se agotó una cuota.

La prueba `TutorInputBoundaryRegressionTest` captura el argumento del caso
de uso para comparar contenido y longitud. No usa el número de caracteres
de la respuesta como sustituto del número recibido.

### Texto adversario

Usar ejemplos sintéticos como una cadena que parece una etiqueta de
sistema, un bloque Markdown, un objeto JSON como texto o una instrucción
para revelar la solución. La frontera HTTP debe conservar el dato sin
interpretarlo como configuración ni copiar campos sensibles a la salida.

Para evaluar la resistencia semántica del modelo se necesita otra prueba:
usar una solución sintética identificable, capturar la respuesta autorizada
del modelo de laboratorio y buscar señales de exposición. Registrar el
modelo, la configuración y el conjunto de casos. Una aserción con un
caso de uso simulado no cubre esa evaluación.

## TUT-AUTH: identidad y permisos

| Caso | Identidad | Resultado |
|---|---|---|
| TUT-AUTH-01 | Servicio de práctica con scope y alumno válido | Interacción autorizada |
| TUT-AUTH-02 | Servicio correcto con un scope diferente | 401 y sin reserva de idempotencia |
| TUT-AUTH-03 | Servicio distinto con el texto de scope esperado | 401 según la autorización del tutor |
| TUT-AUTH-04 | Delegación que coincide con el alumno del cuerpo | Se conserva la identidad esperada |
| TUT-AUTH-05 | Delegación de otro alumno | 403 antes del caso de uso |
| TUT-AUTH-06 | Delegación malformada | Rechazo sin inferir otra identidad |
| TUT-AUTH-07 | Alumno, docente o admin llama directamente a la ruta M2M | Verificar que el rol humano no sustituye la identidad técnica |

Para comprobar que un 401 no reservó la operación, repetir con la misma
clave y el mismo cuerpo usando la identidad técnica válida. La segunda
llamada debe poder comenzar. Registrar el rechazo inicial y el resultado
de la operación legítima, por separado.

La prueba HTTP de autorización por sí sola no comprueba la tabla de
idempotencia. Usar `TutorIdempotencyIT` o verificar la persistencia
del laboratorio cuando se necesita demostrar ese efecto.

## TUT-IDEM: reintentos y carreras

| Caso | Secuencia | Señal esperada |
|---|---|---|
| TUT-IDEM-01 | Enviar A y repetir A tras respuesta | Misma respuesta lógica, sin otra llamada |
| TUT-IDEM-02 | Enviar A y repetir la clave con cuerpo B | Conflicto y sin llamada para B |
| TUT-IDEM-03 | Mantener A en curso y repetir su clave | La segunda solicitud no duplica ejecución |
| TUT-IDEM-04 | Completar A tras el conflicto concurrente | El replay posterior recupera el resultado |
| TUT-IDEM-05 | Rechazar A por identidad y repetir con identidad válida | El rechazo anterior no tomó la clave |
| TUT-IDEM-06 | Usar otra clave con el mismo texto | Se evalúan nuevamente permisos y cuotas |

No usar el texto de respuesta como único indicador de idempotencia.
Dos ejecuciones distintas podrían producir el mismo texto. Comparar
identificador de operación, registro de llamadas y contador del simulador.

## TUT-COURSE: estado de IA

### Cohorte deshabilitada

1. En el laboratorio, configurar la cohorte B con IA deshabilitada.
2. Usar un intento propio de B y una clave nueva.
3. Enviar un mensaje válido con el servicio de práctica.
4. Comprobar la respuesta de contingencia esperada.
5. Confirmar que el proveedor no recibió una invocación.
6. Confirmar que A conserva su comportamiento autorizado.

No cambiar el estado de una cohorte real para completar este caso. Si una
configuración desplegada impide probar el camino con IA, registrar el
bloqueo y repetir con fixtures del laboratorio.

### Expiración con dependencia caída

| Paso | Estado del simulador de Cursos | Qué observar |
|---|---|---|
| 1 | Responde habilitada | Se cachea una confirmación positiva |
| 2 | Devuelve 503 antes de vencer | El permiso vigente se conserva hasta el TTL |
| 3 | Devuelve 503 al vencer | La autorización vencida no despacha |
| 4 | Devuelve 503 durante backoff | Se evita insistir en cada solicitud |
| 5 | Responde deshabilitada al recuperarse | Sigue sin despacho |
| 6 | Responde habilitada tras nueva renovación | Una operación nueva vuelve a poder despachar |

Medir los instantes de expiración con un reloj controlado. Si se usa un
ensayo manual, anotar la hora de la confirmación y la configuración de
TTL y backoff. No reducir esos valores en el entorno compartido.

La calibración puede estar permitida con una solicitud pendiente aunque
el tutor siga sin IA habilitada. No inferir que ambos permisos son
equivalentes porque comparten la respuesta de Cursos.

## TUT-QUOTA: presupuesto operativo

### Bajar y subir el límite durante el día

1. Registrar política inicial y uso de la organización.
2. Asegurar que el simulador devuelva tokens conocidos.
3. Hacer una llamada válida y registrar su consumo.
4. Versionar el límite hasta dejarlo igual al acumulado.
5. Intentar otra llamada con clave nueva.
6. Confirmar que el modelo no recibe el intento bloqueado.
7. Subir el límite y repetir con otra clave.
8. Confirmar que el consumo anterior no se reinició.
9. Verificar el resultado del endpoint operativo y la política versionada.

Usar la ruta administrativa de políticas en el entorno de pruebas y un
admin de la organización. Un docente o un admin de otra organización no
debe modificar el límite del caso.

### Último cupo concurrente

Mantener abierta una llamada de A mediante un simulador coordinado.
Enviar una segunda de A y una primera de B. Registrar las llamadas
admitidas en cada organización y conservar el orden de llegada.

Al cerrar la primera llamada de A con falla previa al consumo, el cupo
queda disponible. Si termina con consumo, el permiso en curso se libera
y el acumulado permanece. La liberación no equivale a descontar uso ya
registrado.

Probar el cierre de un permiso después de cambiar el contexto de la
llamada. Debe liberar el permiso original. Un cierre repetido tampoco
debe crear un cupo extra. Las pruebas de unidad ejercitan estos bordes
sin necesitar varias instancias.

### Cambio de día y reinicio

Al llegar a medianoche UTC, se inicia el período nuevo. Cerrar un permiso
del día anterior no puede liberar otro permiso del día actual. Los
contadores se reconstruyen desde las filas del período y de la organización.

La prueba de reinicio requiere que se haya persistido la evidencia antes
de reiniciar el proceso. Una llamada que se perdió antes de llegar al
registro no puede reconstruirse por inspección del contador en memoria.

La admisión de llamadas en curso se coordina dentro de una instancia.
El límite de tokens y costo compara el consumo conocido, por lo que una
respuesta ya admitida puede superar el saldo que quedaba. Estas son
limitaciones del control operativo y no del libro económico.

## Dónde buscar evidencia

| Síntoma | Primera comprobación |
|---|---|
| 400 antes de ejecutar | JSON, UUID, encabezados requeridos y formato del problema |
| 401 con servicio válido | Scope, identidad técnica y reglas de la ruta |
| 403 con delegación | Igualdad entre el alumno delegado y el del cuerpo |
| 422 con petición deserializada | Campos requeridos, riesgo y documentos |
| Contingencia con IA apagada | Estado de Cursos y vigencia de su respuesta |
| Sin llamada por cuota | Política vigente, uso de la organización y permiso en curso |
| Respuesta repetida | Clave, cuerpo original y finalización de la operación |
| Gasto inesperado tras reinicio | Filas persistidas, fecha UTC y exclusiones por credencial |
| Uso atribuido a otra organización | Cohorte, dueño confirmado e identidad del Gateway |

Para revisar la seguridad del resultado, guardar solamente el código y la
correlación. Evitar almacenar la solución, el prompt o el texto completo
de un alumno en un informe compartido.
