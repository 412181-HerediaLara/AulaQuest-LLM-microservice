# Borrador de issue para Tema 02 — orden de las secciones al crear después de reordenar

> **Estado: BORRADOR, NO ABIERTA (2026-10-31).** Revisado contra `develop` de Cursos (`tpi-course`), leyendo el
> código; no se reprodujo contra el servicio. No bloquea el alcance por unidad del tutor. Ver la
> [nota de capacidad](../../03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md) §8.

---

## Contexto

`llm-service` va a leer `parent_section_id` y `order_index` de `GET /api/course/course-cohorts/{id}/sections`
para saber qué unidades vienen antes que otra. Para eso, entre secciones de primer nivel, `order_index` tiene
que respetar el orden del programa.

`CourseSectionService` lo numera de dos formas distintas:

- `reorder` numera de 0 a n-1 **todas** las secciones activas de la cohorte, sub-secciones incluidas.
- `create` calcula la posición **entre hermanos** y corre a los hermanos con `order_index >= posición`.

## Cómo se produce

1. Después de un `reorder`: unidad A = 0, su sub-sección = 1, unidad B = 2, unidad C = 3.
2. Se crea una unidad D sin `order_index`, para que quede última. Tiene 3 hermanos, así que su posición es 3.
3. C (3 >= 3) pasa a 4 y D queda en 3.

Resultado: A, B, **D, C**. La unidad nueva queda antes que C.

## Qué se pide

Que `create` conserve el orden entre hermanos aunque antes se haya hecho un `reorder`. Por ejemplo, ubicando la
sección nueva según el `order_index` del hermano que ocupa esa posición, en lugar de usar la posición como valor.

## Preguntas para Tema 02

- **P1.** ¿Es el comportamiento esperado, o coinciden en que es un defecto?
- **P2.** ¿`order_index` entre secciones de primer nivel es el orden que el alumno ve en el curso?

## Verificación sugerida

- Reordenar, crear una unidad sin `order_index` y listar: la unidad nueva queda última.
- Reordenar, crear una unidad con `order_index` = 1 y listar: queda segunda entre las unidades.
