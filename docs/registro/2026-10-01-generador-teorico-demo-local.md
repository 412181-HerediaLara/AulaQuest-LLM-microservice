# Generador teórico: alcance de la primera entrega y demo local — 2026-10-01

## Decisión anterior

La épica EP-11 quedó cargada el mismo día
([`2026-10-01-epica-11-generador-evaluaciones.md`](2026-10-01-epica-11-generador-evaluaciones.md))
con el generador teórico descrito como en
[`02-funciones-de-ia.md`](../03-capacidades-de-ia/02-funciones-de-ia.md) (Parte 1): reparto por tipo,
dificultad y **unidad**, tres tipos de pregunta (opción múltiple, verdadero/falso y desarrollo),
regeneración a pedido del docente sin tope, y los tipos y la pantalla a acordar con Tema 04 y con el
frontend compartido antes de construir.

## Motivo

Al bajar el diseño contra el código aparecieron tres diferencias:

- Los fragmentos indexados (`rag_chunks`, V28) guardan documento, página y texto, pero **no unidad ni
  tema**. Elegir por unidad exigiría una migración y volver a ingerir el material.
- El RAG es de otro equipo y el gateway de modelos lo usan las demás funciones. El generador tiene que
  consumirlos tal como están para no romper nada ajeno.
- Hace falta probar la funcionalidad antes de coordinar con otros equipos, así que la primera entrega
  es una demo local, como las del tutor y del evaluador.

## Regla vigente

- **Primera entrega: demo local** del generador teórico con LLM-EP11-H01, H02 y H03, con una página de
  prueba. El acuerdo con el frontend compartido y la confirmación de Tema 04 quedan para después de la
  demo y no la frenan.
- **Material por documento y páginas.** El docente elige uno o más PDF ya subidos al curso, con un
  rango de páginas opcional y un tema de foco opcional. No se elige por unidad.
- **Cuatro tipos en la primera versión:** opción múltiple, verdadero/falso, respuesta de una palabra y
  desarrollo. El esquema debe permitir sumar tipos sin cambiar los existentes.
- **Indicaciones libres del docente.** Son opcionales, tienen largo máximo y viajan delimitadas como
  dato: no cambian la cantidad, los tipos ni la regla de que toda pregunta sale del material.
- **Copia del fragmento.** Cada pregunta guarda documento, página y texto del fragmento usado. Como un
  PDF subido no se edita (subir de nuevo crea otro documento), no hace falta comparar contenido: se
  comprueba que el documento siga activo al generar y al aprobar.
- **Tope de 3 regeneraciones por pregunta** a pedido del docente. Editar a mano no tiene tope.
- **RAG y gateway se consumen sin modificar.** Si falta una capacidad (por ejemplo salida
  estructurada), se resuelve en código propio del generador o se le pide al equipo dueño.
- No se usa un producto externo (se evaluó NotebookLM): no ofrece el reparto exacto, la fuente por
  pregunta ni el paso por el gateway.

### Orden de trabajo para la demo

| Paso | Tareas (Taiga) | Qué deja |
|---|---|---|
| 1. Contratos y esquema | 4608, 4622, 4630 | Pedido, esquema de los cuatro tipos y acciones de revisión, aprobados por el equipo |
| 2. Migraciones (con aprobación) | 4609, 4631 | Tablas de solicitudes, borradores y revisiones |
| 3. Núcleo sin base ni modelo | 4623, 4624 | Plan del parcial y selección de fragmentos, con pruebas unitarias |
| 4. Generación y validación | 4629, 4625, 4626, 4627 | Una pregunta por llamada, validada y regenerada hasta 3 veces |
| 5. Pedido y trabajo | 4610, 4611 | Pedido aceptado, estado y procesamiento en segundo plano |
| 6. Revisión y aprobación | 4632, 4633, 4634 | Editar, descartar, regenerar con tope y aprobar |
| 7. Pruebas de punta a punta | 4613, 4628, 4636 | `./mvnw verify` en verde con cobertura de 90 % o más |
| 8. Demo local | 5324 | Página de prueba que recorre el flujo completo |

Quedan para después de la demo: cupo por docente y autorización por curso (4612, 4635), documentación
del contrato (4614), y las historias H04 a H08.

## Fuentes

- Fichas: [`historias/ep-11/`](../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-11/README.md)
  (h01, h02, h03) y [`tareas/ep-11/`](../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/tareas/ep-11/README.md).
- Esquema del material: `app/src/main/resources/db/migration/V28__tutor_conversations_and_rag.sql`.
- Taiga: historias ref 4607, 4615 y 4616; tareas ref 4608, 4610, 4622 a 4625, 4627, 4628, 4632, 4633
  y 4636 actualizadas; tarea ref 5324 nueva (demo local).

## Documentos corregidos

Fichas de historia h01, h02 y h03 de EP-11, sus fichas de tareas y los índices de historias y tareas
(EP-11 pasa de 47 a 48 tareas y de 217 a 223 h). No se modificó
[`02-funciones-de-ia.md`](../03-capacidades-de-ia/02-funciones-de-ia.md), que sigue describiendo el
diseño general por unidad y tema, ni `AGENTS.md` / `CLAUDE.md`.

## Pendiente

1. Aprobación explícita de las migraciones (tareas 4609 y 4631) antes de escribir SQL.
2. El Product Owner confirma el alcance del generador.
3. Quién construye el trabajo durable compartido: LLM-EP11-H01 o la historia ref 4030 de EP-10.
4. Tema 04 confirma el esquema de los cuatro tipos antes de la entrega (H07).
5. Verificar qué ofrece hoy el gateway para pedir JSON y qué búsqueda expone el RAG para el tema de foco.

## Responsable y evidencia

Actualizado en Taiga el 2026-10-01 y releído desde la respuesta de cada actualización. `git diff --check`
limpio sobre las fichas. No se escribió código, migración ni contrato.
