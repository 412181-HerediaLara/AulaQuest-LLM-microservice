package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery;
import java.math.BigDecimal;
import java.util.Optional;

/** Lecturas MVCC sin efectos financieros, sobre fuentes canónicas existentes. */
public interface CreditQueryPort {
  /** @param account identidad autorizada
   * @param period período físico, no período del saldo
   * @return snapshot consistente */
  CreditReadModel.Summary summary(CreditReadModel.Account account, ConsumptionFilter period);

  /** @param account identidad autorizada
   * @return saldo disponible si el despliegue usa créditos cosméticos */
  Optional<BigDecimal> cosmeticAvailableUsd(CreditReadModel.Account account);

  /** @param query cuenta y parámetros ya autorizados
   * @return página consistente, sin snapshot persistente entre HTTP */
  CreditReadModel.History history(CreditHistoryQuery query);
}
