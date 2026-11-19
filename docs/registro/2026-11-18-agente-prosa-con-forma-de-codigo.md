# Asistente: el nivel AGENT no oculta líneas con forma de código en la prosa

Fecha: 2026-11-18.
Alcance: filtro de salida de `/assistant/steps` (JSON y SSE), `POST /tutor/interactions` con `assistance=AGENT` y clasificador de intención.
Estado: implementado, PR #525. Sin migración, sin cambio de OpenAPI ni de campos.

## Antes

El filtro de salida aplicaba la regla del tutor a cada línea de prosa fuera de bloques en los tres niveles:
una línea con forma de código (`server.port=8081`, `int x = 0;`) se reemplazaba por
«[Código oculto: intentá escribirlo vos]», también en `AGENT`, el nivel pensado para escribir código.

## Regla vigente

- `AGENT`: la prosa no se filtra por su forma (`Assistance.hidesCodeShapedProse()`, una sola condición para
  `AssistanceGuard` y `AssistantStreamGuard`). Se mantiene: comparación con `expected_solution` (texto y estructura,
  acumulada en el stream, en todos los niveles), tope de líneas por bloque (`LLM_ASSISTANT_MAX_BLOCK_LINES`, el bloque
  que lo supera se reemplaza por el marcador) y política de tool calls.
- `ASSISTED` y `SOCRATIC_TUTOR`: sin cambio. En `ASSISTED` el código viaja en bloques de hasta 30 líneas y la regla de
  prosa evita saltear ese tope escribiendo código fuera de los bloques.
- Alcance en `/tutor`: `TutorInteractionService` usa el mismo `AssistanceGuard`, así que `assistance=AGENT` recibe la misma regla.
- Clasificador: pedir levantar, ejecutar, compilar, instalar o probar el proyecto o usar una herramienta no es
  `asks_solution` (misma frase en el archivo del prompt, el respaldo y los criterios Jev). No se agregan etiquetas
  (los consumidores de `intent_label` en Prácticos tienen un conjunto fijo). `asks_solution` sigue sin cortar `AGENT` ni `ASSISTED`.

## Documentos corregidos

`docs/contracts/assistant-steps.md` (`guard_action` y SSE), `tutor-como-funciona.md` (Capa 6),
`clasificador-de-intencion.md` (prompt; la medición de esta edición está pendiente).

## Evidencia

`AssistanceGuardTest`, `AssistanceEnumsTest`, `AssistantStreamingTest` (fuga de la solución en prosa y partida en
bloques, para `AGENT`), `TutorIntentClassifierTest`, `TutorIntentClassifierJevTest`, `TutorPromptAndMetricsComprehensiveTest`.
