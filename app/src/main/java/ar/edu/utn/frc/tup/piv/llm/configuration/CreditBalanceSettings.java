package ar.edu.utn.frc.tup.piv.llm.configuration;

import java.time.Instant;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

/** Cómo se presenta el saldo de Créditos y si la economía real gobierna el uso.
 * @param balanceMode LEDGER (economía real) o COSMETIC (créditos que solo
 *     descuentan hasta 0, sin bloquear)
 * @param projection saldo cosmético ({@code llm.credits.cosmetic.*}) */
@ConfigurationProperties("llm.credits")
public record CreditBalanceSettings(@DefaultValue("LEDGER") BalanceMode balanceMode,
    @Name("cosmetic") Cosmetic projection) {

  /** Sin valor rige LEDGER, el comportamiento previo, y sin fecha de corte. */
  @ConstructorBinding
  public CreditBalanceSettings {
    balanceMode = Objects.requireNonNullElse(balanceMode, BalanceMode.LEDGER);
    projection = Objects.requireNonNullElse(projection, new Cosmetic(null));
  }

  /** @param balanceModeParam modo de saldo, sin fecha de corte */
  public CreditBalanceSettings(BalanceMode balanceModeParam) {
    this(balanceModeParam, null);
  }

  /** @return si los créditos son cosméticos: nunca bloquean ni exigen la
   *     puerta económica */
  public boolean cosmetic() {
    return balanceMode == BalanceMode.COSMETIC;
  }

  /** @return desde cuándo descuentan los usos; EPOCH si no hay corte */
  public Instant usageSince() {
    return Objects.requireNonNullElse(projection.usageSince(), Instant.EPOCH);
  }

  /** Modo de saldo de la plataforma. */
  public enum BalanceMode {
    /** Ledger económico real: reservas, liquidaciones y bloqueo por saldo. */
    LEDGER,
    /** Saldo calculado al leer; descuenta hasta 0 y nunca bloquea. */
    COSMETIC
  }

  /** @param usageSince fecha de corte ISO-8601: los usos anteriores no
   *     descuentan; nula, cuentan todos */
  public record Cosmetic(Instant usageSince) { }
}
