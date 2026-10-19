package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CourseBudgetEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerJudgePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerSimilarityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.AiCorrectionRefiner.AiQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiCorrectionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.JudgeVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReviewReason;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.ObjectProvider;

class AiCorrectionRefinerTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final String STATEMENT = "Explicá qué garantiza el aislamiento.";
  private static final String FRAGMENT =
      "El aislamiento garantiza que una transacción no ve los cambios intermedios de otras.";
  private static final String ANSWER = "Cada operación trabaja como si estuviera sola.";
  private static final CorrectionVerdict PARTIAL = new CorrectionVerdict(
      false, true, ReviewReason.PARTIAL_COVERAGE, 0.5, List.of("aislamiento"),
      List.of("transaccion"));

  private final CourseAiModePort modes = mock(CourseAiModePort.class);
  private final OpenAnswerSimilarityPort similarity = mock(OpenAnswerSimilarityPort.class);
  private final OpenAnswerJudgePort judge = mock(OpenAnswerJudgePort.class);
  private final CourseBudgetGate budget = mock(CourseBudgetGate.class);
  private final AiCorrectionRefiner refiner = refiner(true);

  @BeforeEach
  void courseWithAi() {
    when(modes.modeOf(COURSE)).thenReturn(CourseAiMode.AI_ENABLED);
  }

  // CA1: una paráfrasis que supera el umbral se acepta sin llamar al modelo; el docente confirma.
  @Test
  void aParaphraseAboveTheAcceptThresholdIsAcceptedWithoutTheJudge() {
    when(similarity.similarity(ANSWER, List.of(FRAGMENT))).thenReturn(0.9);

    var verdict = refiner.refine(question(false), PARTIAL).orElseThrow();

    assertThat(verdict.correct()).isTrue();
    assertThat(verdict.needsReview()).isTrue();
    assertThat(verdict.reason()).isEqualTo(ReviewReason.SEMANTIC_MATCH);
    assertThat(verdict.coverage()).isEqualTo(PARTIAL.coverage());
    assertThat(verdict.matchedTerms()).isEqualTo(PARTIAL.matchedTerms());
    verifyNoInteractions(judge);
  }

  // CA2: una respuesta claramente distinta se rechaza sin llamar al modelo; el docente confirma.
  @Test
  void aClearlyDifferentAnswerIsRejectedWithoutTheJudge() {
    when(similarity.similarity(ANSWER, List.of(FRAGMENT))).thenReturn(0.3);

    var verdict = refiner.refine(question(false), PARTIAL).orElseThrow();

    assertThat(verdict.correct()).isFalse();
    assertThat(verdict.needsReview()).isTrue();
    assertThat(verdict.reason()).isEqualTo(ReviewReason.SEMANTIC_MISMATCH);
    verifyNoInteractions(judge);
  }

  // CA3: en la zona gris decide el modelo juez.
  @Test
  void theJudgeDecidesTheGrayZone() {
    when(similarity.similarity(ANSWER, List.of(FRAGMENT))).thenReturn(0.7);
    when(judge.judge(STATEMENT, List.of(FRAGMENT), ANSWER)).thenReturn(new JudgeVerdict(true, 0.9));

    var verdict = refiner.refine(question(false), PARTIAL).orElseThrow();

    assertThat(verdict.correct()).isTrue();
    assertThat(verdict.needsReview()).isFalse();
    assertThat(verdict.reason()).isEqualTo(ReviewReason.JUDGED_CONFIDENT);
  }

  @Test
  void aConfidentJudgeCanAlsoRejectTheAnswer() {
    when(similarity.similarity(ANSWER, List.of(FRAGMENT))).thenReturn(0.7);
    when(judge.judge(STATEMENT, List.of(FRAGMENT), ANSWER)).thenReturn(new JudgeVerdict(false, 0.95));

    var verdict = refiner.refine(question(false), PARTIAL).orElseThrow();

    assertThat(verdict.correct()).isFalse();
    assertThat(verdict.reason()).isEqualTo(ReviewReason.JUDGED_CONFIDENT);
  }

  // CA4: con confianza baja sale incorrecta y para revisión, aunque el juez diga que está bien.
  @Test
  void aLowConfidenceJudgeLeavesItIncorrectForTheTeacher() {
    when(similarity.similarity(ANSWER, List.of(FRAGMENT))).thenReturn(0.7);
    when(judge.judge(STATEMENT, List.of(FRAGMENT), ANSWER)).thenReturn(new JudgeVerdict(true, 0.4));

    var verdict = refiner.refine(question(false), PARTIAL).orElseThrow();

    assertThat(verdict.correct()).isFalse();
    assertThat(verdict.needsReview()).isTrue();
    assertThat(verdict.reason()).isEqualTo(ReviewReason.JUDGED_LOW_CONFIDENCE);
  }

  // CA5: en un curso sin IA, o sin dato de modo, no se llama a embeddings ni al modelo.
  @ParameterizedTest
  @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
  void aCourseWithoutAiNeverCallsTheProviders(CourseAiMode mode) {
    when(modes.modeOf(COURSE)).thenReturn(mode);

    assertThat(refiner.refine(question(false), PARTIAL)).isEmpty();
    verifyNoInteractions(similarity, judge);
  }

  // CA6: una respuesta con instrucciones al modelo no pasa a IA.
  @Test
  void aSuspectAnswerNeverReachesTheModels() {
    assertThat(refiner.refine(question(true), PARTIAL)).isEmpty();
    verifyNoInteractions(similarity, judge, modes);
  }

  // CA7: si el proveedor no responde, queda el resultado sin IA.
  @Test
  void anUnavailableEmbeddingKeepsTheResultWithoutAi() {
    when(similarity.similarity(anyString(), anyList()))
        .thenThrow(new AiCorrectionUnavailableException("caído", new IllegalStateException()));

    assertThat(refiner.refine(question(false), PARTIAL)).isEmpty();
    verifyNoInteractions(judge);
  }

  @Test
  void anUnavailableJudgeKeepsTheResultWithoutAi() {
    when(similarity.similarity(ANSWER, List.of(FRAGMENT))).thenReturn(0.7);
    when(judge.judge(any(), anyList(), any()))
        .thenThrow(new AiCorrectionUnavailableException("caído", new IllegalStateException()));

    assertThat(refiner.refine(question(false), PARTIAL)).isEmpty();
  }

  // Una falla que el adaptador no envolvió tampoco llega como 500.
  @Test
  void anUnexpectedFailureAlsoKeepsTheResultWithoutAi() {
    when(similarity.similarity(anyString(), anyList()))
        .thenThrow(new IllegalStateException("bug"));

    assertThat(refiner.refine(question(false), PARTIAL)).isEmpty();
    verifyNoInteractions(judge);
  }

  @Test
  void aDecidedOrUnsupportedAnswerDoesNotSpendAi() {
    var full = new CorrectionVerdict(true, true, ReviewReason.FULL_COVERAGE, 1.0, List.of(), List.of());

    assertThat(refiner.refine(question(false), full)).isEmpty();
    assertThat(refiner.refine(question(false), CorrectionVerdict.noSupport())).isEmpty();
    verifyNoInteractions(similarity, judge);
  }

  @Test
  void anUncoveredAnswerAlsoGoesToAi() {
    var none = new CorrectionVerdict(false, true, ReviewReason.NO_COVERAGE, 0.1, List.of(), List.of());
    when(similarity.similarity(ANSWER, List.of(FRAGMENT))).thenReturn(0.9);

    assertThat(refiner.refine(question(false), none)).isPresent();
  }

  @Test
  void withoutMaterialThereIsNothingToCompare() {
    var empty = new AiQuestion(COURSE, STATEMENT, List.of(), ANSWER, false);

    assertThat(refiner.refine(empty, PARTIAL)).isEmpty();
    verifyNoInteractions(similarity, judge);
  }

  @Test
  void withTheAiPathOffNothingIsCalled() {
    assertThat(refiner(false).refine(question(false), PARTIAL)).isEmpty();
    verifyNoInteractions(similarity, judge, modes);
  }

  // Las llamadas se atribuyen al corrector y al curso (ref 7898).
  @Test
  void theCallsAreAttributedToTheGraderAndTheCourse() {
    var seen = new AtomicReference<AiCallAttribution>();
    when(similarity.similarity(ANSWER, List.of(FRAGMENT))).thenAnswer(invocation -> {
      seen.set(AiCallScope.current());
      return 0.9;
    });

    refiner.refine(question(false), PARTIAL);

    assertThat(seen.get().domain()).isEqualTo(AiCallDomain.OPEN_ANSWER_GRADER);
    assertThat(seen.get().courseCohortId()).isEqualTo(COURSE);
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
    verify(modes).modeOf(COURSE);
  }

  // L7 · CA1: con la bolsa del curso agotada no se llama a ningún modelo y queda el resultado sin IA.
  @Test
  void anExhaustedCourseBudgetFallsBackWithoutCallingTheModels() {
    when(budget.exhausted(COURSE)).thenReturn(true);

    assertThat(refiner.refine(question(false), PARTIAL)).isEmpty();
    verifyNoInteractions(similarity, judge);
  }

  // L7 · CA2: con saldo se usa IA; la bolsa se consulta antes de invocar.
  @Test
  void aCourseWithBudgetLeftUsesTheModels() {
    when(budget.exhausted(COURSE)).thenReturn(false);
    when(similarity.similarity(ANSWER, List.of(FRAGMENT))).thenReturn(0.9);

    assertThat(refiner.refine(question(false), PARTIAL)).isPresent();
    var order = inOrder(budget, similarity);
    order.verify(budget).exhausted(COURSE);
    order.verify(similarity).similarity(ANSWER, List.of(FRAGMENT));
  }

  // L7 · CA4, CA5: sin IA o sin dato de modo ni siquiera se suma el consumo del curso.
  @ParameterizedTest
  @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
  void aCourseWithoutAiDoesNotReadTheBudget(CourseAiMode mode) {
    when(modes.modeOf(COURSE)).thenReturn(mode);

    assertThat(refiner.refine(question(false), PARTIAL)).isEmpty();
    verifyNoInteractions(budget, similarity, judge);
  }

  // L7 · CA6: con el camino con IA apagado no se lee la bolsa ni se llama a un modelo.
  @Test
  void withTheAiPathOffTheBudgetIsNotRead() {
    assertThat(refiner(false).refine(question(false), PARTIAL)).isEmpty();
    verifyNoInteractions(budget, similarity, judge);
  }

  // Lo que ya está resuelto o es sospechoso no llega a la bolsa.
  @Test
  void aDecidedOrSuspectAnswerDoesNotReadTheBudget() {
    var full = new CorrectionVerdict(true, true, ReviewReason.FULL_COVERAGE, 1.0, List.of(), List.of());

    assertThat(refiner.refine(question(false), full)).isEmpty();
    assertThat(refiner.refine(question(true), PARTIAL)).isEmpty();
    verifyNoInteractions(budget);
  }

  // L7: el corte tiene su propio interruptor; encendido, la bolsa gastada del curso frena la IA.
  @Test
  void withItsOwnSwitchOnASpentCourseBudgetStopsTheAi() {
    var budgets = mock(CourseBudgetPort.class);
    var consumption = mock(AiConsumptionQueryPort.class);
    when(budgets.latestBudget(COURSE)).thenReturn(Optional.of(
        new CourseBudgetEntry(null, COURSE, 1, new BigDecimal("0.01"), null, null)));
    when(consumption.consumedInCourse(COURSE, true)).thenReturn(new BigDecimal("0.01"));

    assertThat(springRefiner(budgets, consumption, true).refine(question(false), PARTIAL)).isEmpty();
    verifyNoInteractions(similarity, judge);
  }

  // L7: con su interruptor apagado (por defecto) ni se lee la bolsa, aunque el evaluador corte.
  @Test
  void withItsOwnSwitchOffTheBudgetIsNotRead() {
    var budgets = mock(CourseBudgetPort.class);
    var consumption = mock(AiConsumptionQueryPort.class);
    when(similarity.similarity(ANSWER, List.of(FRAGMENT))).thenReturn(0.9);

    assertThat(springRefiner(budgets, consumption, false).refine(question(false), PARTIAL))
        .isPresent();
    verifyNoInteractions(budgets, consumption);
    assertThat(new OpenAnswerAiProperties(true, 0.85, 0.6, 0.8, Duration.ofSeconds(1), null)
        .courseBudgetEnabled()).as("sin dato, apagado").isFalse();
  }

  @Test
  void incoherentThresholdsFailAtStartup() {
    var properties = new OpenAnswerAiProperties(true, 0.5, 0.7, 0.8, Duration.ofSeconds(1), null);

    assertThatIllegalArgumentException().isThrownBy(
        () -> new AiCorrectionRefiner(
            modes, provider(similarity), provider(judge), properties, budget));
  }

  private AiCorrectionRefiner refiner(boolean enabled) {
    return new AiCorrectionRefiner(modes, provider(similarity), provider(judge),
        new OpenAnswerAiProperties(enabled, 0.85, 0.6, 0.8, Duration.ofSeconds(1), null), budget);
  }

  private AiCorrectionRefiner springRefiner(
      CourseBudgetPort budgets, AiConsumptionQueryPort consumption, boolean budgetEnabled) {
    return new AiCorrectionRefiner(modes, provider(similarity), provider(judge),
        new OpenAnswerAiProperties(true, 0.85, 0.6, 0.8, Duration.ofSeconds(1),
            new OpenAnswerAiProperties.CourseBudget(budgetEnabled)),
        budgets, consumption);
  }

  private static AiQuestion question(boolean suspect) {
    return new AiQuestion(COURSE, STATEMENT, List.of(FRAGMENT), ANSWER, suspect);
  }

  @SuppressWarnings("unchecked")
  private static <T> ObjectProvider<T> provider(T value) {
    ObjectProvider<T> provider = mock(ObjectProvider.class);
    when(provider.getObject()).thenReturn(value);
    return provider;
  }
}
