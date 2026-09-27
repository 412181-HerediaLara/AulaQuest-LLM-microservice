package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationIncident;
import java.util.Optional;
import java.util.UUID;

/** Puerto de persistencia en el dominio para consulta y registro de incidentes
 * de moderación. */
public interface ModerationIncidentRepositoryPort {

  /** @param id id del incidente
   * @return el incidente, si existe */
  Optional<ModerationIncident> findById(UUID id);

  /** @param incident incidente a persistir
   * @return el incidente persistido */
  ModerationIncident save(ModerationIncident incident);

  /** @param courseId id de curso/cohorte por el que filtrar
   * @param status estado del incidente por el que filtrar
   * @param offset cantidad de resultados a saltear (paginación)
   * @param limit cantidad máxima de resultados a devolver
   * @return la página de incidentes que matchea el filtro */
  java.util.List<ModerationIncident> findByCourseIdAndStatus(
      String courseId, String status, int offset, int limit);

  /** @param courseId id de curso/cohorte por el que filtrar
   * @param status estado del incidente por el que filtrar
   * @return la cantidad total de incidentes que matchea el filtro */
  long countByCourseIdAndStatus(String courseId, String status);
}
