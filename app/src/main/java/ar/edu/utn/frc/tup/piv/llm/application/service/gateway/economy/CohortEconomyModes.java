package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditEconomyModePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.CreditBalanceSettings;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Modo económico persistido de la cohorte y modo de saldo de la plataforma,
 * lo que el gateway necesita para decidir si una cohorte MANAGED despacha. */
@Component
public final class CohortEconomyModes {
  /** Modo TRACKING/MANAGED de la cohorte. */
  private final CreditEconomyModePort modes;
  /** Modo de saldo LEDGER/COSMETIC. */
  private final CreditBalanceSettings balance;

  /** @param modesParam modo persistido de la cohorte
   * @param balanceParam modo de saldo de la plataforma */
  public CohortEconomyModes(CreditEconomyModePort modesParam, CreditBalanceSettings balanceParam) {
    modes = modesParam;
    balance = balanceParam;
  }

  /** @param course cohorte
   * @return si la cohorte está en MANAGED */
  public boolean managed(UUID course) {
    return modes.managed(course);
  }

  /** @return si los créditos son cosméticos y nunca bloquean */
  public boolean cosmetic() {
    return balance.cosmetic();
  }
}
