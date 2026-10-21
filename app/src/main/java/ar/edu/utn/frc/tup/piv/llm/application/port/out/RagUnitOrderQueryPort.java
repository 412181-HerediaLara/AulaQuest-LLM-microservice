package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.OptionalInt;
import java.util.UUID;

/** Puerto de consulta del orden de unidad de una sección (HU 11990).
 * Lo implementa {@code RagDocumentRepository}, que ya concentra el acceso
 * a {@code llm.rag_material_documents}. Separado de {@link RagMaterialDocumentPort}
 * para respetar el principio de segregación de interfaces (ISP): la ingesta no
 * necesita este lookup y el tutor no necesita las operaciones de ingesta. */
public interface RagUnitOrderQueryPort {

  /** Devuelve el mayor {@code unit_order} entre los vínculos activos de la cohorte cuya
   * {@code course_section_id} propia o {@code unit_section_id} coincide con
   * {@code courseSectionId} y cuyo {@code unit_order} no es nulo.
   *
   * <p>Se usa el mayor (no el menor) porque representa la unidad más permisiva disponible
   * cuando una sección aparece en vínculos con distintos órdenes (Clarification 2026-10-21).
   *
   * <p>Devuelve vacío si no hay ningún vínculo activo que satisfaga la condición, o si
   * alguno de los argumentos es {@code null}.
   *
   * @param courseCohortId identificador de la cohorte (clave de partición obligatoria)
   * @param courseSectionId identificador de la sección del desafío cuyo orden se resuelve
   * @return el mayor {@code unit_order} encontrado, o {@link OptionalInt#empty()} si no hay
   *     vínculos activos con esa sección en la cohorte, o si un argumento es {@code null} */
  OptionalInt findUnitOrder(UUID courseCohortId, UUID courseSectionId);
}
