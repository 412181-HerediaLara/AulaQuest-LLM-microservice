package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CourseCreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditRosterQuery;
import java.util.List;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.PlatformCreditQuery;

/** Proyecciones de la misma contabilidad, nunca otra autoridad presupuestaria. */
public interface CourseCreditQueryPort {
  /** @param query cohorte autorizada
   * @return importes agregados antes de convertir */
  CourseCreditReadModel summary(CourseCreditQuery query);

  /** @param query período de toda la plataforma
   * @return importes de todas las cohortes juntas, sin cohorte */
  CourseCreditReadModel.Platform platformSummary(PlatformCreditQuery query);

  /** @param query cohorte y alumno autorizados
   * @return detalle individual */
  CourseCreditReadModel.Student student(CourseCreditQuery query);

  /** @param query cohorte autorizada y página
   * @return candidatos con hechos locales, no padrón de Courses */
  CourseCreditReadModel.Students students(CourseCreditQuery query);

  /** @param query cohorte y período autorizados
   * @param page orden y paginación
   * @param members padrón filtrado y ordenado por nombre
   * @return página de alumnos, incluídos los que todavía no tienen registro */
  CourseCreditReadModel.RosterPage rosterPage(
      CourseCreditQuery query, CourseCreditRosterQuery page, List<CourseCreditReadModel.RosterMember> members);

  /** @param query cuenta opcional e historial
   * @return asientos o reservas, no cargos reconstruidos desde tokens */
  CourseCreditReadModel.History history(CourseCreditQuery query);
}
