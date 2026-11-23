package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.IndividualBudgetInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

/** Each assistance level runs on its own model function, with and without an individual budget. */
class AssistantStepFunctionTest {
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final VerificationIdempotencyPort idempotency = mock(VerificationIdempotencyPort.class);
  private final AssistantRegistryPort registry = mock(AssistantRegistryPort.class);
  private final TutorIntentClassifier classifier = mock(TutorIntentClassifier.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final IndividualBudgetInvocation individual = mock(IndividualBudgetInvocation.class);
  private final UUID student = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("practical-challenge-service", student, "req", "trace", false);

  @BeforeEach
  void setUp() {
    when(idempotency.replay(anyString(), any(), any(), anyString())).thenReturn(Optional.empty());
    when(registry.turnFor(any(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(UUID.randomUUID());
    when(registry.continuesOpenTurn(any())).thenReturn(true);
    when(organizations.organizationId()).thenReturn(Optional.of(UUID.randomUUID()));
    when(classifier.isEnabled()).thenReturn(false);
    when(models.invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult("ok", "fake", "model", 1, 1));
  }

  private AssistantStepService service(IndividualBudgetInvocation budget) {
    return service(budget, Duration.ofSeconds(30));
  }

  private AssistantStepService service(IndividualBudgetInvocation budget, Duration stepTimeout) {
    var settings = new AssistantSettings();
    settings.setStepTimeoutMs(stepTimeout.toMillis());
    settings.setMaxBlockLines(10);
    settings.setMaxContextChars(2000);
    settings.setMaxRequestChars(100_000);
    settings.setMaxMessages(20);
    settings.setMaxToolCalls(2);
    settings.setMaxOutputTokens(1024);
    return new AssistantStepService(models,
        new AssistantStepService.Ports(registry, idempotency, new ObjectMapper()),
        new AssistantStepService.Gates(classifier, budget, new AssistantInFlight()), settings, organizations);
  }

  private AssistantStepService.Command command(Assistance level) {
    return new AssistantStepService.Command(UUID.randomUUID(), level, List.of(ChatMessage.user("hola")), List.of(), null,
        new AssistantStepService.AttemptContext(UUID.randomUUID(), student, UUID.randomUUID(), "PRACTICE", "java"),
        "es");
  }

  @SuppressWarnings("unchecked")
  @ParameterizedTest
  @EnumSource(Assistance.class)
  void theIndividualBudgetStageAndTheLogicalRequestCarryTheLevelFunction(Assistance level) {
    when(individual.enforces(any())).thenReturn(true);
    when(individual.invoke(any(), any(), any(), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(3)).get());

    service(individual).step(command(level), actor);

    var request = ArgumentCaptor.forClass(LogicalInvocationRequest.class);
    var stages = ArgumentCaptor.forClass(List.class);
    verify(individual).invoke(request.capture(), any(), stages.capture(), any());
    assertThat(request.getValue().function()).isEqualTo(level.modelFunction());
    assertThat(stages.getValue()).containsExactly(level.modelFunction());
    verify(models).invokeAssistant(eq(level.modelFunction()), any(), any(), any(), nullable(CallerIdentity.class));
  }

  @ParameterizedTest
  @EnumSource(Assistance.class)
  void withoutAnIndividualBudgetTheModelIsInvokedWithTheLevelFunction(Assistance level) {
    service(null).step(command(level), actor);

    verify(models).invokeAssistant(eq(level.modelFunction()), any(), any(), any(), nullable(CallerIdentity.class));
    assertThat(Assistance.SOCRATIC_TUTOR.modelFunction()).isEqualTo(ModelFunction.TUTOR);
  }

  @Test
  void aCodeAgentWithoutAModelFailsAsUnavailableNotAsAQuotaError() {
    when(models.invokeAssistant(eq(ModelFunction.CODE_AGENT), any(), any(), any(), nullable(CallerIdentity.class)))
        .thenThrow(new FunctionModelNotAssignedException(ModelFunction.CODE_AGENT));

    assertThatThrownBy(() -> service(null).step(command(Assistance.ASSISTED), actor))
        .isInstanceOf(CodedException.class)
        .satisfies(failure -> assertThat(((CodedException) failure).code()).isEqualTo(CatalogCodes.SERVICE_UNAVAILABLE));
  }

  private static ProviderException leakedMarkup() {
    return new ProviderException("TOOL_CALL_MARKUP_UNPARSED", "unreadable", null,
        ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
  }

  @Test
  void aToolCallLeakedAsUnreadableTextIsRetriedOnceInsteadOfSurfacingText() {
    when(models.invokeAssistant(eq(ModelFunction.CODE_AGENT), any(), any(), any(), nullable(CallerIdentity.class)))
        .thenThrow(new IllegalStateException("gateway", leakedMarkup()))
        .thenReturn(new ModelInvocationResult("fixed", "fake", "model", 1, 1));

    var result = service(null).step(command(Assistance.AGENT), actor);

    assertThat(result).isNotNull();
    verify(models, org.mockito.Mockito.times(2))
        .invokeAssistant(eq(ModelFunction.CODE_AGENT), any(), any(), any(), nullable(CallerIdentity.class));
  }

  @Test
  void aSecondLeakedToolCallFailsTheStepAsUnavailable() {
    when(models.invokeAssistant(eq(ModelFunction.CODE_AGENT), any(), any(), any(), nullable(CallerIdentity.class)))
        .thenThrow(leakedMarkup());

    assertThatThrownBy(() -> service(null).step(command(Assistance.AGENT), actor))
        .isInstanceOf(CodedException.class)
        .satisfies(failure -> assertThat(((CodedException) failure).code()).isEqualTo(CatalogCodes.SERVICE_UNAVAILABLE));
    verify(models, org.mockito.Mockito.times(2))
        .invokeAssistant(eq(ModelFunction.CODE_AGENT), any(), any(), any(), nullable(CallerIdentity.class));
  }

  @Test
  void otherProviderFailuresAreNotRetriedByTheStep() {
    when(models.invokeAssistant(eq(ModelFunction.CODE_AGENT), any(), any(), any(), nullable(CallerIdentity.class)))
        .thenThrow(new ProviderException("PROVIDER_INVOCATION_FAILED", "boom"));

    assertThatThrownBy(() -> service(null).step(command(Assistance.AGENT), actor))
        .isInstanceOf(CodedException.class);
    verify(models).invokeAssistant(eq(ModelFunction.CODE_AGENT), any(), any(), any(), nullable(CallerIdentity.class));
  }

  @Test
  void theRetryGetsWhatIsLeftOfTheStepTimeoutNotAFreshOne() {
    var timeouts = ArgumentCaptor.forClass(Duration.class);
    when(models.invokeAssistant(eq(ModelFunction.CODE_AGENT), any(), timeouts.capture(), any(),
        nullable(CallerIdentity.class)))
        .thenAnswer(call -> {
          Thread.sleep(300);
          throw leakedMarkup();
        })
        .thenReturn(new ModelInvocationResult("fixed", "fake", "model", 1, 1));

    service(null).step(command(Assistance.AGENT), actor);

    assertThat(timeouts.getAllValues()).hasSize(2);
    assertThat(timeouts.getAllValues().get(0)).isEqualTo(Duration.ofSeconds(30));
    assertThat(timeouts.getAllValues().get(1)).isLessThanOrEqualTo(Duration.ofMillis(29_700))
        .isGreaterThan(Duration.ofSeconds(28));
  }

  @Test
  void withTooLittleOfTheStepTimeoutLeftTheLeakedMarkupIsNotRetried() {
    when(models.invokeAssistant(eq(ModelFunction.CODE_AGENT), any(), any(), any(), nullable(CallerIdentity.class)))
        .thenAnswer(call -> {
          Thread.sleep(700);
          throw leakedMarkup();
        });

    assertThatThrownBy(() -> service(null, Duration.ofMillis(2_500)).step(command(Assistance.AGENT), actor))
        .isInstanceOf(CodedException.class)
        .satisfies(failure -> assertThat(((CodedException) failure).code()).isEqualTo(CatalogCodes.SERVICE_UNAVAILABLE));
    verify(models).invokeAssistant(eq(ModelFunction.CODE_AGENT), any(), any(), any(), nullable(CallerIdentity.class));
  }
}
