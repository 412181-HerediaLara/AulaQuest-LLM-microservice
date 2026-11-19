package ar.edu.utn.frc.tup.piv.llm.configuration;

import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Cómo se presenta el saldo de Créditos y si la economía real gobierna el uso.
 * @param balanceMode LEDGER (economía real) o COSMETIC (créditos que solo
 *     descuentan hasta 0, sin bloquear) */
@ConfigurationProperties("llm.credits")
public record CreditBalanceSettings(@DefaultValue("LEDGER") BalanceMode balanceMode) {

  /** Sin valor rige LEDGER, el comportamiento previo. */
  public CreditBalanceSettings {
    balanceMode = Objects.requireNonNullElse(balanceMode, BalanceMode.LEDGER);
  }

  /** @return si los créditos son cosméticos: nunca bloquean ni exigen la
   *     puerta económica */
  public boolean cosmetic() {
    return balanceMode == BalanceMode.COSMETIC;
  }

  /** Modo de saldo de la plataforma. */
  public enum BalanceMode {
    /** Ledger económico real: reservas, liquidaciones y bloqueo por saldo. */
    LEDGER,
    /** Saldo calculado al leer; descuenta hasta 0 y nunca bloquea. */
    COSMETIC
  }
}
