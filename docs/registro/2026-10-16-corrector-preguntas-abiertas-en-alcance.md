# El corrector de preguntas abiertas entra en el alcance (P-01 superada)

Fecha del registro: 2026-10-16. Fecha de la decisión: 2026-10-15. Gobierno de alcance (Tema 07),
LLM-EP12-H01 · T1 (ref 7729).

## Decisión anterior

[P-01](../00-gobierno-y-evolucion/02-decisiones-y-pendientes.md#-p-01--corrector-de-respuestas-abiertas-fuera-de-alcance),
resuelta el 2026-09-06: `llm-service` no ofrece un corrector de respuestas abiertas. La validación de
una entrega corresponde a reglas determinísticas del dominio o a revisión docente, e incorporar un
corrector exige un cambio de alcance con requisitos, riesgos, responsable y validación propios.

## Qué se decidió

El 2026-10-15, los equipos de LLM (Tema 07) y Desafíos Teóricos (Tema 04) acordaron incorporar el
**corrector de preguntas abiertas teóricas** a `llm-service`, con sus **dos caminos**:

- **Sin IA** (LLM-EP12-H01, ref 7729): reglas sobre el material del curso, sin modelos ni embeddings.
- **Con IA** (LLM-EP12-H02, ref 7730): similitud semántica y, solo en la zona gris, un modelo juez;
  con la caída al camino sin IA cuando la bolsa del curso se agota (L7).

El modo de cada curso (`AI_ENABLED` o `NO_AI`, dato de Courses) elige el camino; un curso sin dato usa
el camino sin IA.

## Motivo

Tema 04 necesita una sugerencia de corrección para las respuestas abiertas, que hoy van completas a la
cola manual del docente. El objetivo de la épica G03 (Taiga ref 7726) es que Tema 04 pida a
`llm-service` la corrección de una respuesta abierta y reciba bien o mal **como sugerencia**,
comparando la respuesta contra el material del curso, y que cada curso decida si usa IA.

## Regla vigente

El cambio de alcance cubre lo que P-01 exigía:

| P-01 pedía | Dónde queda |
|---|---|
| Requisitos | Épica G03 (ref 7726) e historias LLM-EP12-H01, LLM-EP12-H02 y L7; contrato en [`tema-04-corrector-preguntas-abiertas-propuesta.md`](../contracts/equipos/tema-04-corrector-preguntas-abiertas-propuesta.md) y `llm-service.openapi.yaml` 3.14.0 |
| Riesgos | Una paráfrasis válida sugerida como incorrecta, una lista de términos sueltos sugerida como correcta y el error del modelo juez. Se mitigan con la revisión docente obligatoria, el mínimo de largo, la detección de listas, la confianza baja a revisión y un conjunto de oro propio |
| Responsable | Equipos de LLM (Tema 07) y Desafíos Teóricos (Tema 04) |
| Validación | Camino sin IA: pruebas unitarias e integrales de los cuatro escenarios de H01. Camino con IA: umbrales calibrados con respuestas reales corregidas a mano (H02 · T2), con un conjunto de oro distinto del del evaluador |

Reglas que no se negocian, en los dos caminos:

- El resultado es una **sugerencia binaria** (`correct`). **El docente decide siempre la nota**: el
  camino sin IA nunca da un veredicto final y el camino con IA nunca da por buena una respuesta dudosa.
- La respuesta del alumno es dato, nunca instrucción, y nunca se usa para buscar el material.
- Toda llamada a un modelo pasa por el AI Gateway.

**Lo que no cambia:**

- [P-03](../00-gobierno-y-evolucion/02-decisiones-y-pendientes.md#-p-03--sin-corrección-académica-automática-por-llm)
  sigue vigente: el **evaluador del uso de IA** (EP-06) no produce notas académicas, ni definitivas
  ni sugeridas. El corrector es otra función, con su propio endpoint, y no convierte al evaluador en
  un corrector académico.
- La corrección de los tipos objetivos (opción múltiple, V/F, respuesta corta) sigue en Tema 04, con
  código y sin IA.

## Fuentes

- Acuerdo entre los equipos de LLM y Desafíos Teóricos por Discord, 2026-10-15.
- Épica G03 "Corrector de preguntas abiertas teóricas" (Taiga ref 7726) y sus historias (refs 7729,
  7730 y L7).
- [`tema-02-cursos-y-matricula.md`](../contracts/equipos/tema-02-cursos-y-matricula.md) §3.4: el modo
  de IA por cohorte ya nombraba al corrector de preguntas abiertas (EP-12) como consumidor.

## Documentos V2 corregidos

- [`02-decisiones-y-pendientes.md`](../00-gobierno-y-evolucion/02-decisiones-y-pendientes.md): P-01
  marcada como superada, P-03 aclarada y las dos notas de alcance de ADR-003 y de la asignación de
  modelos.
- [`matriz-de-vigencia-historica.md`](../00-gobierno-y-evolucion/matriz-de-vigencia-historica.md): la
  fila de P-01 y P-03 se separa; P-01 queda superada.
- [`01-fuentes-de-verdad-y-convenciones.md`](../00-gobierno-y-evolucion/01-fuentes-de-verdad-y-convenciones.md)
  §5: el corrector deja de figurar fuera del alcance.
- [`02-funciones-de-ia.md`](../03-capacidades-de-ia/02-funciones-de-ia.md) §1 y §1b: remiten a este
  registro y al contrato del corrector.
- [`tema-04-desafios-teoricos.md`](../contracts/equipos/tema-04-desafios-teoricos.md): el contrato
  del generador remite al contrato del corrector en vez de a P-01.

## Documentos históricos relacionados

No se reescriben; este registro los supera donde citan P-01 como vigente:

- [`recomendacion-correccion-respuestas-cortas.md`](../01-vision-alcance-y-entrega/03-entregas/recomendacion-correccion-respuestas-cortas.md):
  su técnica de normalización y distancia de edición sigue valiendo para la respuesta corta de Tema 04.
- [`ejemplo-contrato-correccion-semantica-tema-04.md`](../01-vision-alcance-y-entrega/03-entregas/ejemplo-contrato-correccion-semantica-tema-04.md):
  el boceto que precedió al contrato vigente.
- Las épicas, historias y documentos de investigación que mencionan P-01 como vigente.

## Evidencia

Camino sin IA implementado en la rama `feature/llm-ep12-h01-corrector-sin-ia`:

- Contrato acordado y OpenAPI 3.14.0 (`POST /v1/courses/{courseCohortId}/open-answer-corrections`),
  apagado por defecto (`llm.open-answer.enabled`).
- `./mvnw verify` completo en verde: pruebas unitarias e integrales (entre ellas
  `OpenAnswerCorrectionIT` contra PostgreSQL real con los cuatro escenarios de H01), Checkstyle y PMD
  sin violaciones y cobertura global de 92,74 % de instrucciones.
