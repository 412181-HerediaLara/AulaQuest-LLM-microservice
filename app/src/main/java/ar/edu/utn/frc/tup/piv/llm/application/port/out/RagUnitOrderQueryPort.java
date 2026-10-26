package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.OptionalInt;
import java.util.UUID;

/** Puerto de consulta del orden de unidad de una sección (HU 11990).
 * Implementado por {@code MaterialSectionRepository} (ISP). */
public interface RagUnitOrderQueryPort {

  /** Mayor {@code unit_order} activo de la sección (HU 11990).
   * @param courseCohortId id de cohorte (partición obligatoria)
   * @param courseSectionId id de la sección del desafío
   * @return mayor orden encontrado, o vacío si no aplica */
  OptionalInt findUnitOrder(UUID courseCohortId, UUID courseSectionId);
}
