# Borrador de issue para Roadmap — sección de Cursos del nodo en la respuesta del Gate

> **Estado: BORRADOR, NO ABIERTA (2026-10-31).** Revisado contra `develop` de Roadmap (`tpi-roadmap`).
> Hace falta para que el Motor de Desafíos (Tema 03) pueda trasladar la
> sección de Cursos a Desafíos Prácticos (Tema 05) al crear el intento. Ver la
> [nota de capacidad](../../03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md) §8.

---

## Contexto

El tutor de `llm-service` puede acotar el material contextual a la unidad del desafío y a las anteriores,
para evitar adelantar contenidos pedagógicos. Para ello, el microservicio de Desafíos Prácticos (Tema 05)
necesita conocer el identificador de la sección de Cursos (`course_section_id`) en la que se ubica el desafío.

El flujo de apertura de intentos funciona de la siguiente manera:
1. El estudiante intenta iniciar el desafío desde el Roadmap.
2. El Motor de Desafíos (Tema 03) recibe el pedido (`POST /engine-challenge/challenges/{id}/intentos` con
   `courseId`, `nodeId`, `attemptType`).
3. El Motor consulta a Roadmap el gate de elegibilidad mediante
   `GET /api/roadmap/courses/{courseId}/students/{studentId}/nodes/{nodeId}/eligibility` (`GateService.evaluate`).
4. Luego, el Motor aprovisiona el intento en Desafíos Prácticos (`POST /api/practical-challenges/attempts`
   con `AttemptCreateRequest`).

Revisamos el código fuente de `tpi-roadmap`:
- El modelo `Section` (`models/Section.java`) y la entidad `NodeEntity` ya conocen la relación con la sección
  de Cursos: el campo `courseSectionId` (UUID) guarda el identificador de la sección de Cursos cuando la unidad
  está anclada a una sección de Cursos (HU-36).
- Sin embargo, el DTO de respuesta del Gate (`GateDtos.GateEvaluation` dentro del envelope `GateEnvelope` en
  `dtos/GateDtos.java`) actualmente expone:
  `eligible`, `reason`, `challenge_id`, `attempt_type`, `is_mandatory`, `course_cohort_id`, `is_exam`,
  `custom_parameters` y `ai_allowed`.
- **No se expone** la sección del nodo ni su `courseSectionId`.

## Qué se pide

1. **Incluir el campo opcional `course_section_id` (UUID, nullable)** en `GateDtos.GateEvaluation`:
   - Cuando el nodo evaluado pertenezca a una sección que tenga anclado un `courseSectionId` (sección sincronizada
     de Cursos), informar dicho UUID en el JSON de respuesta: `"course_section_id": "b1e2c3d4-0005-4a00-8000-000000000005"`.
   - Cuando la sección sea manual de Roadmap (sin vínculo a Cursos) o el nodo no tenga sección anclada, omitir el
     campo o devolver `null`.

## Beneficio

El cambio es puramente aditivo y retrocompatible. Permite que el Motor de Desafíos (`tpi-engine-challenge`)
obtenga la sección de Cursos directamente en su llamada habitual de elegibilidad (`RoadmapEligibilityResponse`),
evitando tener que consultar un endpoint adicional de Roadmap por cada apertura de intento.

## Verificación sugerida

- Consulta de elegibilidad sobre un nodo perteneciente a una unidad anclada a Cursos:
  `GET /api/roadmap/courses/{courseId}/students/{studentId}/nodes/{nodeId}/eligibility`
  → 200 OK con `"course_section_id": "<UUID>"`.
- Consulta sobre un nodo en unidad manual de Roadmap:
  → 200 OK sin `"course_section_id"` o con `"course_section_id": null`.
