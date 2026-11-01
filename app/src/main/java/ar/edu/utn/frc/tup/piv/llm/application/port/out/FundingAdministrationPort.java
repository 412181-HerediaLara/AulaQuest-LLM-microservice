package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/** Authorized institutional contributions; not a legacy absolute-total command. */
public interface FundingAdministrationPort {
  /** @param contribution authorized absolute institutional contribution
   * @return durable command identity, stable on replay */
  UUID fixContribution(Contribution contribution);

  /** @param context authorized human command and economic evidence
   * @param amountUsd absolute institutional component
   * @param expectedVersion checkpoint version */
  record Contribution(FundingRequestPort.Context context, BigDecimal amountUsd, long expectedVersion) {
    /** Requires exact administrative precision and optimistic version. */
    public Contribution {
      Objects.requireNonNull(context, "context");
      amountUsd = FundsAmount.parse(Objects.requireNonNull(amountUsd, "amountUsd").toPlainString());
      if (expectedVersion <= 0) {
        throw new IllegalArgumentException("Positive economy version is required");
      }
    }
  }
}
