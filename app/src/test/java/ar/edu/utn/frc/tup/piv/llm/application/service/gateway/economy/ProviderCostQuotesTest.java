package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.CredentialAttribution;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Target;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProviderCostQuotesTest {
  private final UUID course = UUID.randomUUID();
  private final UUID deployment = UUID.randomUUID();
  private final UUID credentialId = UUID.randomUUID();
  private final String source = "ai_model_price:" + UUID.randomUUID();
  private final Map<String, String> config = Map.of("baseUrl", "https://synthetic.invalid");
  private final String hash = ProviderCostQuotes.configurationFingerprint(config);
  private final AiModelPricePort prices = mock(AiModelPricePort.class);
  private final FunctionModelAssignmentPort assignments = mock(FunctionModelAssignmentPort.class);
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final ProviderCredentialPort.Credential credential = mock(ProviderCredentialPort.Credential.class);
  private final PriceSnapshot price = new PriceSnapshot(new BigDecimal("0.000001"), new BigDecimal("0.000002"), source, Instant.EPOCH);
  private ProviderCostQuotes quotes;
  private IndividualBudgetSettings settings;
  private Target target;

  @BeforeEach
  void fixture() {
    var binding = new IndividualBudgetSettings.PriceBinding(
        deployment,
        credentialId,
        hash,
        source,
        new IndividualBudgetSettings.TokenLimits(1000, 512, IndividualBudgetSettings.TokenBound.BYTE_BPE));
    settings = new IndividualBudgetSettings(
        IndividualBudgetSettings.Mode.ENFORCE,
        BigDecimal.ONE,
        BigDecimal.ZERO,
        new IndividualBudgetSettings.Activation(Instant.EPOCH, "synthetic-activation", Set.of(course)),
        List.of(binding));
    quotes = new ProviderCostQuotes(settings, prices, assignments, deployments, credentials);
    target = new Target("openai-compatible", "synthetic-model", deployment, new CredentialAttribution(credentialId, "USER"));
    when(credentials.get(credentialId)).thenReturn(Optional.of(credential));
    when(credential.id()).thenReturn(credentialId);
    when(credential.providerKey()).thenReturn("openai-compatible");
    when(credential.scopeName()).thenReturn("USER");
    when(credential.configuration()).thenReturn(config);
    when(deployments.credentialOf(deployment)).thenReturn(Optional.of(credentialId));
    when(deployments.byId(deployment)).thenReturn(Optional.of(
        new ModelDeploymentSummary(deployment, "openai-compatible", "synthetic-model", "1", "ENABLED")));
    when(assignments.findConfiguration(ModelFunction.TUTOR, course))
        .thenReturn(Optional.of(new FunctionModelConfiguration(deployment, true)));
    when(prices.findSnapshot(eq("openai-compatible"), eq("synthetic-model"), any())).thenReturn(Optional.of(price));
  }

  @Test
  void multidomainOnlyQuotesConfiguredLivePricedAndEconomicallyAvailableCandidates() {
    var chains = mock(ModelCandidateChainPort.class);
    var availability = mock(CredentialEconomicAvailability.class);
    var candidate = new ModelCandidateChainPort.ModelCandidate(0, deployments.byId(deployment).orElseThrow(), credentialId);
    when(chains.loadRuntime(ModelFunction.TUTOR, course))
        .thenReturn(new ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, true, List.of(candidate)));
    when(chains.readLive(deployment)).thenReturn(new ModelCandidateChainPort.LiveCandidateState(
        true, "ENABLED", credentialId, "openai-compatible", "synthetic-model", true, "ACTIVE", "openai-compatible"));
    quotes = new ProviderCostQuotes(settings, prices, assignments, deployments, credentials, new EconomicCandidates(chains, availability, null));
    assertThrows(EconomicFailure.class, () -> quotes.multidomainEnvelope(course, List.of(ModelFunction.TUTOR)));
    when(availability.permits(credentialId)).thenReturn(true);
    assertTrue(quotes.eligible(deployment));
    assertEquals(quotes.envelope(course, List.of(ModelFunction.TUTOR)), quotes.multidomainEnvelope(course, List.of(ModelFunction.TUTOR)));
    assertThrows(EconomicFailure.class,
        () -> quotes.multidomainEnvelope(course, List.of(ModelFunction.TUTOR), BigDecimal.ZERO));
    when(prices.findSnapshot(any(), any(), any())).thenReturn(Optional.empty());
    assertFalse(quotes.eligible(deployment));
    assertThrows(EconomicFailure.class, () -> quotes.multidomainEnvelope(course, List.of(ModelFunction.TUTOR)));
  }

  @Test
  void quoteRoundsReservationUpWithoutLosingTinyCosts() {
    var bounds = new ProviderCostQuotes.DispatchBounds(900, 512, hash);
    assertEquals(new BigDecimal("0.00000203"), quotes.quote(target, price, bounds).maximumUsd());
    assertFalse(quotes.quote(target, price, bounds).requiresReportedUsage());
    assertEquals(new BigDecimal("0.00000406"), quotes.envelope(course, List.of(ModelFunction.TUTOR, ModelFunction.TUTOR)));
  }

  @Test
  void onlyTheInstalledLocalEngineCanExcludeAnEmbeddingFromTheEnvelope() {
    var providers = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort.class);
    quotes = new ProviderCostQuotes(settings, prices, assignments, deployments, credentials,
        new EconomicCandidates(null, null, providers));
    when(assignments.findConfiguration(ModelFunction.EMBEDDING, course))
        .thenReturn(Optional.of(new FunctionModelConfiguration(deployment, true)));
    when(deployments.byId(deployment)).thenReturn(Optional.of(
        new ModelDeploymentSummary(deployment, "onnx-local", "loaded-model", "1", "ENABLED")));
    when(credential.providerKey()).thenReturn("onnx-local");
    when(prices.findSnapshot(any(), any(), any())).thenReturn(Optional.empty());
    assertThrows(EconomicFailure.class, () -> quotes.envelope(course, List.of(ModelFunction.EMBEDDING)));
    when(providers.isNonBillableLocalModel("onnx-local", "loaded-model")).thenReturn(true);
    assertEquals(new BigDecimal("0.00000000"), quotes.envelope(course, List.of(ModelFunction.EMBEDDING)));
    var local = new Target("onnx-local", "loaded-model", deployment, new CredentialAttribution(credentialId, "GLOBAL"));
    assertTrue(quotes.nonBillableLocal(local));
    assertFalse(quotes.nonBillableLocal(new Target("onnx-local", "another-model", deployment, local.credential())));
    assertFalse(quotes.nonBillableLocal(new Target("onnx-local", "loaded-model", deployment,
        new CredentialAttribution(UUID.randomUUID(), "GLOBAL"))));
    when(credential.providerKey()).thenReturn("openai-compatible");
    assertFalse(quotes.nonBillableLocal(local));
    assertThrows(EconomicFailure.class, () -> quotes.envelope(course, List.of(ModelFunction.EMBEDDING)));
  }

  @Test
  void absentFallbackWrongDestinationAndChangedConfigurationNeverAuthorize() {
    assertThrows(EconomicFailure.class, () -> quotes.quote(target, null, new ProviderCostQuotes.DispatchBounds(1, 1, hash)));
    var fallback = new PriceSnapshot(BigDecimal.ONE, BigDecimal.ONE, "provider-fallback", Instant.EPOCH);
    assertThrows(EconomicFailure.class, () -> quotes.quote(target, fallback, new ProviderCostQuotes.DispatchBounds(1, 1, hash)));
    assertThrows(EconomicFailure.class, () -> quotes.quote(target, price, new ProviderCostQuotes.DispatchBounds(1, 1, "b".repeat(64))));
    when(credential.configuration()).thenReturn(Map.of("baseUrl", "https://another.invalid"));
    assertThrows(EconomicFailure.class, () -> quotes.quote(target, price, new ProviderCostQuotes.DispatchBounds(1, 1, hash)));
  }

  @Test
  void actualPayloadMustFitTheCertifiedBounds() {
    assertEquals(new BigDecimal("0.00000203"),
        quotes.quote(target, price, new ProviderCostQuotes.DispatchBounds(1000, 512, hash)).maximumUsd());
    assertThrows(EconomicFailure.class, () -> quotes.quote(target, price, null));
    assertThrows(EconomicFailure.class, () -> quotes.quote(target, price, new ProviderCostQuotes.DispatchBounds(1001, 1, hash)));
    assertThrows(EconomicFailure.class, () -> quotes.quote(target, price, new ProviderCostQuotes.DispatchBounds(1, 513, hash)));
    assertThrows(EconomicFailure.class,
        () -> quotes.quote(target, price, new ProviderCostQuotes.DispatchBounds(Long.MAX_VALUE, 512, hash)));
    when(prices.findSnapshot(any(), any(), any())).thenReturn(Optional.empty());
    assertThrows(EconomicFailure.class, () -> quotes.envelope(course, List.of(ModelFunction.TUTOR)));
  }

  @Test
  void invalidLimitsAndPricesCannotBecomeAnEconomicConfiguration() {
    assertThrows(IllegalArgumentException.class,
        () -> new IndividualBudgetSettings.TokenLimits(0, 512, IndividualBudgetSettings.TokenBound.BYTE_BPE));
    assertThrows(IllegalArgumentException.class,
        () -> new IndividualBudgetSettings.TokenLimits(1000, -1, IndividualBudgetSettings.TokenBound.BYTE_BPE));
    assertThrows(IllegalArgumentException.class, () -> new IndividualBudgetSettings.TokenLimits(1000, 512, null));
    assertThrows(IllegalArgumentException.class, () -> IndividualBudgetSettings.TokenBound.valueOf("cl100k_base"));
    assertEquals(IndividualBudgetSettings.TokenBound.MODEL_CONTEXT,
        new IndividualBudgetSettings.TokenLimits(131072, 512, IndividualBudgetSettings.TokenBound.MODEL_CONTEXT).tokenBound());
    assertThrows(IllegalArgumentException.class,
        () -> new PriceSnapshot(new BigDecimal("-0.000001"), BigDecimal.ZERO, source, Instant.EPOCH));
    assertThrows(IllegalArgumentException.class,
        () -> new PriceSnapshot(new BigDecimal("0.0000001"), BigDecimal.ZERO, source, Instant.EPOCH));
  }

  @Test
  void fingerprintIsOrderIndependentButNotAmbiguousConcatenation() {
    assertEquals(ProviderCostQuotes.configurationFingerprint(Map.of("a", "b", "c", "d")),
        ProviderCostQuotes.configurationFingerprint(Map.of("c", "d", "a", "b")));
    assertNotEquals(ProviderCostQuotes.configurationFingerprint(Map.of("a", "bc")),
        ProviderCostQuotes.configurationFingerprint(Map.of("ab", "c")));
  }

  @Test
  void groqContextQuotesBothExactModelsAtTheFullContextLimit() {
    for (String model : List.of("openai/gpt-oss-120b", "openai/gpt-oss-20b")) {
      String groqHash = useGroq(model, "https://api.groq.com/openai/v1", 131072, 512);
      BigDecimal maximum = new BigDecimal("0.00013210");
      assertEquals(maximum, quotes.candidateMaximum(deployment));
      assertEquals(maximum, quotes.envelope(course, List.of(ModelFunction.TUTOR)));
      assertEquals(maximum, quotes.quote(target, price, chatBounds("hi", 512, groqHash)).maximumUsd());
      assertEquals(maximum, quotes.quote(target, price, chatBounds("¡Hola, 世界 🌍!", 512, groqHash)).maximumUsd());
      assertTrue(quotes.quote(target, price, chatBounds("hi", 512, groqHash)).requiresReportedUsage());
      assertThrows(EconomicFailure.class, () -> quotes.quote(target, price, chatBounds("hi", 513, groqHash)));
    }
  }

  @Test
  void groqContextRequiresTheLiteralOfficialBaseUrl() {
    for (String url : List.of("http://api.groq.com/openai/v1", "https://api.groq.com:443/openai/v1",
        "https://api.groq.com/openai/v1/", "https://api.groq.com/openai/v1?x=1",
        "https://api.groq.com/openai/v1#fragment", "https://user@api.groq.com/openai/v1",
        "https://api.groq.com.evil.invalid/openai/v1", "https://openrouter.ai/api/v1")) {
      String groqHash = useGroq("openai/gpt-oss-120b", url, 131072, 512);
      assertThrows(EconomicFailure.class, () -> quotes.candidateMaximum(deployment), url);
      assertThrows(EconomicFailure.class, () -> quotes.envelope(course, List.of(ModelFunction.TUTOR)), url);
      assertThrows(EconomicFailure.class, () -> quotes.quote(target, price, chatBounds("hi", 512, groqHash)), url);
    }
  }

  @Test
  void groqContextRejectsOtherModelsLimitsBindingsAndPriceSources() {
    String groqHash = useGroq("openai/gpt-oss-safeguard-20b", "https://api.groq.com/openai/v1", 131072, 512);
    assertThrows(EconomicFailure.class, () -> quotes.quote(target, price, chatBounds("hi", 512, groqHash)));
    useGroq("openai/gpt-oss-120b", "https://api.groq.com/openai/v1", 131071, 512);
    assertThrows(EconomicFailure.class, () -> quotes.candidateMaximum(deployment));
    useGroq("openai/gpt-oss-120b", "https://api.groq.com/openai/v1", 131073, 512);
    assertThrows(EconomicFailure.class, () -> quotes.candidateMaximum(deployment));
    String validHash = useGroq("openai/gpt-oss-120b", "https://api.groq.com/openai/v1", 131072, 512);
    assertThrows(EconomicFailure.class, () -> quotes.quote(target, price, chatBounds("hi", 512, "b".repeat(64))));
    assertThrows(EconomicFailure.class, () -> quotes.quote(target,
        new PriceSnapshot(price.inputPerThousandUsd(), price.outputPerThousandUsd(), "wrong-source", Instant.EPOCH),
        chatBounds("hi", 512, validHash)));
    when(deployments.credentialOf(deployment)).thenReturn(Optional.of(UUID.randomUUID()));
    assertThrows(EconomicFailure.class, () -> quotes.quote(target, price, chatBounds("hi", 512, validHash)));
    when(deployments.credentialOf(deployment)).thenReturn(Optional.of(credentialId));
    when(deployments.byId(deployment)).thenReturn(Optional.of(
        new ModelDeploymentSummary(deployment, "openai-compatible", "different-model", "1", "ENABLED")));
    assertThrows(EconomicFailure.class, () -> quotes.quote(target, price, chatBounds("hi", 512, validHash)));
  }

  private String useGroq(String model, String url, int maxInput, int maxOutput) {
    var groqConfig = Map.of("baseUrl", url);
    String groqHash = ProviderCostQuotes.configurationFingerprint(groqConfig);
    var binding = new IndividualBudgetSettings.PriceBinding(deployment, credentialId, groqHash, source,
        new IndividualBudgetSettings.TokenLimits(maxInput, maxOutput, IndividualBudgetSettings.TokenBound.MODEL_CONTEXT));
    settings = new IndividualBudgetSettings(IndividualBudgetSettings.Mode.ENFORCE, BigDecimal.ONE, BigDecimal.ZERO,
        new IndividualBudgetSettings.Activation(Instant.EPOCH, "synthetic-activation", Set.of(course)), List.of(binding));
    quotes = new ProviderCostQuotes(settings, prices, assignments, deployments, credentials);
    target = new Target("openai-compatible", model, deployment, new CredentialAttribution(credentialId, "USER"));
    when(credential.configuration()).thenReturn(groqConfig);
    when(deployments.byId(deployment)).thenReturn(Optional.of(
        new ModelDeploymentSummary(deployment, "openai-compatible", model, "1", "ENABLED")));
    when(prices.findSnapshot(eq("openai-compatible"), eq(model), any())).thenReturn(Optional.of(price));
    return groqHash;
  }

  private static ProviderCostQuotes.DispatchBounds chatBounds(String prompt, int output, String fingerprint) {
    return new ProviderCostQuotes.DispatchBounds(prompt.getBytes(StandardCharsets.UTF_8).length + 128L,
        output, fingerprint);
  }
}
