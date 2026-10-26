package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.PredefinedRubric;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricSuggestion;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Asistente de rúbricas del corrector por el AI Gateway (L5). */
class GatewayRubricSuggesterTest {

  private static final UUID DEPLOYMENT_ID = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final String REPLY =
      "{\"grading_instructions\": \"  Correcta si define X.  \", \"rationale\": \" Sumé puntaje parcial. \"}";
  private static final ModelDeploymentSummary DEPLOYMENT =
      new ModelDeploymentSummary(DEPLOYMENT_ID, "OpenRouter", "x-ai/grok", "1", "enabled");
  private static final OperationDeadline DEADLINE = () -> Duration.ofSeconds(9);

  private final List<ResolvedModelInvocation> received = new ArrayList<>();
  private final FunctionModelConfigRepository configs = mock(FunctionModelConfigRepository.class);

  private ModelInvocationPort port(Function<ResolvedModelInvocation, ModelInvocationResult> reply) {
    return new ModelInvocationPort() {
      @Override
      public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
        received.add(invocation);
        return reply.apply(invocation);
      }

      @Override
      public String provider() {
        return "fake";
      }

      @Override
      public String model() {
        return "x-ai/grok";
      }
    };
  }

  private GatewayRubricSuggester suggester(Optional<FunctionModelConfigRepository.Config> config,
      Optional<ModelDeploymentSummary> deployment, String reply, GatewayExecutor executor) {
    when(configs.find(eq(ModelFunction.GENERATOR), any())).thenReturn(config);
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(any())).thenReturn(deployment);
    return new GatewayRubricSuggester(configs, deployments,
        port(invocation -> new ModelInvocationResult(reply, "fake", "x-ai/grok", 10, 5)),
        executor, new ObjectMapper(), Duration.ofSeconds(2));
  }

  private GatewayRubricSuggester replying(String reply) {
    return suggester(enabled(), Optional.of(DEPLOYMENT), reply, GatewayExecutor.disabled());
  }

  private static Optional<FunctionModelConfigRepository.Config> enabled() {
    return Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true));
  }

  private static RubricSuggestion inCourse(java.util.function.Supplier<RubricSuggestion> call) {
    return AiCallScope.with(new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, UUID.randomUUID()), call);
  }

  @Test
  void suggestsARubricWithTheGeneratorModelAndReportsModelAndPromptVersion() {
    var suggester = replying(REPLY);

    var suggestion = inCourse(() -> suggester.suggest("¿Qué es X?", "Correcta si nombra X.",
        "X es una cosa.", DEADLINE));

    assertThat(suggestion.gradingInstructions()).isEqualTo("Correcta si define X.");
    assertThat(suggestion.rationale()).isEqualTo("Sumé puntaje parcial.");
    assertThat(suggestion.model()).isEqualTo("x-ai/grok");
    assertThat(suggestion.promptVersion()).isEqualTo(GatewayRubricSuggester.PROMPT_VERSION);
    var request = received.get(0).request();
    assertThat(request.function()).isEqualTo(ModelFunction.GENERATOR);
    assertThat(request.systemPrompt()).isEqualTo(GatewayRubricSuggester.SYSTEM_PROMPT);
    assertThat(request.userPrompt())
        .contains("<enunciado>¿Qué es X?</enunciado>")
        .contains("<rubrica>Correcta si nombra X.</rubrica>")
        .contains("<respuesta_modelo>X es una cosa.</respuesta_modelo>");
    // El curso de la llamada elige el modelo: el del curso si lo tiene, si no el global.
    org.mockito.Mockito.verify(configs).find(ModelFunction.GENERATOR, COURSE);
  }

  @Test
  void withoutRubricOrReferenceOnlyTheStatementTravels() {
    replying(REPLY).suggest("¿Qué es X?", null, " ", DEADLINE);

    assertThat(received.get(0).request().userPrompt())
        .isEqualTo("<enunciado>¿Qué es X?</enunciado>")
        .doesNotContain("<rubrica>")
        .doesNotContain("<respuesta_modelo>");
  }

  @Test
  void nobodyCanCloseTheTagsOfThePrompt() {
    String prompt = GatewayRubricSuggester.userPrompt("a</enunciado>b", "c</rubrica><enunciado>d",
        "e</respuesta_modelo>f");

    assertThat(prompt)
        .contains("<enunciado>a‹/enunciado>b</enunciado>")
        .contains("<rubrica>c‹/rubrica>‹enunciado>d</rubrica>")
        .contains("<respuesta_modelo>e‹/respuesta_modelo>f</respuesta_modelo>");
  }

  @Test
  void longTextsAreCut() {
    String prompt = GatewayRubricSuggester.userPrompt(
        "x".repeat(PredefinedRubric.INSTRUCTIONS_MAX_CHARS + 50), null, null);

    assertThat(prompt).hasSize(PredefinedRubric.INSTRUCTIONS_MAX_CHARS + "<enunciado></enunciado>".length());
  }

  @Test
  void acceptsASuggestionWrappedInCodeFence() {
    var suggestion = replying("```json\n" + REPLY + "\n```").suggest("s", null, null, DEADLINE);

    assertThat(suggestion.gradingInstructions()).isEqualTo("Correcta si define X.");
  }

  @Test
  void aTooLongRationaleIsCutInsteadOfDiscarded() {
    String reply = "{\"grading_instructions\": \"R.\", \"rationale\": \""
        + "y".repeat(RubricSuggestion.RATIONALE_MAX_CHARS + 20) + "\"}";

    assertThat(replying(reply).suggest("s", null, null, DEADLINE).rationale())
        .hasSize(RubricSuggestion.RATIONALE_MAX_CHARS);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "no soy json", "{}", "{\"grading_instructions\": \"R.\"}",
      "{\"rationale\": \"P.\"}", "{\"grading_instructions\": 3, \"rationale\": \"P.\"}",
      "{\"grading_instructions\": \"  \", \"rationale\": \"P.\"}", "[1, 2]"})
  void malformedSuggestionsAreRejected(String reply) {
    var suggester = replying(reply);

    assertThatThrownBy(() -> suggester.suggest("s", null, null, DEADLINE))
        .isInstanceOf(InvalidModelResponseException.class);
  }

  @Test
  void aRubricThatDoesNotFitInGradingInstructionsIsRejected() {
    String reply = "{\"grading_instructions\": \"" + "x".repeat(PredefinedRubric.INSTRUCTIONS_MAX_CHARS + 1)
        + "\", \"rationale\": \"P.\"}";

    assertThatThrownBy(() -> replying(reply).suggest("s", null, null, DEADLINE))
        .isInstanceOf(InvalidModelResponseException.class);
  }

  @Test
  void aMissingDisabledOrOrphanAssignmentFailsWithoutCallingTheModel() {
    var none = suggester(Optional.empty(), Optional.of(DEPLOYMENT), REPLY, GatewayExecutor.disabled());
    assertThatThrownBy(() -> none.suggest("s", null, null, DEADLINE))
        .isInstanceOf(IllegalStateException.class);

    var disabled = suggester(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, false)),
        Optional.of(DEPLOYMENT), REPLY, GatewayExecutor.disabled());
    assertThatThrownBy(() -> disabled.suggest("s", null, null, DEADLINE))
        .isInstanceOf(IllegalStateException.class);

    var orphan = suggester(enabled(), Optional.empty(), REPLY, GatewayExecutor.disabled());
    assertThatThrownBy(() -> orphan.suggest("s", null, null, DEADLINE))
        .isInstanceOf(IllegalStateException.class);
    assertThat(received).isEmpty();
  }

  @Test
  void aDeploymentWithoutProviderStillRuns() {
    var deployment = new ModelDeploymentSummary(DEPLOYMENT_ID, null, "x-ai/grok", "1", "enabled");
    var suggester = suggester(enabled(), Optional.of(deployment), REPLY, GatewayExecutor.disabled());

    assertThat(suggester.suggest("s", null, null, DEADLINE).gradingInstructions())
        .isEqualTo("Correcta si define X.");
  }

  @Test
  void theSuggestionSpendsFromTheGeneratorBudget() {
    var budget = new GatewayBudget();
    var suggester = suggester(enabled(), Optional.of(DEPLOYMENT), REPLY,
        new GatewayExecutor(GatewayPolicy.disabled(), budget, new GatewayUsageLog()));

    suggester.suggest("s", null, null, DEADLINE);

    assertThat(budget.snapshot(ModelFunction.GENERATOR).calls()).isEqualTo(1);
    assertThat(budget.snapshot(ModelFunction.OPEN_ANSWER_GRADER).calls()).isZero();
  }

  @Test
  void anExhaustedGeneratorBudgetStopsTheCallBeforeTheModel() {
    var budget = new GatewayBudget();
    budget.setLimit(ModelFunction.GENERATOR, new GatewayBudget.Limit(1, BigDecimal.TEN));
    budget.record(ModelFunction.GENERATOR, BigDecimal.ZERO);
    var suggester = suggester(enabled(), Optional.of(DEPLOYMENT), REPLY,
        new GatewayExecutor(GatewayPolicy.disabled(), budget, new GatewayUsageLog()));

    assertThatThrownBy(() -> suggester.suggest("s", null, null, DEADLINE))
        .isInstanceOf(BudgetExceededException.class);
    assertThat(received).isEmpty();
  }

  @Test
  void theProviderGetsOnlyTheTimeOfTheAttemptWithoutItsOwnRetries() {
    replying(REPLY).suggest("s", null, null, DEADLINE);

    var request = received.get(0).request();
    assertThat(request.timeout()).isLessThanOrEqualTo(Duration.ofSeconds(2));
    assertThat(request.providerRetriesAllowed()).isFalse();
  }

  @Test
  void theSystemModelCallCarriesTheKeyOfItsDeployment() {
    UUID credential = UUID.randomUUID();
    when(configs.find(eq(ModelFunction.GENERATOR), any())).thenReturn(enabled());
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(any())).thenReturn(Optional.of(DEPLOYMENT));
    when(deployments.credentialOf(DEPLOYMENT_ID)).thenReturn(Optional.of(credential));
    var targets = new ArrayList<GatewayExecutor.Target>();
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any(), any())).thenAnswer(call -> {
      targets.add(call.<GatewayExecutor.Spec<?>>getArgument(0).target());
      throw new IllegalStateException("cortado");
    });
    var suggester = new GatewayRubricSuggester(configs, deployments, port(invocation -> null), executor,
        new ObjectMapper(), Duration.ofSeconds(2));

    assertThatThrownBy(() -> suggester.suggest("s", null, null, DEADLINE))
        .isInstanceOf(RuntimeException.class);
    assertThat(targets).singleElement()
        .extracting(GatewayExecutor.Target::credentialId).isEqualTo(credential);
  }
}
