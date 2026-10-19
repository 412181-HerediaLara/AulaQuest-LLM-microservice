# Decisión: vista de consumo por profesor y por alumno (HU E, tarea E1)

> **Estado al 2026-10-19: decisión funcional del equipo LLM para integración y demo del TPI,
> con datos de prueba.** No constituye aprobación institucional para uso con datos reales.
> Se conserva el default OFF y el historial de la propuesta original. Tarea E1 (Taiga ref 7851) de la HU E
> (ref 7837). Complementa [`2026-10-10-decisiones-consumo-ia-fase-1.md`](2026-10-10-decisiones-consumo-ia-fase-1.md)
> (A1: qué se guarda por llamada) y el contrato de las pantallas
> [`tema-12-consumo-ia-pantallas.md`](../contracts/equipos/tema-12-consumo-ia-pantallas.md).
> No agrega migraciones: lee `llm.ai_call_log` y `llm.student_ai_allocation`, que ya existen.

## Decisión del equipo LLM — 2026-10-19

El equipo LLM acordó habilitar para ADMIN la visualización individual de consumos de IA de
estudiantes y profesores dentro del TPI. Se registra el acuerdo comunicado para esta actualización,
sin atribuir nombres, firmas ni conformidades institucionales que no constan.

**Trazabilidad disponible:** el acuerdo interno y su fecha/alcance fueron comunicados por el
solicitante del equipo LLM para registrarlos el 2026-10-19. No se aportó acta, ticket ni hilo
verificable del acuerdo; no se inventa un enlace o una firma. La
[PR #237](https://github.com/2026-P4-BE/tpi-llm/pull/237) permite seguir el registro versionado
y su revisión, pero no sustituye esa fuente primaria ni constituye aprobación institucional.
Si se aporta una referencia verificable posteriormente, se incorporará aquí sin reescribir
el alcance histórico. Este documento registra una decisión interna de demo, no una
autorización irrestricta de exposición de datos personales.

- **Alcance habilitable:** entorno no productivo de integración/demo, identidades y consumos
  sintéticos de prueba. El acuerdo no habilita por sí mismo una operación sobre un servidor.
  El flag es global a la instancia: no anonimiza ni restringe por cohorte. No activarlo bajo
  este acuerdo en una instancia que pueda devolver datos reales; un filtro del frontend no
  sustituye ese aislamiento.
- **Controles preservados:** autorización ADMIN, consulta auditada antes de leer los datos,
  filtros/paginación y ausencia de nombres, prompts, respuestas o soluciones en la vista.
  Si falla la auditoría, no se entrega información. Back Office accede por el API Gateway.
- **Configuración reversible:** `LLM_CONSUMPTION_USER_VIEW_ENABLED=true` solo en ese entorno,
  aplicada al iniciar/recrear el contenedor por su operador autorizado. El valor global por
  defecto sigue en false; OFF devuelve 404 para una consulta ADMIN válida.
- **Revisión académica:** si los profesores solicitan cambios, se puede desactivar la vista
  con la misma variable en false y recrear el contenedor. Desactivar no borra consumo ni auditoría.
- **Datos reales:** requerirán la aprobación institucional y de protección de datos que
  corresponda, incluyendo finalidad, acceso, auditoría y retención. No se presume concedida
  por este acuerdo del equipo ni por la existencia de la pantalla en Back Office.
  Cualquier dato no sintético debe estar expresamente autorizado para el entorno/finalidad
  concretos antes de habilitar la vista; no consta tal autorización adicional en este registro.
- Se conserva la clasificación de rol derivada que se describe abajo, con sus limitaciones;
  no se convierte en padrón de personas ni se agrega un nuevo campo o contrato.

No se habilitan cobros comerciales ni se cambian tarifas, presupuestos o seguridad.
El [procedimiento operativo](../contracts/equipos/tema-12-consumo-ia-pantallas.md#107-vista-por-usuario-integracióndemo-del-tpi)
detalla configuración persistente, verificación y desactivación; debe ejecutarlo un operador
con autorización específica para el entorno, no como efecto automático de este registro.

## Historial y justificación del flag

El 2026-10-10 el estado original era **«PROPUESTO. Nada de esto está firmado»**: se documentaron
los datos personales, controles y riesgos antes de publicar la vista. Por eso se incorporó
un flag OFF por defecto, además de ADMIN y auditoría. El acuerdo acotado del 2026-10-19
permite preparar la demo con datos de prueba, pero no elimina esa protección ni sustituye
las aprobaciones pendientes para datos reales. Se mantienen debajo las reglas y riesgos
originales; las referencias a confirmación de Producto se leen con esta distinción de alcance.

## Qué se muestra

`GET /api/llm/admin/consumption/users?role=PROFESSOR|STUDENT`, una fila por usuario y curso:

| Campo | Qué es |
|---|---|
| `user_id` | UUID del usuario. El nombre **no** vive en este servicio: lo resuelve el front con Identidad (Tema 01) |
| `course_cohort_id` | Curso-cohorte de la fila |
| `allocated_usd` | Total asignado al alumno en ese curso. Para un profesor es `0.0000`: no se le asigna dinero |
| `consumed_usd`, `remaining_usd` | Consumo estimado y lo asignado menos lo consumido (puede ser negativo) |
| `calls`, `tokens` | Cantidad de llamadas y tokens consumidos |
| `course_pools` | Total, asignado y disponible de cada curso que aparece en la página |

Dinero como cadena decimal en USD con 4 decimales. Paginado, con tope de tamaño. Respeta `include_non_ai`
(por defecto `false`).

## Quién la ve

- **Solo ADMIN.** Un profesor, un alumno o un servicio sin ese rol recibe 403.
- Es una **excepción acotada y documentada** a la regla de que el panel agregado de costos no muestra
  alumnos. El panel agregado (`/summary`, `/providers`, `/domains`, `/timeseries`) sigue sin mostrar a
  nadie.
- El profesor ve el reparto de **sus** cursos por otro endpoint (HU J); no esta vista.

## Qué NO se muestra

Texto de conversaciones, prompts, respuestas, historial, soluciones ni nombres. Tampoco el dominio ni el
modelo de cada llamada por usuario: solo cifras agregadas por usuario y curso.

## Auditoría

Cada consulta deja una fila en `llm.audit_events` (acción `consumption.users.queried`) con quién consultó,
cuándo y con qué filtros (`role`, `course_cohort_id`, `include_non_ai`, página y tamaño). **No** se guarda
el resultado. La auditoría usa la tabla ya existente, con `X-Request-Id` y `traceparent`.

## Cómo se distingue profesor de alumno

`llm.ai_call_log` guarda el usuario de cada llamada pero **no su rol**, y esta etapa no agrega una columna
(sería otra migración con su aprobación). Se deriva así, por curso:

1. Si el usuario tiene dinero asignado en el curso, es **STUDENT** (solo se asigna a alumnos activos).
2. Si no, y tiene alguna llamada del dominio `generator` en ese curso, es **PROFESSOR**.
3. Si no, y tiene llamadas de `tutor`, `agent`, `evaluator`, `personalized_challenge` u
   `open_answer_grader`, es **STUDENT**.
4. Un usuario que solo tiene llamadas de `rag`, `moderation`, `platform` o `unattributed` no aparece en
   ninguna de las dos pestañas: de esas llamadas no se puede deducir el rol.

**Riesgos conocidos de esta heurística**, que producto debe aceptar o rechazar:

- Un profesor que solo usa el tutor aparece como alumno.
- Un alumno que solo consulta el RAG no aparece.
- Cambios de rol dentro de un curso no se reflejan hasta que haya llamadas nuevas.

**Alternativa exacta:** una columna `user_role` en `ai_call_log` que cada llamador completa. Es más
precisa, pero exige migración, tocar la atribución de la etapa 2 y aprobación explícita. No se hace sin
decisión de producto.

## Qué queda fuera de esta etapa

Antecedente de la propuesta original del 2026-10-10, no verificación actual de estados de Taiga:

La HU E dice que la vista "cruza los topes de usos y tokens" de las historias de límite de cuota versionado
(ref 371) y de tokens por alumno (ref 6765). **Ambas están en estado Nueva y no existen en el código**, así
que no hay tope contra el cual cruzar. La vista muestra asignado, consumido y restante en USD y los tokens
consumidos; el cruce se agrega cuando esas historias existan.

## Datos personales

El `user_id` es dato personal. Controles implementados: acceso solo ADMIN, auditoría de cada consulta
y ausencia de contenido/nombres. La retención del detalle según A1 sigue en 13 meses propuestos,
aún **sin proceso que borre las filas vencidas**. La retención no es una garantía operativa ni una aprobación
institucional. Para integración/demo se utilizan exclusivamente identidades y consumos de prueba.

## Qué debe confirmar quién

| Punto | Estado | Quién confirma |
|---|---|---|
| Que el ADMIN vea consumo por usuario en integración/demo del TPI con datos de prueba | Acordado por el equipo LLM el 2026-10-19; activación operativa no ejecutada | Equipo LLM; operador autorizado configura el entorno |
| Uso con datos reales / aprobación institucional | No consta aprobación | Producto, institución y responsable de datos personales según corresponda |
| Contenido de la auditoría y su retención | Auditoría obligatoria implementada; aprobación/retención de datos reales pendiente | Responsable de datos personales |
| Regla de rol derivada por dominio, con sus riesgos | Conservada para datos sintéticos; confirmación de Producto para datos reales pendiente | Producto |
| Alternativa de columna `user_role` (migración) | No se hace sin decisión | Producto |
| Dejar fuera el cruce con las historias ref 371 y 6765 | Propuesto | Producto |
