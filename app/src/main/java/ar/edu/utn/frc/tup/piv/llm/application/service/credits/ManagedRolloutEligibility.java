package ar.edu.utn.frc.tup.piv.llm.application.service.credits;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayEconomicSettings;
import ar.edu.utn.frc.tup.piv.llm.configuration.CreditBalanceSettings;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Si una cohorte puede pasar a MANAGED con la configuración vigente. */
@Component
public class ManagedRolloutEligibility {
  /** Protección de inferencia configurada (ENFORCE por cohorte). */
  private final IndividualBudgetSettings settings;
  /** Cobro y protección del gateway. */
  private final GatewayEconomicSettings gateway;
  /** Modo de saldo: con créditos cosméticos no hacen falta los escritores. */
  private final CreditBalanceSettings balance;
  /** Cohortes excluidas del rollout. */
  private final Set<UUID> excludedCohorts;

  /** @param settingsParam protección de inferencia configurada
   * @param gatewayParam cobro y protección del gateway
   * @param balanceParam modo de saldo LEDGER/COSMETIC
   * @param excludedParam cohortes excluidas del rollout */
  public ManagedRolloutEligibility(IndividualBudgetSettings settingsParam, GatewayEconomicSettings gatewayParam,
      CreditBalanceSettings balanceParam,
      @Value("${llm.credits.managed-activation.excluded-cohorts:}") Set<UUID> excludedParam) {
    settings = settingsParam;
    gateway = gatewayParam;
    balance = balanceParam;
    excludedCohorts = Set.copyOf(excludedParam);
  }

  /** Una cohorte excluida nunca es elegible. Con créditos cosméticos basta
   * con eso: ENFORCE y el cobro quedan apagados. Con LEDGER se exigen
   * ENFORCE, el cobro de TUTOR y la protección de saldo.
   * @param course cohorte
   * @return si la cohorte es elegible para MANAGED */
  public boolean eligible(UUID course) {
    if (excludedCohorts.contains(course)) {
      return false;
    }
    return balance.cosmetic()
        || settings.enforces(course) && gateway.enabled(ModelFunction.TUTOR) && gateway.protection();
  }
}
