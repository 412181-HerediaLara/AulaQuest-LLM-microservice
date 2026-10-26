# El tutor deja de nombrar el UUID del desafío

Fecha: 2026-10-25. Épica «#345 · G03 Evaluador». Rama:
`fix/tutor-prompt-sin-id-desafio` (desde `origin/develop`).

## Problema

En producción el tutor socrático le respondía al alumno nombrando el UUID del desafío («…el
objetivo principal del desafío 2cdef546-…»). Al alumno no le dice nada y expone un identificador
interno.

## Causa

`TutorInteractionController` recibe solo ids (no llega título ni enunciado). `TutorPromptTemplate`
armaba `{tema}` como `"Desafío " + challengeId`, y las plantillas `user-v1.txt`/`user-v2.txt`
lo imprimen bajo «TEMA DE LA CONVERSACIÓN». El modelo lo repetía como si fuera el nombre. Ningún
system prompt le prohibía nombrar identificadores.

## Regla vigente

1. `{tema}` ya no lleva el id: es un texto neutro («El desafío práctico que el alumno está
   resolviendo en este intento», o su versión en inglés si `language` es `en`). La firma de
   `buildUserPrompt` no cambia; `challengeId` sigue siendo parámetro pero no se imprime.
2. Los system prompts del tutor (`system-v1.txt`, `system-v2.txt` y `DEFAULT_SYSTEM_PROMPT`) prohíben
   mencionar identificadores internos y piden decir «el desafío» o «este ejercicio».
3. Los tests que esperaban `"Desafío <uuid>"` se actualizaron a propósito: ahora verifican que el id
   no aparece.

## Título de la conversación

`TutorInteractionService#nuevaConversacion` guardaba `"Desafío " + challengeId` como título, que
`GET /tutor/conversations` devuelve al alumno y al docente. Las conversaciones nuevas ahora se crean sin
título y el dominio aplica «Nueva conversación»; `challenge_id` ya viaja en el DTO, así que la UI puede
rotularlo por su cuenta. `TutorConversationShadowSource` usa «Desafío práctico» como enunciado de la
muestra en lugar del UUID. Sin DDL.

**Pendiente (seguimiento):** las filas históricas conservan el título con UUID. Corregirlas requiere un
`UPDATE` y, por `AGENTS.md` §3.1, instrucción explícita; no se hizo. Falta confirmar con el front de
Tema 05 si el listado muestra el título.

## Parámetro `challengeId`

Se conserva en `buildUserPrompt` y `TutorPrompts.render` por compatibilidad de firmas, pero ya no se
imprime en el prompt; el Javadoc lo dice.

## Fuera de alcance

- El arreglo de fondo (que el tutor conozca título y enunciado) requiere cambio de contrato con
  Desafíos Prácticos (Tema 05). No se implementa.
- Prompts de `tutor-rag`, del agente y del evaluador no se tocan. Sin cambios de contratos, base de
  datos ni `pom.xml`.
