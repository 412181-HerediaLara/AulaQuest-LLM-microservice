# Borrador de issue para Tema 02 — unidad y orden del material en `COURSE_MATERIAL_PUBLISHED`

> **Estado: BORRADOR, NO ABIERTA (2026-10-25).** Solo aplica si se mantiene la **opción A** (la unidad
> viaja en el evento). Con la opción B (llm-service la deriva de `/sections`) este pedido se reemplaza
> por el de [Tema 01](tema-01-issue-scopes-secciones-para-el-tutor.md) y Cursos no cambia nada. Se
> decide cuando `feature/tutor-rag-unit-scope` esté en `develop` (ver
> [nota de capacidad](../../03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md) §8).

---

## Contexto

El tutor de `llm-service` va a usar solo el material de la unidad del desafío y de las anteriores
(HU 11990). `course_section_id` ya llega en `COURSE_MATERIAL_PUBLISHED` y se guarda (V180), pero no
alcanza: una sección puede ser una sub-unidad, y el texto libre `unit` no da un orden confiable.

La funcionalidad está **apagada**. Sin los campos nuevos, el material se ve desde todas las unidades,
como hoy. Son campos **aditivos y opcionales**: un valor inválido se ignora, no manda el evento a
dead-letter.

## Qué se pide

1. Agregar dos campos opcionales al `payload` de `COURSE_MATERIAL_PUBLISHED` (contrato de ingesta de
   material **v1.8.0**):

| Campo | Tipo | Valor |
|---|---|---|
| `unit_section_id` | uuid | Sección de **primer nivel** (unidad) del material: la propia, o el ancestro sin `parent_section_id` si está en una sub-unidad. |
| `unit_order` | integer ≥ 0 | `order_index` de esa sección de primer nivel. |

```json
{
  "material_id": "…",
  "course_cohort_id": "…",
  "course_section_id": "b1e2c3d4-0005-4a00-8000-000000000005",
  "unit_section_id": "b1e2c3d4-0006-4a00-8000-000000000006",
  "unit_order": 2,
  "…": "resto del payload sin cambios"
}
```

   Si el material cuelga directo de la cohorte (sin sección), se omiten los dos.

2. **Republicar el material afectado** cuando:
   - se reordenan las unidades (cambia `order_index` de una sección de primer nivel);
   - una sección cambia de padre (se mueve a otra unidad);
   - un material se mueve de sección.

   Cada publicación con `course_section_id` es la ubicación completa: `llm-service` reemplaza
   sección, unidad y orden juntos, y la unidad que no viene se borra. Si el material pasa a la raíz
   del curso, alcanza con publicarlo con `course_section_id: null` y sin los otros dos.

3. **Republicar una vez el material ya publicado**, con los campos. Hoy en producción hay 27
   materiales activos en 9 cohortes: 16 sin sección conocida y ninguno con unidad.

## Preguntas para Tema 02

- **P1.** ¿`order_index` de las secciones de primer nivel es único y estable dentro de la cohorte, o
  puede repetirse?
- **P2.** ¿Pueden republicar en bloque al reordenar, o preferirían que `llm-service` lea el orden por
  `/sections` (opción B)?
- **P3.** ¿Cómo prefieren hacer la republicación inicial: un comando de una vez o al próximo cambio de
  cada material?
