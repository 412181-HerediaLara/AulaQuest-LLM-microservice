# Tutor — distinguir «la cohorte no tiene material» de «el material no alcanzó»

Fecha: 2026-10-17. Épica «G03 — Tutor», capa 3 (material del curso).
Estado: **integrado en `develop` por el PR #217**. Sin cambios de contrato con otros equipos ni
de esquema. En la prueba del servidor del 17/10/2026 todavía no estaba desplegado: las métricas
seguían usando `result="empty"`. La verificación de `no_material` e `insufficient` en esa instancia
queda pendiente después del despliegue.

## Por qué

La capa 3 del tutor busca material usando solo el id de cohorte. El material llega desde Cursos
con un id y la pregunta del alumno llega desde Desafíos con otro; tienen que coincidir. Si no
coinciden, el tutor busca en una cohorte vacía y responde sin material, sin error.

Hasta ahora la métrica `llm.tutor.retrievals` contaba con `result=empty` dos situaciones distintas:

- **La búsqueda no trajo ningún fragmento de la cohorte.** No hay material activo, el id de cohorte
  no es el del material, o falló el embedding de la pregunta.
- **Hay material, pero ningún fragmento alcanza la regla de respaldo** para esa pregunta. Es normal:
  el apunte no cubre lo que se preguntó.

Un id mal enviado se veía igual que una pregunta que el apunte no cubre, y no se detectaba.

## Qué se agregó

| Dónde | Qué |
|---|---|
| `TutorRagContextPort.RagContext` | Campo `materialFound`: si la búsqueda trajo algún fragmento de la cohorte, aunque no alcance el respaldo. Un constructor sin el campo asume `true`, el comportamiento anterior |
| `TutorRagContextService` | Carga `materialFound` según si la recuperación por cohorte devolvió fragmentos |
| `TutorMaterialLookup` | El resultado `EMPTY` se separa en `NO_MATERIAL` e `INSUFFICIENT`. Con `NO_MATERIAL` deja una línea de log `INFO` con el id de cohorte, sin el mensaje del alumno |
| Métrica `llm.tutor.retrievals` | La etiqueta `result=empty` se reemplaza por `no_material` e `insufficient` |

## Para qué sirve

- Detectar cohortes cuyo id no coincide con el del material, o que no tienen material cargado: si
  una cohorte con alumnos aparece siempre como `no_material`, hay que revisar el id o pedir el
  material.
- Saber cuánto del «sin material» es esperable (`insufficient`) y cuánto es un problema de datos
  (`no_material`).

## Qué no cambia

- Lo que responde el tutor y lo que ve el alumno: en los dos casos responde sin material, como antes.
- La regla de respaldo y el chat RAG (`/rag/chat`), que no usa este contexto.
- El agente del chat, que usa el mismo contexto y sigue leyendo solo los fragmentos.
- Los contratos con otros equipos y la base de datos.

## Límites

- `no_material` incluye una falla del embedding de la pregunta, porque en ese caso la búsqueda
  tampoco trae fragmentos. Si muchas cohortes pasan a `no_material` a la vez, conviene revisar
  primero el servicio de embeddings.
- Quien tenga un tablero o una alerta sobre `result=empty` deja de ver datos. En el repositorio no
  hay alertas sobre esa etiqueta; la documentación del tutor se actualizó.

## Pruebas

- `TutorRagContextServiceTest`: `materialFound` es verdadero con respaldo y con material sin
  respaldo, y falso para una cohorte sin documentos.
- `TutorMaterialLayerTest`: el caso con material sin respaldo cuenta `insufficient`, y el caso sin
  ningún fragmento cuenta `no_material`; en los dos el tutor responde sin material.
