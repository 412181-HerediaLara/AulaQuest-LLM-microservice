package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.PeriodConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderConsumption;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseConsumptionQuery;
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
}
