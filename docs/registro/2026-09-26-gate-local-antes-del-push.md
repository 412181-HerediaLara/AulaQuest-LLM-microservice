# Gate local obligatorio antes del push

## Decisión anterior

El workflow diario pedía una revisión pre-PR con pruebas generales, pero no concentraba un
procedimiento completo, repetible y explícito para validar la rama inmediatamente antes del push.
`AGENTS.md` exigía quality gates al terminar una tarea, sin requerir que el agente presentara esa
evidencia antes de declarar el cambio listo.

## Motivo

Durante la migración al repositorio oficial se detectaron incumplimientos de Checkstyle y PMD en
código que funcionaba. El equipo necesita recibir ese feedback antes de publicar la rama, con la
misma configuración versionada que emplea el reactor Maven.

## Regla vigente

Antes del push, la persona responsable debe actualizar la feature, revisar el diff y ejecutar
`git diff --check`, `./mvnw clean compile`, `./mvnw verify` y `./mvnw jacoco:report`. Debe corregir
el código y las pruebas ante cualquier fallo, sin alterar reglas, supresiones ni umbrales. Cuando
el cambio aplica, también debe verificar su escenario funcional exitoso y sus errores controlados.

Un agente debe ejecutar y reportar los controles aplicables antes de declarar una tarea lista o
recomendar el push. Las skills aplicables guían su ejecución, pero no sustituyen los gates. El
agente nunca hace push; esa publicación queda a cargo de una persona.

## Fuentes y documentos corregidos

- [`AGENTS.md`](../../AGENTS.md), §6.D: obligación y evidencia exigible al agente.
- [`Workflow diario`](../09-flujo-de-trabajo-del-equipo/02-workflow-diario.md): procedimiento
  operativo antes del push.
- [`Flujo de trabajo`](../09-flujo-de-trabajo-del-equipo/README.md): entrada actualizada.

## Responsable y evidencia

Responsable: equipo de Tema 07. Evidencia: revisión de los comandos y rutas Maven configuradas en
el `pom.xml` raíz y de las reglas versionadas en `.code_quality/`.
