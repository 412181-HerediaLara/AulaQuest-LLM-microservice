# Borrador de issue para Tema 03 — sección de Cursos del nodo al crear el intento práctico

> **Estado: BORRADOR, NO ABIERTA (2026-10-28).** Revisado contra `develop` de Cursos, Desafío práctico y
> Front del 2026-10-27. Hace falta con cualquiera de las dos opciones; el repo del Motor no se revisó. Ver la
> [nota de capacidad](../../03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md) §8.

---

## Contexto

El tutor de `llm-service` puede usar solo el material de la unidad del desafío y de las anteriores.
Para eso necesita la **sección de Cursos** donde está el nodo del desafío. El roadmap abre el intento
con `POST /engine-challenge/challenges/{id}/intentos` (`courseId`, `nodeId`, `attemptType`), y el
Motor crea el intento en Desafío práctico (`AttemptCreateRequest`). Ninguno de los dos pasos lleva
hoy la sección.

La sección de Roadmap del nodo tiene `courseSectionId` cuando refleja una sección de Cursos
(sincronizada desde General). Las secciones propias del roadmap no lo tienen.

La funcionalidad está **apagada** en `llm-service`. Sin el dato, el tutor busca en todo el curso como hoy.

## Qué se pide

1. Al abrir el intento, resolver desde el `nodeId` la sección del Roadmap y su `courseSectionId`.
   El Motor ya consulta a Roadmap por el gate del nodo, así que el dato podría salir de esa misma
   respuesta.
2. Mandarlo a Desafío práctico como `course_section_id` (uuid, opcional) en `AttemptCreateRequest`
   (pedido en paralelo a Tema 04).
3. Si la sección del nodo no refleja una de Cursos, o no se puede resolver, se omite el campo y el
   intento se crea igual.

## Preguntas

- **P1.** ¿La respuesta del gate de Roadmap ya trae la sección del nodo, o hay que pedirle a Roadmap
  que la agregue?
- **P2.** ¿Los intentos teóricos también tienen tutor? Si es así, aplica lo mismo.
