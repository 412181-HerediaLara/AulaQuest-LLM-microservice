package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Target;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.CredentialAttribution;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability;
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
import org.springframework.beans.factory.annotation.Autowired;

/** Reserva con precios y cotas explícitos; nunca usa el fallback legacy. */
@Component
public final class ProviderCostQuotes {
  /** Unidad del catálogo. */
  private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
  /** Una revisión autorizada por deployment. */
  private static final int EXPECTED_BINDINGS = 1;
  /** Ventana total publicada para los dos modelos GPT-OSS admitidos por Groq. */
  private static final int GROQ_GPT_OSS_CONTEXT = 131072;
  /** Base de cotización por ventana de contexto del modelo. */
  private static final String MODEL_CONTEXT = "MODEL_CONTEXT";
  /** Única base oficial que respalda la cota por contexto. */
  private static final String GROQ_BASE_URL = "https://api.groq.com/openai/v1";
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
  /** Cadena administrativa, sin búsqueda global de modelos. */
  private final ModelCandidateChainPort chains;
  /** Disponibilidad compartida. */
  private final CredentialEconomicAvailability availability;
  /** Motor instalado: una cadena textual onnx-local no acredita gratuidad. */
  private final ProviderAvailabilityPort providers;

  /** @param settingsParam bindings
   * @param pricesParam catálogo
   * @param assignmentsParam selección administrativa
   * @param deploymentsParam modelos
   * @param credentialsParam configuración pública */
  public ProviderCostQuotes(IndividualBudgetSettings settingsParam, AiModelPricePort pricesParam,
      FunctionModelAssignmentPort assignmentsParam, ModelDeploymentPort deploymentsParam, ProviderCredentialPort credentialsParam) {
    this(settingsParam, pricesParam, assignmentsParam, deploymentsParam, credentialsParam, new EconomicCandidates(null, null, null));
  }

  /** @param settingsParam bindings
   * @param pricesParam precios
   * @param assignmentsParam asignaciones
   * @param deploymentsParam destinos
   * @param credentialsParam credenciales
   * @param candidates candidatos y disponibilidad */
  @Autowired
  public ProviderCostQuotes(IndividualBudgetSettings settingsParam, AiModelPricePort pricesParam,
      FunctionModelAssignmentPort assignmentsParam, ModelDeploymentPort deploymentsParam, ProviderCredentialPort credentialsParam,
      EconomicCandidates candidates) {
    settings = settingsParam;
    prices = pricesParam;
    assignments = assignmentsParam;
    deployments = deploymentsParam;
    credentials = credentialsParam;
    chains = candidates.chains();
    availability = candidates.availability();
    providers = candidates.providers();
  }

  /** @param course cohorte
   * @param stages etapas; solo TUTOR dispone del selector de respaldo M1
   * @return cotización de las primeras alternativas técnicamente utilizables */
  public BigDecimal multidomainEnvelope(UUID course, List<ModelFunction> stages) {
    return multidomainEnvelope(course, stages, null);
  }

  /** @param course cohorte
   * @param stages etapas
   * @param spendable snapshot previo; begin vuelve a validar atómicamente
   * @return sobre de alternativas asequibles en su prioridad administrativa */
  public BigDecimal multidomainEnvelope(UUID course, List<ModelFunction> stages, BigDecimal spendable) {
    if (chains == null) {
      return envelope(course, stages);
    }
    BigDecimal total = BigDecimal.ZERO;
    for (ModelFunction function : stages) {
      if (function != ModelFunction.TUTOR) {
        total = total.add(stageMaximum(course, function));
        requireAffordable(total, spendable);
        continue;
      }
      BigDecimal remaining = spendable == null ? null : spendable.subtract(total);
      total = total.add(selectMaximum(course, function, remaining));
    }
    return EconomicMoney.nonNegative(total);
  }

  private BigDecimal selectMaximum(UUID course, ModelFunction function, BigDecimal remaining) {
    var chain = chains.loadRuntime(function, course);
    if (!chain.enabled()) {
      throw unpriced();
    }
    var candidates = chain.candidates().stream().filter(this::quoteableCandidate).toList();
    if (candidates.isEmpty()) {
      throw unpriced();
    }
    return candidates.stream().map(candidate -> candidateMaximum(candidate.deployment().id()))
        .filter(maximum -> remaining == null || maximum.compareTo(remaining) <= 0).findFirst()
        .orElseThrow(() -> new EconomicFailure(EconomicFailure.Reason.INSUFFICIENT_BALANCE));
  }

  private boolean quoteableCandidate(ModelCandidateChainPort.ModelCandidate candidate) {
    var live = chains.readLive(candidate.deployment().id());
    return candidate.credentialId() != null && live.deploymentExists() && "ENABLED".equals(live.deploymentState())
        && live.credentialExists() && "ACTIVE".equals(live.credentialState())
        && candidate.credentialId().equals(live.credentialId())
        && (availability == null || availability.permits(candidate.credentialId())) && eligible(candidate.deployment().id());
  }

  private static void requireAffordable(BigDecimal amount, BigDecimal spendable) {
    if (spendable != null && amount.compareTo(spendable) > 0) {
      throw new EconomicFailure(EconomicFailure.Reason.INSUFFICIENT_BALANCE);
    }
  }

  /** @param deployment destino real
   * @return si tiene precio y binding verificables, sin usar fallback */
  public boolean eligible(UUID deployment) {
    try {
      candidateMaximum(deployment);
      return true;
    } catch (EconomicFailure unpriced) {
      return false;
    }
  }

  /** @param deployment destino verificado
   * @return máximo sustentado para el filtro previo de candidatos */
  public BigDecimal candidateMaximum(UUID deployment) {
    var model = deployments.byId(deployment).orElseThrow(ProviderCostQuotes::unpriced);
    var binding = binding(model.id());
    var credential = credentials.get(binding.credentialId()).orElseThrow(ProviderCostQuotes::unpriced);
    var price = prices.findSnapshot(model.provider(), model.modelId(), Instant.now()).orElseThrow(ProviderCostQuotes::unpriced);
    verify(new Target(model.provider(), model.modelId(), model.id(),
        new CredentialAttribution(credential.id(), credential.scopeName())), price);
    return maximum(binding, price);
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
    if (function == ModelFunction.EMBEDDING && localModel(model.id())) {
      return EconomicMoney.nonNegative(BigDecimal.ZERO);
    }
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

  /** Solo después de quote: el modo exige uso reportado para liberar la reserva.
   * @param target destino cotizado
   * @return si el binding usa la ventana del modelo */
  boolean modelContextBound(Target target) {
    return MODEL_CONTEXT.equals(binding(target.deploymentId()).tokenBound());
  }

  /** Revalida destino y credencial; no relaja la tarifa de un proveedor externo.
   * @param target destino resuelto antes de entrar al adaptador
   * @return cómputo local acreditado */
  public boolean nonBillableLocal(Target target) {
    return target.credential() != null && localModel(target.deploymentId())
        && deployments.byId(target.deploymentId()).filter(model -> model.provider().equals(target.provider())
            && model.modelId().equals(target.model())).isPresent()
        && deployments.credentialOf(target.deploymentId()).filter(target.credential().id()::equals).isPresent();
  }

  private boolean localModel(UUID deployment) {
    var model = deployments.byId(deployment).orElseThrow(ProviderCostQuotes::unpriced);
    return providers != null && "onnx-local".equals(model.provider())
        && providers.isNonBillableLocalModel(model.provider(), model.modelId())
        && deployments.credentialOf(deployment).flatMap(credentials::get)
            .filter(credential -> model.provider().equals(credential.providerKey())).isPresent();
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
    if (MODEL_CONTEXT.equals(binding.tokenBound())) {
      var model = deployments.byId(target.deploymentId()).orElseThrow(ProviderCostQuotes::unpriced);
      if (!GROQ_BASE_URL.equals(credential.configuration().get("baseUrl"))
          || !target.provider().equals(model.provider()) || !target.model().equals(model.modelId())
          || !("openai/gpt-oss-120b".equals(target.model()) || "openai/gpt-oss-20b".equals(target.model()))
          || binding.maxInputTokens() != GROQ_GPT_OSS_CONTEXT) {
        throw unpriced();
      }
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
