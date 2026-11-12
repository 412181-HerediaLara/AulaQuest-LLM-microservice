package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** La cotización de CODE_AGENT usa su propia cadena y nunca la del Tutor. */
class ProviderCostQuotesCodeAgentTest {
  private final UUID course = UUID.randomUUID();
  private final UUID deployment = UUID.randomUUID();
  private final UUID credentialId = UUID.randomUUID();
  private final Map<String, String> config = Map.of("baseUrl", "https://synthetic.invalid");
  private final AiModelPricePort prices = mock(AiModelPricePort.class);
  private final FunctionModelAssignmentPort assignments = mock(FunctionModelAssignmentPort.class);
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final ModelCandidateChainPort chains = mock(ModelCandidateChainPort.class);
  private final CredentialEconomicAvailability availability = mock(CredentialEconomicAvailability.class);
  private ProviderCostQuotes quotes;

  @BeforeEach
  void fixture() {
    String source = "ai_model_price:" + UUID.randomUUID();
    var price = new PriceSnapshot(new BigDecimal("0.000001"), new BigDecimal("0.000002"), source, Instant.EPOCH);
    var binding = new IndividualBudgetSettings.PriceBinding(deployment, credentialId,
        ProviderCostQuotes.configurationFingerprint(config), source,
        new IndividualBudgetSettings.TokenLimits(1000, 512, IndividualBudgetSettings.TokenBound.BYTE_BPE));
    var settings = new IndividualBudgetSettings(IndividualBudgetSettings.Mode.ENFORCE, BigDecimal.ONE,
        BigDecimal.ZERO, new IndividualBudgetSettings.Activation(Instant.EPOCH, "synthetic-activation",
            Set.of(course)), List.of(binding));
    var credential = mock(ProviderCredentialPort.Credential.class);
    when(credentials.get(credentialId)).thenReturn(Optional.of(credential));
    when(credential.id()).thenReturn(credentialId);
    when(credential.providerKey()).thenReturn("openai-compatible");
    when(credential.scopeName()).thenReturn("USER");
    when(credential.configuration()).thenReturn(config);
    when(deployments.credentialOf(deployment)).thenReturn(Optional.of(credentialId));
    var summary = new ModelDeploymentSummary(deployment, "openai-compatible", "synthetic-model", "1", "ENABLED");
    when(deployments.byId(deployment)).thenReturn(Optional.of(summary));
    when(prices.findSnapshot(eq("openai-compatible"), eq("synthetic-model"), any())).thenReturn(Optional.of(price));
    when(chains.readLive(deployment)).thenReturn(new ModelCandidateChainPort.LiveCandidateState(
        true, "ENABLED", credentialId, "openai-compatible", "synthetic-model", true, "ACTIVE", "openai-compatible"));
    when(availability.permits(credentialId)).thenReturn(true);
    quotes = new ProviderCostQuotes(settings, prices, assignments, deployments, credentials,
        new EconomicCandidates(chains, availability, null));
  }

  private ModelCandidateChainPort.RuntimeChain chain(ModelFunction function, boolean enabled) {
    return new ModelCandidateChainPort.RuntimeChain(function, enabled, List.of(
        new ModelCandidateChainPort.ModelCandidate(0, deployments.byId(deployment).orElseThrow(), credentialId)));
  }

  @Test
  void anEnvelopeOfCodeAgentQuotesItsOwnPrincipal() {
    when(assignments.findConfiguration(ModelFunction.CODE_AGENT, course))
        .thenReturn(Optional.of(new FunctionModelConfiguration(deployment, true)));

    assertEquals(new BigDecimal("0.00000203"), quotes.envelope(course, List.of(ModelFunction.CODE_AGENT)));
  }

  @Test
  void withoutARowOrDisabledThereIsNoPriceEvenIfTheTutorHasOne() {
    when(assignments.findConfiguration(ModelFunction.TUTOR, course))
        .thenReturn(Optional.of(new FunctionModelConfiguration(deployment, true)));
    assertThrows(EconomicFailure.class, () -> quotes.envelope(course, List.of(ModelFunction.CODE_AGENT)));

    when(assignments.findConfiguration(ModelFunction.CODE_AGENT, course))
        .thenReturn(Optional.of(new FunctionModelConfiguration(deployment, false)));
    assertThrows(EconomicFailure.class, () -> quotes.envelope(course, List.of(ModelFunction.CODE_AGENT)));
  }

  @Test
  void multidomainWalksTheCodeAgentChainAndNeverTheTutorOne() {
    var codeAgentChain = chain(ModelFunction.CODE_AGENT, true);
    var tutorChain = chain(ModelFunction.TUTOR, true);
    when(chains.loadRuntime(ModelFunction.CODE_AGENT, course)).thenReturn(codeAgentChain);
    when(chains.loadRuntime(ModelFunction.TUTOR, course)).thenReturn(tutorChain);

    assertEquals(quotes.candidateMaximum(deployment),
        quotes.multidomainEnvelope(course, List.of(ModelFunction.CODE_AGENT)));
    verify(chains, never()).loadRuntime(ModelFunction.TUTOR, course);
  }

  @Test
  void multidomainRejectsADisabledOrMissingCodeAgentChain() {
    var disabled = chain(ModelFunction.CODE_AGENT, false);
    when(chains.loadRuntime(ModelFunction.CODE_AGENT, course)).thenReturn(disabled);
    assertThrows(EconomicFailure.class, () -> quotes.multidomainEnvelope(course, List.of(ModelFunction.CODE_AGENT)));

    when(chains.loadRuntime(ModelFunction.CODE_AGENT, course))
        .thenThrow(new FunctionModelNotAssignedException(ModelFunction.CODE_AGENT));
    assertThrows(FunctionModelNotAssignedException.class,
        () -> quotes.multidomainEnvelope(course, List.of(ModelFunction.CODE_AGENT)));
  }
}
