# Borrador de issue para Tema 03 — sección de Cursos del nodo al crear el intento práctico

> **Estado: BORRADOR, NO ABIERTA (2026-10-31).** Revisado contra `develop` de Motor (`tpi-engine-challenge`),
> Roadmap (`tpi-roadmap`) y Desafíos Prácticos (`tpi-practical-challenge`). Ver la
> [nota de capacidad](../../03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md) §8.

---

## Contexto

El tutor de `llm-service` puede usar solo el material de la unidad del desafío y de las anteriores.
Para eso necesita la **sección de Cursos** donde está el nodo del desafío. El roadmap abre el intento
con `POST /engine-challenge/challenges/{id}/intentos` (`courseId`, `nodeId`, `attemptType`), y el
Motor crea el intento en Desafíos Prácticos (`AttemptCreateRequest`). Ninguno de los dos pasos lleva
hoy la sección.

Revisamos las clases reales de Motor en `tpi-engine-challenge`:
- La elegibilidad y verificación previa al intento se orquesta en `AttemptOpeningOperations`
  (`GatewayAttemptOpeningOperations`), que consulta a Roadmap mediante `GatewayRoadmapEligibilityClient`.
- La respuesta recibida es `RoadmapEligibilityResponse`, mientras que `AttemptGateMetadata` únicamente
  traslada `isMandatory` e `isExam`. Ninguna de estas estructuras recibe hoy datos de la sección ni de
  `courseSectionId`.
- La sección de Roadmap del nodo tiene `courseSectionId` cuando refleja una sección de Cursos
  (sincronizada desde General), pero Roadmap hoy no la expone en su Gate.

La funcionalidad está **apagada** en `llm-service`. Sin el dato, el tutor busca en todo el curso como hoy.

## Qué se pide

1. Al abrir el intento, resolver desde el `nodeId` la sección del Roadmap y su `courseSectionId`.
   Dado que el Motor ya consulta a Roadmap por el gate del nodo en `checkEligibility`, el dato debería
   provenir de esa misma respuesta de Roadmap (ver borrador complementario
   [`roadmap-issue-seccion-del-nodo-en-el-gate.md`](roadmap-issue-seccion-del-nodo-en-el-gate.md)).
2. Mandarlo a Desafíos Prácticos (Tema 05) como `course_section_id` (uuid, opcional) en `AttemptCreateRequest`
   (pedido en paralelo a Tema 05 en
   [`tema-05-issue-seccion-del-intento-para-el-tutor.md`](tema-05-issue-seccion-del-intento-para-el-tutor.md)).
3. Si la sección del nodo no refleja una de Cursos, o no se puede resolver, se omite el campo y el
   intento se crea igual.

## Preguntas para Tema 03

- **P1.** Comprobamos en `tpi-roadmap` (`develop`) que la respuesta actual del gate (`GateEvaluation` /
  `RoadmapEligibilityResponse`) **no trae** la sección ni `courseSectionId` del nodo. ¿Están de acuerdo con
  que Roadmap lo agregue a la respuesta de elegibilidad (como se propone en
  [`roadmap-issue-seccion-del-nodo-en-el-gate.md`](roadmap-issue-seccion-del-nodo-en-el-gate.md)), o prefieren
  obtenerlo por otra vía?
- **P2.** ¿Los intentos teóricos usan el tutor? Revisamos `tpi-theoristcal-challenge` (Tema 04) y
  `TheoreticalAttemptCreationRequest` en `tpi-engine-challenge`, y actualmente no integran el Tutor
  Inteligente (solo el corrector de preguntas abiertas). ¿Confirman si los intentos teóricos quedan fuera
  del tutor o si prevén sumarlos a futuro?
