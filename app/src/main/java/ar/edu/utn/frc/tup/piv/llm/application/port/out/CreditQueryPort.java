package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery;

/** Lecturas MVCC sin efectos financieros, sobre fuentes canónicas existentes. */
public interface CreditQueryPort {
  /** @param account identidad autorizada
   * @param period período físico, no período del saldo
   * @return snapshot consistente */
  CreditReadModel.Summary summary(CreditReadModel.Account account, ConsumptionFilter period);

  /** @param query cuenta y parámetros ya autorizados
   * @return página consistente, sin snapshot persistente entre HTTP */
  CreditReadModel.History history(CreditHistoryQuery query);
}
