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
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.Name;

/** @param mode etapa de activación
 * @param initialAllocationUsd importe inicial explícito
 * @param minimumAvailableUsd piso de admisión
 * @param activation corte y cohortes
 * @param prices bindings verificados, sin secretos */
@ConfigurationProperties("llm.gateway.economy.individual")
public record IndividualBudgetSettings(@DefaultValue("OFF") Mode mode, BigDecimal initialAllocationUsd,
    @DefaultValue("0") BigDecimal minimumAvailableUsd, Activation activation, List<PriceBinding> prices) {
  /** Máximo representable por la asignación NUMERIC(12,4). */
  private static final BigDecimal ALLOCATION_LIMIT = new BigDecimal("99999999.9999");

  /** Rechaza configuración incompleta antes de admitir tráfico. */
  public IndividualBudgetSettings {
    mode = mode == null ? Mode.OFF : mode;
    minimumAvailableUsd = EconomicMoney.nonNegative(minimumAvailableUsd == null ? BigDecimal.ZERO : minimumAvailableUsd);
    if (minimumAvailableUsd.compareTo(ALLOCATION_LIMIT) > 0) {
      throw new IllegalArgumentException("El mínimo debe caber en la asignación individual existente");
    }
    activation = activation == null ? new Activation(null, null, null) : activation;
    prices = prices == null ? List.of() : List.copyOf(prices);
    if (initialAllocationUsd != null) {
      initialAllocationUsd = FundsAmount.parse(initialAllocationUsd.toPlainString());
    }
    if (mode == Mode.ENFORCE && (initialAllocationUsd == null || initialAllocationUsd.signum() <= 0
        || activation.cutoff() == null || activation.reference() == null || activation.reference().isBlank()
        || activation.cohorts().isEmpty() || prices.isEmpty())) {
      throw new IllegalArgumentException("ENFORCE requiere importe inicial, corte, referencia, cohortes y precios verificados");
    }
  }

  /** @param course cohorte
   * @return si está habilitada la nueva admisión monetaria */
  public boolean enforces(UUID course) {
    return mode == Mode.ENFORCE && activation.cohorts().contains(course);
  }

  /** @return corte prospectivo */
  public Instant activationCutoff() {
    return activation.cutoff();
  }

  /** @return evidencia de activación */
  public String activationReference() {
    return activation.reference();
  }

  /** @return cohortes habilitadas */
  public Set<UUID> cohorts() {
    return activation.cohorts();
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

  /** Configuración anidada inmutable del corte y de sus cohortes. */
  public static final class Activation {
    /** Corte prospectivo. */
    private final Instant configuredCutoff;
    /** Evidencia de activación. */
    private final String evidenceReference;
    /** Selección defensiva de cohortes. */
    private final Set<UUID> selectedCohorts;

    /** @param cutoffParam corte prospectivo
     * @param referenceParam evidencia
     * @param cohortsParam selección, vacía por defecto */
    @ConstructorBinding
    public Activation(@Name("cutoff") Instant cutoffParam, @Name("reference") String referenceParam,
        @Name("cohorts") Set<UUID> cohortsParam) {
      configuredCutoff = cutoffParam;
      evidenceReference = referenceParam;
      selectedCohorts = cohortsParam == null ? Set.of() : Set.copyOf(cohortsParam);
    }

    /** @return corte prospectivo */
    public Instant cutoff() {
      return configuredCutoff;
    }

    /** @return evidencia de activación */
    public String reference() {
      return evidenceReference;
    }

    /** @return selección inmutable de cohortes */
    public Set<UUID> cohorts() {
      return selectedCohorts;
    }
  }

  /** @param deploymentId destino
   * @param credentialId credencial efectiva
   * @param configurationSha256 huella de configuración pública
   * @param priceSource referencia exacta del catálogo
   * @param limits cotas certificadas */
  public record PriceBinding(UUID deploymentId, UUID credentialId, String configurationSha256, String priceSource,
      TokenLimits limits) {
    /** No admite precios genéricos ni destinos ambiguos. */
    public PriceBinding {
      if (deploymentId == null || credentialId == null || configurationSha256 == null
          || !configurationSha256.matches("[a-f0-9]{64}") || priceSource == null
          || !priceSource.matches("ai_model_price:[a-f0-9-]{36}") || limits == null) {
        throw new IllegalArgumentException("Binding económico de precio/destino inválido");
      }
    }
    /** @return cota de entrada */
    public int maxInputTokens() {
      return limits.maxInputTokens();
    }
    /** @return máximo de salida enviado al proveedor */
    public int maxOutputTokens() {
      return limits.maxOutputTokens();
    }
    /** @return base certificada de la cota */
    public TokenBound tokenBound() {
      return limits.tokenBound();
    }
  }

  /** Fundamento admitido para la cota financiera de tokens. */
  public enum TokenBound {
    /** Cota previa basada en bytes para los bindings existentes. */
    BYTE_BPE,
    /** Ventana total publicada del modelo para Groq GPT-OSS. */
    MODEL_CONTEXT
  }

  /** @param maxInputTokens cota certificada de entrada
   * @param maxOutputTokens máximo de salida
   * @param tokenBound base verificada de la cota */
  public record TokenLimits(int maxInputTokens, int maxOutputTokens, TokenBound tokenBound) {
    /** No confunde estimación por caracteres y cota de tokens. */
    public TokenLimits {
      if (maxInputTokens < 1 || maxOutputTokens < 0 || tokenBound == null) {
        throw new IllegalArgumentException("Cotas de precio/destino inválidas");
      }
    }
  }
}
