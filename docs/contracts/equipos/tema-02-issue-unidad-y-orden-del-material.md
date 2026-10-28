# Borrador de issue para Tema 02 — unidad y orden del material en `COURSE_MATERIAL_PUBLISHED`

> **Estado: BORRADOR, NO ABIERTA (2026-10-28).** Revisado contra `develop` de Cursos, Desafío práctico y
> Front del 2026-10-27. Aplica a la opción A (la unidad viaja en el evento), que es la implementada. Ver la
> [nota de capacidad](../../03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md) §8.

---

## Contexto

El tutor de `llm-service` puede usar solo el material de la unidad del desafío y de las anteriores,
para no adelantar contenidos. `course_section_id` ya llega en `COURSE_MATERIAL_PUBLISHED` y
`llm-service` lo guarda, pero no alcanza: una sección puede ser una sub-unidad, y el texto libre
`unit` no da un orden confiable.

La funcionalidad está **apagada** en `llm-service`. Sin los campos nuevos, el material se ve desde
todas las unidades, como hoy. Son campos **aditivos y opcionales**: un valor inválido se ignora y no
manda el evento a dead-letter.

Contrato: AsyncAPI de ingesta de material de `llm-service` **1.8.0**
(`docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml`).

## Qué se pide

1. **Dos campos opcionales nuevos** en el `payload` de `COURSE_MATERIAL_PUBLISHED`
   (`CourseEventPayloads.CourseMaterialPublished`, armado en los tres constructores de
   `CourseMaterialEvents`: archivo, link/video y repositorio):

| Campo | Tipo | Valor |
|---|---|---|
| `unit_section_id` | uuid | Sección de **primer nivel** (unidad) del material: la propia, o el ancestro sin `parentSection` si está en una sub-unidad. |
| `unit_order` | integer ≥ 0 | Posición de esa unidad entre las secciones **de primer nivel** activas de la cohorte (0 = primera). |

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

   **Por qué la posición y no `order_index` tal cual:** revisamos `CourseSectionService` y `order_index`
   significa cosas distintas según quién lo escribió. `create` lo calcula como posición **entre
   hermanos** (y corre a los que siguen), mientras que `reorder` numera de 0 a n-1 **todas** las
   secciones activas de la cohorte, sub-secciones incluidas. Si se mezclan, dos unidades pueden quedar
   con un orden que no es el del programa. A `llm-service` solo le importa que, entre unidades, el
   número respete el orden del programa. Si prefieren mandar `order_index`, alcanza con confirmar que
   entre secciones de primer nivel siempre lo respeta (ver P1).

2. **Mandar siempre `course_section_id`, también cuando es `null`.** Hoy el record tiene
   `@JsonInclude(NON_NULL)`, así que un material de la cohorte sale **sin** el campo. Para
   `llm-service`, un evento sin `course_section_id` significa «no cambia la ubicación»; uno con
   `"course_section_id": null` significa «material de la cohorte, sin unidad». Alcanza con excluir ese
   componente del `NON_NULL` (por ejemplo, `@JsonInclude(ALWAYS)` en ese campo).

3. **Republicar el material de la cohorte cuando cambia el orden de las unidades:**
   - al reordenar secciones (`CourseSectionService.reorder`);
   - al crear una sección de primer nivel en el medio, porque `create` corre el `order_index` de las
     que siguen.

   Hoy una sección no puede cambiar de padre (`update` solo toca título, descripción y visibilidad) y
   un material no se mueve de sección. Si alguna vez se agrega eso, también hay que republicar.
   Cada publicación con `course_section_id` es la ubicación completa: `llm-service` reemplaza
   sección, unidad y orden juntos.

4. **Republicar una vez el material ya publicado**, con los campos nuevos. Ya tienen antecedentes del
   mismo tipo: `CourseMembershipReplayController` (re-publica membresías y se puede repetir) y
   `GithubLinkRepairJob` (re-publica con dry-run). Al 2026-10-25, en producción había 27 materiales
   activos en 9 cohortes: 16 sin sección conocida y ninguno con unidad.

## Preguntas para Tema 02

- **P1.** ¿Prefieren calcular la posición entre unidades de primer nivel o mandar `order_index`?
  Si es `order_index`, ¿pueden asegurar que entre unidades siempre sigue el orden del programa,
  después de mezclar `create` y `reorder`?
- **P2.** `delete` da de baja la sección y sus descendientes, pero deja las actividades. ¿El material
  de una sección dada de baja se sigue mostrando al alumno? Si no, ¿pueden anunciar
  `COURSE_MATERIAL_RETIRED` para que el tutor deje de usarlo?
- **P3.** ¿La republicación inicial la hacen con un endpoint de replay, como el de membresías, o al
  próximo cambio de cada material?

## Verificación sugerida

- Material en una sub-unidad → el evento trae `course_section_id` de la sub-unidad, y
  `unit_section_id` / `unit_order` de su unidad de primer nivel.
- Material en la raíz de la cohorte → el evento trae `"course_section_id": null` y no trae los otros dos.
- Reordenar unidades → se republica el material de la cohorte con el `unit_order` nuevo.
