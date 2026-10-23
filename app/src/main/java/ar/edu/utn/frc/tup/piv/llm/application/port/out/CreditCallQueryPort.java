package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditCallQuery;

/** Hechos físicos persistidos, no el buffer en memoria del Gateway. */
public interface CreditCallQueryPort {
  /** @param query filtros administrativos ya autorizados
   * @return página sin secretos ni multiplicación por revisiones */
  CreditReadModel.Calls calls(CreditCallQuery query);
}
