package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Activación explícita por cohorte. Ningún monto ni destino productivo se precarga.
 * @param mode modo gradual
 * @param initialAllocationUsd importe inicial aprobado al configurar
 * @param minimumAvailableUsd piso de nuevas reservas
 * @param activationCutoff corte prospectivo
 * @param activationReference evidencia de activación
 * @param cohorts cohortes habilitadas
 * @param prices bindings verificados de destino y tarifa */
@ConfigurationProperties("llm.gateway.economy.individual")
public record IndividualBudgetSettings(@DefaultValue("OFF") Mode mode, BigDecimal initialAllocationUsd,
    @DefaultValue("0") BigDecimal minimumAvailableUsd, Instant activationCutoff, String activationReference,
    Set<UUID> cohorts, List<PriceBinding> prices) {
  /** Rechaza configuración incompleta antes de admitir tráfico. */
  public IndividualBudgetSettings {
    mode = mode == null ? Mode.OFF : mode;
    minimumAvailableUsd = EconomicMoney.nonNegative(minimumAvailableUsd == null ? BigDecimal.ZERO : minimumAvailableUsd);
    cohorts = cohorts == null ? Set.of() : Set.copyOf(cohorts);
    prices = prices == null ? List.of() : List.copyOf(prices);
    if (initialAllocationUsd != null) {
      initialAllocationUsd = FundsAmount.parse(initialAllocationUsd.toPlainString());
    }
    if (mode == Mode.ENFORCE && (initialAllocationUsd == null || initialAllocationUsd.signum() <= 0
        || activationCutoff == null || activationReference == null || activationReference.isBlank()
        || cohorts.isEmpty() || prices.isEmpty())) {
      throw new IllegalArgumentException("ENFORCE requiere importe inicial, corte, referencia, cohortes y precios verificados");
    }
  }

  /** @param course cohorte
   * @return si está habilitada la nueva admisión monetaria */
  public boolean enforces(UUID course) {
    return mode == Mode.ENFORCE && cohorts.contains(course);
  }

  /** Etapas de despliegue, OFF por defecto. */
  public enum Mode {
    /** Comportamiento previo. */
    OFF,
    /** Observación sin crédito ni débitos nuevos. */
    OBSERVE,
    /** Reservas y liquidaciones autorizadas. */
    ENFORCE
  }

  /** @param deploymentId destino autorizado
   * @param credentialId credencial efectiva
   * @param configurationSha256 huella de configuración pública, sin secretos
   * @param priceSource referencia exacta del catálogo
   * @param maxInputTokens cota de entrada verificada
   * @param maxOutputTokens máximo que se enviará al proveedor
   * @param tokenBound cota certificada del tokenizer del destino */
  public record PriceBinding(UUID deploymentId, UUID credentialId, String configurationSha256, String priceSource,
      int maxInputTokens, int maxOutputTokens, String tokenBound) {
    /** Impide activar un precio genérico o límites ficticios. */
    public PriceBinding {
      if (deploymentId == null || credentialId == null || configurationSha256 == null
          || !configurationSha256.matches("[a-f0-9]{64}") || priceSource == null
          || !priceSource.matches("ai_model_price:[a-f0-9-]{36}") || maxInputTokens < 1 || maxOutputTokens < 0
          || !"BYTE_BPE".equals(tokenBound)) {
        throw new IllegalArgumentException("Binding económico de precio/destino inválido");
      }
    }
  }
}
