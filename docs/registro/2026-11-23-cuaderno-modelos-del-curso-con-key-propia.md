# Cuaderno: la key del alumno de otro proveedor responde con los modelos que fijó el curso

Fecha: 2026-11-23. Feature aditiva del back (el front, en paralelo, contra el mismo contrato). Contrato 4.133.0 (el plan
decía 4.129.0; develop ya llegó a la 4.132.0).
Migración V333 (el plan decía V330; develop la ocupó con el tool calling), aprobada por Lucas el 2026-11-23.

## Reglas

1. El cuaderno reusa la configuración de la ayuda de código sin tocarla: los modelos que el docente fijó por proveedor
   (`llm.course_student_key_model`, función `code_agent`), con los mismos filtros (proveedor admitido, modelo habilitado
   por el ADMIN, retención aceptada). Sin modelos fijados el comportamiento es el de antes.
2. Sin flag ni propiedad nueva: lo acotan el interruptor `student_key_enabled` del cuaderno, las keys de alumnos de la
   organización y los modelos fijados. Se ignora el `practice_mode` del agente.
3. Solo cuentan las keys `ACTIVE`; una `FAILING`/`SUSPENDED` no abre la rama nueva. Sin cooldown ni respaldo.
4. Con elección `student`, en orden: (a) el modelo que eligió el alumno si sigue usable; (b) key del proveedor del modelo
   del curso → el modelo del curso, como antes; (c) si no (antes `PROVIDER_MISMATCH`) → el primer modelo fijado usable
   de la primera key activa, por prioridad, que tenga uno; (d) si no, como antes. Con elección `course` responde la del
   curso; en el caso (c) el motivo es `CHOSEN_COURSE`.
5. El modelo elegido se revalida en cada pedido; si dejó de ser usable se ignora en silencio. `NO_COURSE_MODEL` sigue
   igual.

## Qué cambió

- **Preferencia de modelo.** `NotebookModelPreferencePort` + `JdbcNotebookModelPreference` sobre
  `llm.notebook_model_preference` (V333, PK organización + curso + alumno, FK al despliegue con `ON DELETE CASCADE`).
- **Modelos fijados.** `NotebookPinnedKeys` (nuevo) lee la política del curso, el catálogo de proveedores admitidos y la
  habilitación/retención del ADMIN, solo lectura; `StudentKeyChain` y `StudentKeyModelPicker` no se tocaron.
- **Resolver.** `NotebookKeyResolver` recibe `NotebookPinnedKeys` por un setter opcional (`usePinnedKeys`, sin tocar el
  constructor) y suma las ramas (a) y (c). `NotebookKeyChoice` y las vistas del estado no cambian de forma: cambia el valor
  (`source = student`, `applicable = true`, `reason = null` donde antes daba `PROVIDER_MISMATCH`).
- **Endpoint.** `NotebookKeyModelController`: `GET/PUT /courses/{courseId}/agent/notebook/key/model`, mismos permisos y
  puerta que `PUT .../key`. 422 `deployment_id` con `params.reason = MODEL_NOT_AVAILABLE` si el modelo no se ofrece.
- **Elegido y predeterminado.** La vista suma `chosen_deployment_id`: la preferencia guardada con `PUT` mientras siga en
  `models`; `null` sin preferencia, con una que dejó de ser usable (la fila puede quedar) o con `SWITCH_OFF`.
  `selected_deployment_id` no cambia de significado: el modelo que responde hoy, elegido o por defecto, que puede ser el
  del curso y no estar en `models`. Así el front muestra «Predeterminado» y el alumno puede fijar a propósito el que ya
  responde por defecto, sin que un reordenamiento del docente se lo cambie. Un cliente que ignora el campo sigue igual.

## Pruebas

Unitarias: `NotebookPinnedKeysTest` (filtros, orden, prioridad, preferencia válida y obsoleta),
`NotebookKeyResolverPinnedKeysTest` (sin servicio igual que antes, mismatch con y sin pin, elección curso, preferencia,
`SWITCH_OFF`, `NO_KEY`, `NO_COURSE_MODEL`) y `NotebookKeyModelControllerTest`. Siguen verdes los existentes del cuaderno.
`FlywayMigrationResolutionTest` sube la cabeza a V333. Con Testcontainers: `FlywayV333NotebookModelPreferenceTest` y
`AgentNotebookPinnedKeysIT` (llamada real cruzada de proveedor contra WireMock).

## Review corrections

- The authorization matrix includes both new routes with the existing notebook read/write permissions and roles.
- Migration upgrade fixtures include V333 in their exact version lists and counts.
- `deployment_id` is required even though its value may be `null`: an empty object returns 400 without deleting
  the saved choice. An explicit `null` still resets the preference. Unit and HTTP integration tests cover both cases.
- ADR-036 C2 now records the notebook extension introduced by this change.

## Fuera de alcance

Respaldo entre keys y cooldown ("opción 2"), curso sin modelo `AGENT`, cambios a la configuración del agente y a
`GET .../agent/notebook`.
