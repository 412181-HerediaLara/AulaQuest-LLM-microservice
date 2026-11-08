# Consumo, presupuesto y aislamiento por organización

Esta guía ayuda a comparar una llamada física al modelo con el presupuesto
operativo, el reporte de consumo y la conciliación. Los cuatro componentes
responden preguntas distintas y pueden incluir conjuntos de filas diferentes.

## Qué mide cada componente

| Componente | Pregunta | Clave relevante |
|---|---|---|
| Evidencia física | ¿Se intentó llamar al proveedor? | Identificador de operación e intento |
| Presupuesto del gateway | ¿Puede admitirse otra llamada de plataforma? | Organización, función y día UTC |
| Reserva de calibración | ¿Hay cuota agregada para la corrida? | Organización, función, período y corrida |
| Reporte de consumo | ¿Qué se registró para una ventana? | Organización, rango y filtros |
| Libro económico | ¿Qué monto o créditos se imputaron? | Cuenta, operación y política económica |
| Proveedor | ¿Qué facturó el proveedor externo? | Cuenta y evidencia del proveedor |

Usar la respuesta apropiada antes de comparar cifras. Un intento físico
puede fallar antes de producir una respuesta. Un rechazo interno puede
quedar auditado sin que haya una llamada física. Un reporte puede incluir
evidencia personal que no consume el presupuesto de plataforma.

## Resolver la organización

1. Determinar el alcance autorizado del actor.
2. Identificar la cohorte de la operación si existe.
3. Verificar el dueño confirmado de la cohorte.
4. Leer la organización explícita de la fila persistida.
5. Distinguir un dato histórico sin atribución de un dato sin curso.
6. Comparar el alcance que aplica la consulta concreta.

Las filas con organización explícita conservan su atribución. El reporte
agregado recupera filas históricas sin organización usando el dueño
confirmado cuando hay cohorte. Una llamada sin cohorte requiere una
organización explícita para aparecer en el reporte de una organización.

La consulta agregada no corrige la fila de origen. No usar un reporte
histórico para inferir que se escribió una organización nueva. La
atribución exacta de un registro físico se comprueba en su propia fila.

### Matriz de atribución

| Fila persistida | Registro de cohorte | Visible para A | Visible para B |
|---|---|---|---|
| Organización A, cohorte A | A | Sí | No |
| Organización B, cohorte B | B | No | Sí |
| Sin organización, cohorte A | A | Sí | No |
| Sin organización, cohorte B | B | No | Sí |
| Sin organización, cohorte aún no confirmada | Ausente | No | No |
| Organización A, sin cohorte | No aplica | Sí, en totales | No |
| Sin organización ni cohorte | No aplica | No | No |
| Organización B, cohorte registrada a A | A | No | Sí, en lectura agregada por organización |

La última fila describe una discrepancia de datos. No es permiso para
abrir un curso de otra organización. El acceso a un recurso de curso
se verifica en su propia capa de autorización. Guardar la discrepancia
y revisarla con los datos de origen.

## CON-ORG: política vigente

La política versionada del tutor se lee para la organización activa.
Si falta una política propia, se conserva el límite base de configuración.
La ausencia de una política no permite tomar la de otra organización.

| Caso | Organización A | Organización B | Observación |
|---|---|---|---|
| CON-ORG-01 | Política de cero llamadas | Sin política | A queda bloqueada y B usa su límite base |
| CON-ORG-02 | Política de dos llamadas | Política de siete llamadas | Cada snapshot muestra su límite |
| CON-ORG-03 | Nueva versión para A | Política anterior de B | Solo cambia A |
| CON-ORG-04 | Tokens agotados | Tokens disponibles | B no hereda el consumo de A |
| CON-ORG-05 | Costo alcanza el límite | Costo por debajo del límite | Se rechaza solo el primer caso |
| CON-ORG-06 | Último permiso en curso | Sin permisos abiertos | El último cupo se protege dentro de A |
| CON-ORG-07 | Se cierra un permiso de A desde otro hilo | B conserva su estado | El permiso libera el contador original |
| CON-ORG-08 | Se cierra dos veces el permiso anterior | B conserva su estado | A no recibe cupos extra |

### Comprobar el versionado

1. Consultar la política activa de A y B.
2. Registrar la versión y límites de cada una.
3. Escribir una política de prueba para A con un motivo identificable.
4. Consultar de nuevo ambas organizaciones.
5. Verificar que A conserva la versión anterior como historia.
6. Verificar que B conserva su versión activa.
7. Consultar el snapshot operativo de cada organización.
8. Ejecutar una llamada de A y otra de B con claves distintas.
9. Comparar los contadores.
10. Restaurar la configuración del laboratorio con el flujo autorizado.

No modificar directamente tablas de política para probar una ruta de
administración. Las inserciones directas de fixtures son útiles para
una prueba de repositorio, pero no demuestran autorización ni auditoría
HTTP. Usar la operación administrativa para comprobar esas capas.

### Leer políticas para una comparación

El siguiente ejemplo es una consulta de solo lectura para una base
descartable o una sesión autorizada. Los parámetros se cargan con
`psql -v` y deben corresponder al alcance autorizado.

~~~sql
BEGIN READ ONLY;

SELECT organization_id,
       function_key,
       period_kind,
       max_calls,
       max_tokens,
       max_cost_usd,
       effective_from,
       effective_to
FROM llm.gateway_budget_policies
WHERE organization_id = :'organization_id'::uuid
  AND function_key = 'TUTOR'
  AND period_kind = 'UTC_DAY'
ORDER BY effective_from DESC;

ROLLBACK;
~~~

Una fila con `effective_to` nulo es la versión actual de esa función
y período. Comparar el costo como decimal y respetar la precisión
persistida. Una comparación en punto flotante puede crear diferencias
en el último decimal que no corresponden a una diferencia de política.

## CON-REST: reconstruir el presupuesto

Al arrancar, el presupuesto reconstruye llamadas, tokens y costo del
período. La consulta agrupa por organización y función. Las exclusiones
preservan la separación entre plataforma, credenciales personales y
proveedores locales.

| Evidencia | Tratamiento en reconstrucción |
|---|---|
| Resultado OK o VALID | Cuenta si pertenece al conjunto de plataforma |
| Falla con costo positivo | Cuenta según la regla de gasto observado |
| Falla sin costo y sin resultado válido | No se suma como uso consumido |
| Credencial personal | Se conserva evidencia, se excluye del presupuesto |
| Proveedor ONNX local | Se conserva evidencia, se excluye del presupuesto |
| Solo tokens de entrada conocidos | Se conserva la entrada conocida |
| Solo tokens de salida conocidos | Se conserva la salida conocida |
| Ambos componentes ausentes | El agregado de tokens aporta cero |
| Fila anterior al inicio del período | No se incluye en la reconstrucción |

Para una comprobación puntual, filtrar por la organización del caso y
observar por qué una fila se incluiría. No usar esta consulta como un
reporte general de facturación.

~~~sql
BEGIN READ ONLY;

SELECT l.organization_id,
       l.function_key,
       count(*) AS calls,
       sum(coalesce(l.input_tokens::bigint, 0)
           + coalesce(l.output_tokens, 0)) AS tokens,
       coalesce(sum(l.cost_usd), 0) AS recorded_cost_usd
FROM llm.ai_call_log l
WHERE l.occurred_at >= :'start_utc'::timestamptz
  AND l.organization_id = :'organization_id'::uuid
  AND (l.outcome IN ('OK', 'VALID') OR l.cost_usd > 0)
  AND l.credential_scope IS DISTINCT FROM 'USER'
  AND NOT EXISTS (
    SELECT 1
    FROM llm.provider_credentials c
    WHERE c.id = l.credential_id
      AND c.owner_user_id IS NOT NULL
  )
  AND lower(btrim(l.provider)) <> 'onnx-local'
GROUP BY l.organization_id, l.function_key
ORDER BY l.function_key;

ROLLBACK;
~~~

La consulta de diagnóstico usa el mismo límite inferior que la
reconstrucción de presupuesto. Para una ventana de informe con un
extremo superior, usar la consulta del apartado siguiente.

### Ejemplo de tokens parciales

Preparar tres filas del tutor para A:

1. Entrada 31 y salida ausente.
2. Entrada ausente y salida 17.
3. Entrada y salida ausentes.

El total conocido es 48 tokens. Sumar primero los dos campos de una
fila sin tratar su nulidad descartaría los 48. La prueba SQL comprueba
que cada componente ausente se trata por separado.

Probar también entradas y salidas de valor entero máximo en una fila
sintética. La suma debe ampliarse antes de acumular; la intención es
verificar aritmética, no generar una llamada con ese tamaño.

### Cambio de día

Medir el período en UTC. Una petición admitida antes del límite temporal
puede finalizar después. El permiso local que se abre en un día se
cierra en su propio estado de admisión y no libera un permiso del día
nuevo. El uso observado se registra en el momento que corresponde al
flujo de contabilización.

Para reproducir la frontera sin esperar la medianoche, usar el reloj
inyectable del presupuesto. La prueba de SQL fija marcas de tiempo y
comprueba filas anteriores y exactamente iguales al inicio.

## CON-HIST: conciliación de reportes

Para comparar la API y el registro, usar las mismas fechas, filtros y
organización. El comienzo es inclusivo y el final es exclusivo. Un
día indicado como fecha se traduce al rango UTC correspondiente.

~~~sql
BEGIN READ ONLY;

SELECT l.domain,
       l.provider,
       l.model,
       count(*) AS calls,
       sum(coalesce(l.input_tokens::bigint, 0)) AS input_tokens,
       sum(coalesce(l.output_tokens::bigint, 0)) AS output_tokens,
       coalesce(sum(l.cost_usd), 0) AS recorded_cost_usd
FROM llm.ai_call_log l
LEFT JOIN llm.course_organizations o
  ON o.course_id = l.course_cohort_id
WHERE l.occurred_at >= :'from_utc'::timestamptz
  AND l.occurred_at < :'until_utc'::timestamptz
  AND coalesce(l.organization_id, o.organization_id) = :'organization_id'::uuid
  AND (:'include_non_ai'::boolean OR l.course_ai_enabled IS DISTINCT FROM false)
GROUP BY l.domain, l.provider, l.model
ORDER BY l.domain, l.provider, l.model;

ROLLBACK;
~~~

El reporte por usuario además exige los datos necesarios para atribuir
usuario y curso. Una llamada de plataforma sin cohorte no se convierte
en consumo de alumno por el hecho de que tenga un identificador de
usuario. El resultado de latencia usa la población de filas de la vista
que se está consultando.

### Validar vistas juntas

Para un conjunto pequeño de filas sintéticas, comparar:

- Total general de llamadas y costo.
- Desglose por dominio.
- Desglose por proveedor y modelo.
- Mediana de latencia dentro del dominio.
- Serie por día UTC.
- Candidatos de consumo por usuario.
- Filtro `include_non_ai` con y sin filas de cursos deshabilitados.
- Exclusión de filas sin dueño confirmado.
- Precedencia de la organización explícita.

En una serie de tiempo el repositorio puede devolver solamente períodos
con actividad. El consumidor completa períodos vacíos según su contrato.
Un período sin punto y un punto con cero no implican que se haya perdido
una fila.

### Reproducción con dos organizaciones

1. Insertar evidencia histórica sintética sin organización para dos cursos.
2. Consultar los totales antes de registrar sus dueños.
3. Registrar A como dueño de un curso y B del otro en el laboratorio.
4. Consultar los reportes de A y B.
5. Comparar costo y cantidad por cada curso.
6. Verificar que ninguna fila de evidencia cambió de organización almacenada.
7. Agregar una fila explícita para B y comprobar que mantiene precedencia.
8. Repetir con una fila de IA deshabilitada.
9. Comparar el reporte con y sin `include_non_ai`.
10. Confirmar que una fila sin curso y sin organización queda fuera.

`HistoricalConsumptionIsolationIT` cubre estas formas de lectura con
PostgreSQL. `TutorBudgetOrganizationPolicyIT` cubre la reconstrucción
del presupuesto. No usar una de esas pruebas como sustituto de la otra.

## Errores de interpretación frecuentes

| Observación | Qué revisar antes de concluir |
|---|---|
| El total del tutor es menor que las llamadas físicas | Reintentos, fallas no cobradas y exclusiones |
| El gasto de reportes no coincide con los créditos | Ventana, política, precio y libro económico |
| Un costo de A aparece en B | Organización explícita, dueño y alcance del reporte |
| A y B tienen el mismo límite | Posible uso del límite base en ambos |
| La alerta al 80 % no coincide con el límite de admin | Revisar qué límite usa la alerta y cuál usa la admisión |
| Falta un dato histórico | Propiedad de cohorte, fecha, dominio y filtro de IA |
| El día del informe no coincide con la hora local | Confirmar las fronteras UTC |
| El replay no aumenta el uso | La respuesta idempotente puede haberse recuperado |

## Límites de la comprobación

El contador de permisos es local a la instancia. Esta prueba no promete
exclusión global entre réplicas. El costo y los tokens de una respuesta
se conocen después de despachar, por lo que el control operativo no
reserva por anticipado todos los tokens posibles de cada respuesta.

El fallback de organización en reportes es una regla de lectura. No
migra datos, no escribe una organización en la fila y no demuestra
facturación. Si hace falta reconciliar montos de un proveedor, usar
las fuentes autorizadas de ese proveedor y del libro económico.
