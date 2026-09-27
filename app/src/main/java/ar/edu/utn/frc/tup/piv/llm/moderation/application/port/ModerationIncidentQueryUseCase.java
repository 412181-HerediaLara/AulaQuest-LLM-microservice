package ar.edu.utn.frc.tup.piv.llm.moderation.application.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationIncidentSummary;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.PagedResult;

/** Caso de uso para consultar incidentes de moderación con paginación y preview
 * acotado (LLM-S12-H02 / T1). */
public interface ModerationIncidentQueryUseCase {

  /** @param courseId id de curso/cohorte por el que filtrar
   * @param status estado del incidente por el que filtrar
   * @param page número de página (base 0)
   * @param size tamaño de página
   * @return la página de resúmenes de incidentes que matchea el filtro */
  PagedResult<ModerationIncidentSummary> getIncidents(
      String courseId, String status, int page, int size);

  /** @param incidentId id del incidente a consultar
   * @return el detalle del incidente, si existe */
  java.util.Optional<ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationIncidentDetail>
      getIncidentById(java.util.UUID incidentId);
}
