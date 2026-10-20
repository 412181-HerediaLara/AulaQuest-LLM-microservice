package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Target;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.CredentialAttribution;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Reserva con precios y cotas explícitos; nunca usa el fallback legacy. */
@Component
public final class ProviderCostQuotes {
  /** Unidad del catálogo. */
  private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
  /** Una revisión autorizada por deployment. */
  private static final int EXPECTED_BINDINGS = 1;
  /** Bindings de activación, vacíos por defecto. */
  private final IndividualBudgetSettings settings;
  /** Catálogo vigente, con origen inmutable. */
  private final AiModelPricePort prices;
  /** Asignación administrativa efectiva. */
  private final FunctionModelAssignmentPort assignments;
  /** Modelos reales. */
  private final ModelDeploymentPort deployments;
  /** Configuración pública de la credencial, sin leer Vault. */
  private final ProviderCredentialPort credentials;

  /** @param settingsParam bindings
   * @param pricesParam catálogo
   * @param assignmentsParam selección administrativa
   * @param deploymentsParam modelos
   * @param credentialsParam configuración pública */
  public ProviderCostQuotes(IndividualBudgetSettings settingsParam, AiModelPricePort pricesParam,
      FunctionModelAssignmentPort assignmentsParam, ModelDeploymentPort deploymentsParam, ProviderCredentialPort credentialsParam) {
    settings = settingsParam;
    prices = pricesParam;
    assignments = assignmentsParam;
    deployments = deploymentsParam;
    credentials = credentialsParam;
  }

  /** @param course cohorte
   * @param stages llamadas del flujo habilitado, incluidas funciones repetidas
   * @return sobre sustentado para sus principales */
  public BigDecimal envelope(UUID course, List<ModelFunction> stages) {
    BigDecimal total = BigDecimal.ZERO;
    for (ModelFunction function : stages) {
      total = total.add(stageMaximum(course, function));
    }
    return EconomicMoney.nonNegative(total);
  }

  private BigDecimal stageMaximum(UUID course, ModelFunction function) {
    var config = assignments.findConfiguration(function, course).filter(value -> value.enabled())
        .orElseThrow(ProviderCostQuotes::unpriced);
    var model = deployments.byId(config.modelDeploymentId()).orElseThrow(ProviderCostQuotes::unpriced);
    var binding = binding(model.id());
    var price = prices.findSnapshot(model.provider(), model.modelId(), Instant.now()).orElseThrow(ProviderCostQuotes::unpriced);
    var target = new Target(model.provider(), model.modelId(), model.id(), new CredentialAttribution(binding.credentialId(),
        credentials.get(binding.credentialId()).orElseThrow(ProviderCostQuotes::unpriced).scopeName()));
    verify(target, price);
    return maximum(binding, price);
  }

  /** @param target destino ya resuelto por el Gateway
   * @param price precio aplicado
   * @param bounds cotas reales del payload
   * @return reserva específica */
  public BigDecimal quote(Target target, PriceSnapshot price, DispatchBounds bounds) {
    var binding = verify(target, price);
    if (bounds == null || bounds.inputUpperBound() > binding.maxInputTokens()
        || bounds.outputMaximum() > binding.maxOutputTokens()
        || !binding.configurationSha256().equals(bounds.configurationSha256())) {
      throw unpriced();
    }
    return maximum(binding, price);
  }

  private IndividualBudgetSettings.PriceBinding verify(Target target, PriceSnapshot price) {
    var binding = binding(target.deploymentId());
    var credential = credentials.get(binding.credentialId()).orElseThrow(ProviderCostQuotes::unpriced);
    UUID deployedCredential = deployments.credentialOf(target.deploymentId()).orElseThrow(ProviderCostQuotes::unpriced);
    if (price == null || !"openai-compatible".equals(target.provider())
        || !binding.priceSource().equals(price.source()) || target.credential() == null
        || !binding.credentialId().equals(target.credential().id()) || !binding.credentialId().equals(deployedCredential)
        || !target.provider().equals(credential.providerKey())
        || !binding.configurationSha256().equals(configurationFingerprint(credential.configuration()))) {
      throw unpriced();
    }
    return binding;
  }

  private IndividualBudgetSettings.PriceBinding binding(UUID deployment) {
    var matches = settings.prices().stream().filter(value -> value.deploymentId().equals(deployment)).toList();
    if (matches.size() != EXPECTED_BINDINGS) {
      throw unpriced();
    }
    return matches.getFirst();
  }

  private static BigDecimal maximum(IndividualBudgetSettings.PriceBinding binding, PriceSnapshot price) {
    return price.inputPerThousandUsd().multiply(BigDecimal.valueOf(binding.maxInputTokens()))
        .add(price.outputPerThousandUsd().multiply(BigDecimal.valueOf(binding.maxOutputTokens())))
        .divide(THOUSAND, EconomicMoney.SCALE, RoundingMode.CEILING);
  }

  /** @param configuration configuración pública canónica
   * @return huella sin concatenaciones ambiguas ni secretos */
  public static String configurationFingerprint(Map<String, String> configuration) {
    if (configuration == null || configuration.keySet().stream().anyMatch(Objects::isNull)) {
      throw unpriced();
    }
    var canonical = new StringBuilder();
    new TreeMap<>(configuration).forEach((key, value) -> canonical.append(key.length()).append(':').append(key)
        .append(value == null ? "-1:" : value.length() + ":" + value));
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 requerido por Java", impossible);
    }
  }

  private static EconomicFailure unpriced() {
    return new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION);
  }

  /** @param inputUpperBound cota técnica de entrada, no estimación de costo
   * @param outputMaximum límite enviado al proveedor
   * @param configurationSha256 configuración realmente materializada */
  public record DispatchBounds(long inputUpperBound, int outputMaximum, String configurationSha256) {
    /** Exige cotas válidas antes de autorizar dinero. */
    public DispatchBounds {
      if (inputUpperBound < 0 || outputMaximum < 0 || configurationSha256 == null) {
        throw new IllegalArgumentException("Cota de despacho inválida");
      }
    }
  }
}
