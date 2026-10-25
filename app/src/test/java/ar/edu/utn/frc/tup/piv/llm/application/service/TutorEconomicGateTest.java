package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.IndividualBudgetInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Las etapas del tutor que saldrían primero con una key personal no se cotizan contra el saldo del alumno. */
class TutorEconomicGateTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();

  private final IndividualBudgetInvocation individual = mock(IndividualBudgetInvocation.class);
  private final TutorIntentClassifier classifier = mock(TutorIntentClassifier.class);
  private final List<ModelFunction> quoted = new ArrayList<>();

  @Test
  void everyStageIsQuotedWhenNoStageHasAPersonalKey() {
    assertThat(quote(function -> false)).containsExactly(ModelFunction.TUTOR, ModelFunction.MODERATOR);
  }

  @Test
  void theClassifierIsNotQuotedWhenItsKeyIsPersonalButTheTutorStillIs() {
    assertThat(quote(function -> function == ModelFunction.MODERATOR)).containsExactly(ModelFunction.TUTOR);
  }

  @Test
  void theTutorIsNotQuotedWhenItsKeyIsPersonalButTheClassifierStillIs() {
    assertThat(quote(function -> function == ModelFunction.TUTOR)).containsExactly(ModelFunction.MODERATOR);
  }

  @Test
  void aTurnWithoutIndividualBudgetsRunsTheBodyWithoutQuoting() {
    var gate = new TutorEconomicGate(new TutorInteractionService.Guards(null, classifier, null, null, null, null),
        null, function -> true);

    assertThat(gate.turn(input(), Duration.ofSeconds(1), () -> "body")).isEqualTo("body");
  }

  private List<ModelFunction> quote(java.util.function.Predicate<ModelFunction> personalKey) {
    when(classifier.isEnabled()).thenReturn(true);
    when(individual.enforces(COURSE)).thenReturn(true);
    when(individual.invoke(any(LogicalInvocationRequest.class), any(Duration.class), any(), any()))
        .thenAnswer(call -> {
          quoted.addAll(call.getArgument(2));
          return ((Supplier<?>) call.getArgument(3)).get();
        });
    var gate = new TutorEconomicGate(new TutorInteractionService.Guards(null, classifier, null, null, null, individual),
        null, personalKey);
    AiCallScope.with(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT),
        () -> gate.turn(input(), Duration.ofSeconds(1), () -> "body"));
    return quoted;
  }

  private static TutorEconomicGate.Input input() {
    return new TutorEconomicGate.Input(new CallerIdentity("practice-service", STUDENT, "req-1", null, true), UUID.randomUUID(),
        "a".repeat(64), UUID.randomUUID());
  }
}
