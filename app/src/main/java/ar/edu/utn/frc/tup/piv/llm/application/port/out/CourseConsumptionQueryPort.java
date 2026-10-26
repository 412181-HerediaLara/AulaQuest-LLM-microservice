package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.PeriodConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.StudentUsage;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseConsumptionQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseStudentUsageQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import java.util.List;

/** Consultas del mismo ai_call_log, siempre filtradas por cohorte antes de agregar. */
public interface CourseConsumptionQueryPort {
  /** @param query alcance obligatorio
   * @return consumo por protocolo, independiente de scope/dueño de credencial */
  List<ProviderConsumption> byProvider(CourseConsumptionQuery query);

  /** @param query alcance obligatorio
   * @return dominios del período */
  List<DomainConsumption> byDomain(CourseConsumptionQuery query);

  /** @param query alcance obligatorio
   * @param granularity período de agrupación
   * @return períodos con hechos físicos */
  List<PeriodConsumption> timeseries(CourseConsumptionQuery query, Granularity granularity);

  /** Lo gastado con keys personales de docentes, aparte: no es consumo de la
   * plataforma ni cuenta contra el presupuesto del curso (decisión del 2026-10-21).
   * @param query alcance
   * @return totales agregados, sin keys ni docentes */
  ConsumptionTotals personalKeys(CourseConsumptionQuery query);

  /** Uso del tutor por alumno con la plataforma, sin keys personales.
   * @param query cohorte, período y página
   * @return hasta {@code size + 1} alumnos, del último uso al más antiguo; la fila
   *     extra solo indica que hay otra página */
  List<StudentUsage> students(CourseStudentUsageQuery query);

  /** Cuántos alumnos distintos tienen uso del tutor en el período, con el mismo
   * alcance que {@link #students}.
   * @param query cohorte y período; la página no se usa
   * @return total de alumnos, para que el front calcule las páginas */
  long studentCount(CourseStudentUsageQuery query);
}
