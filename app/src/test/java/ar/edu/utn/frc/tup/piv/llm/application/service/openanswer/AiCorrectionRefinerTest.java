package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CourseBudgetEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerJudgePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.AiCorrectionRefiner.AiQuestion;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.AiCorrectionRefiner.AiRefinement;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiCorrectionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CriterionScore;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingCriteria;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingPenalties;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingPenalty;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingCriterion;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReviewReason;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricEvaluation;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/** Camino con IA del corrector con la rúbrica del docente (registro 2026-10-23). */
class AiCorrectionRefinerTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final String STATEMENT = "Explicá qué garantiza el aislamiento.";
  private static final String RUBRIC = "Correcta si dice que no se ven cambios intermedios.";
  private static final String FRAGMENT =
      "El aislamiento garantiza que una transacción no ve los cambios intermedios de otras.";
  private static final String ANSWER = "Cada operación trabaja como si estuviera sola.";
  private static final Duration DEADLINE = Duration.ofSeconds(15);
  private static final Duration JUDGE_MIN_TIME = Duration.ofSeconds(2);
  private static final CorrectionVerdict PARTIAL = new CorrectionVerdict(
      false, true, ReviewReason.PARTIAL_COVERAGE, 0.5, List.of("aislamiento"),
      List.of("transaccion"));
  private static final RubricEvaluation MET =
      new RubricEvaluation(true, 1.0, "Explica el aislamiento.", "model-x", "open-answer-rubric-v1");
  private static final RubricEvaluation HALF =
      new RubricEvaluation(false, 0.5, "Nombra el aislamiento sin explicarlo.", "model-x", "v1");

  private final CourseAiModePort modes = mock(CourseAiModePort.class);
  private final OpenAnswerJudgePort judge = mock(OpenAnswerJudgePort.class);
  private final CourseBudgetGate budget = mock(CourseBudgetGate.class);
  /** Reloj del plazo, en nanos: cada prueba lo adelanta a mano. */
  private final AtomicLong clock = new AtomicLong();
  private final AiCorrectionRefiner refiner = refiner(true);

  @BeforeEach
  void courseWithAi() {
    when(modes.modeOf(COURSE)).thenReturn(CourseAiMode.AI_ENABLED);
  }

  // La rúbrica decide; la cobertura sin IA queda para el docente, que confirma siempre (D3).
  @Test
  void anAnswerThatMeetsTheRubricIsSuggestedCorrectForTheTeacher() {
    when(judge.evaluate(eq(STATEMENT), eq(RUBRIC), eq(List.of(FRAGMENT)), eq(ANSWER), any()))
        .thenReturn(MET);

    AiRefinement refinement = refiner.refine(question(false), PARTIAL);

    assertThat(refinement.outcome()).isEqualTo(AiOutcome.APPLIED);
    assertThat(refinement.evaluation()).isEqualTo(MET);
    var verdict = refinement.verdict();
    assertThat(verdict.correct()).isTrue();
    assertThat(verdict.needsReview()).isTrue();
    assertThat(verdict.reason()).isEqualTo(ReviewReason.RUBRIC_MET);
    assertThat(verdict.coverage()).isEqualTo(PARTIAL.coverage());
    assertThat(verdict.matchedTerms()).isEqualTo(PARTIAL.matchedTerms());
    assertThat(verdict.missingTerms()).isEqualTo(PARTIAL.missingTerms());
  }

  @Test
  void anAnswerThatMissesTheRubricKeepsItsPartialScore() {
    when(judge.evaluate(any(), any(), anyList(), any(), any())).thenReturn(HALF);

    AiRefinement refinement = refiner.refine(question(false), PARTIAL);

    assertThat(refinement.verdict().correct()).isFalse();
    assertThat(refinement.verdict().needsReview()).isTrue();
    assertThat(refinement.verdict().reason()).isEqualTo(ReviewReason.RUBRIC_NOT_MET);
    assertThat(refinement.evaluation().score()).isEqualTo(0.5);
  }

  // Ya no hay zona de duda: también una respuesta que las reglas ven completa o sin material pasa
  // por la rúbrica, que es la que decide (A5).
  @Test
  void everyAnswerGoesThroughTheRubricEvenWithoutMaterial() {
    when(judge.evaluate(any(), any(), anyList(), any(), any())).thenReturn(MET);
    var full = new CorrectionVerdict(true, true, ReviewReason.FULL_COVERAGE, 1.0, List.of(), List.of());
    var withoutMaterial = new AiQuestion(COURSE, STATEMENT, null, List.of(), ANSWER, false, null, null, null);

    assertThat(refiner.refine(question(false), full).outcome()).isEqualTo(AiOutcome.APPLIED);
    assertThat(refiner.refine(withoutMaterial, CorrectionVerdict.noSupport()).outcome())
        .isEqualTo(AiOutcome.APPLIED);
    verify(judge).evaluate(eq(STATEMENT), eq(null), eq(List.of()), eq(ANSWER), any());
  }

  // Un curso sin IA es una decisión: NOT_APPLIED y no se llama a nada.
  @Test
  void aCourseWithoutAiIsNotAppliedAndCallsNothing() {
    when(modes.modeOf(COURSE)).thenReturn(CourseAiMode.NO_AI);

    assertThat(refiner.refine(question(false), PARTIAL).outcome()).isEqualTo(AiOutcome.NOT_APPLIED);
    verifyNoInteractions(judge, budget);
  }

  // Sin dato del curso no se sabe si usa IA: es una falla, así que UNAVAILABLE y no gasta.
  @Test
  void anUnknownCourseModeIsUnavailableAndCallsNothing() {
    when(modes.modeOf(COURSE)).thenReturn(CourseAiMode.UNKNOWN);

    assertThat(refiner.refine(question(false), PARTIAL).outcome()).isEqualTo(AiOutcome.UNAVAILABLE);
    verifyNoInteractions(judge, budget);
  }

  // Una respuesta con instrucciones al modelo no pasa a IA, ni siquiera consulta el curso.
  @Test
  void aSuspectAnswerIsNotAppliedAndNeverReachesTheModel() {
    assertThat(refiner.refine(question(true), PARTIAL).outcome()).isEqualTo(AiOutcome.NOT_APPLIED);
    verifyNoInteractions(judge, modes, budget);
  }

  @Test
  void withTheAiPathOffItIsNotAppliedAndNothingIsRead() {
    assertThat(refiner(false).refine(question(false), PARTIAL).outcome())
        .isEqualTo(AiOutcome.NOT_APPLIED);
    verifyNoInteractions(judge, modes, budget);
  }

  // Si el proveedor no responde o responde mal, es una falla: UNAVAILABLE.
  @Test
  void anUnavailableModelIsUnavailable() {
    when(judge.evaluate(any(), any(), anyList(), any(), any()))
        .thenThrow(new AiCorrectionUnavailableException("caído", new IllegalStateException()));

    assertThat(refiner.refine(question(false), PARTIAL).outcome()).isEqualTo(AiOutcome.UNAVAILABLE);
  }

  // El corte de la política llega con su motivo hasta el resultado; una falla del proveedor, sin motivo.
  @Test
  void aPolicyCutKeepsItsReasonAndAProviderFailureHasNone() {
    when(judge.evaluate(any(), any(), anyList(), any(), any()))
        .thenThrow(new AiCorrectionUnavailableException("cortada", new IllegalStateException(), "STUDENT_CAP"));
    var cut = refiner.refine(question(false), PARTIAL);
    assertThat(cut.outcome()).isEqualTo(AiOutcome.UNAVAILABLE);
    assertThat(cut.unavailableReason()).isEqualTo("STUDENT_CAP");

    org.mockito.Mockito.doThrow(new AiCorrectionUnavailableException("caído", new IllegalStateException()))
        .when(judge).evaluate(any(), any(), anyList(), any(), any());
    assertThat(refiner.refine(question(false), PARTIAL).unavailableReason()).isNull();
  }

  // Una falla que el adaptador no envolvió tampoco llega como 500.
  @Test
  void anUnexpectedFailureIsAlsoUnavailable() {
    when(judge.evaluate(any(), any(), anyList(), any(), any())).thenThrow(new IllegalStateException("bug"));

    assertThat(refiner.refine(question(false), PARTIAL).outcome()).isEqualTo(AiOutcome.UNAVAILABLE);
  }

  // Las llamadas se atribuyen al corrector y al curso (ref 7898).
  @Test
  void theCallIsAttributedToTheGraderAndTheCourse() {
    var seen = new AtomicReference<AiCallAttribution>();
    when(judge.evaluate(any(), any(), anyList(), any(), any())).thenAnswer(invocation -> {
      seen.set(AiCallScope.current());
      return MET;
    });

    refiner.refine(question(false), PARTIAL);

    assertThat(seen.get().domain()).isEqualTo(AiCallDomain.OPEN_ANSWER_GRADER);
    assertThat(seen.get().courseCohortId()).isEqualTo(COURSE);
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
    verify(modes).modeOf(COURSE);
  }

  // L7 · CA1: con la bolsa del curso agotada no se llama al modelo; es una falla para el alumno.
  @Test
  void anExhaustedCourseBudgetIsUnavailableWithoutCallingTheModel() {
    when(budget.exhausted(COURSE)).thenReturn(true);

    assertThat(refiner.refine(question(false), PARTIAL).outcome()).isEqualTo(AiOutcome.UNAVAILABLE);
    // Solo la key personal del docente puede servir; el modelo del sistema nunca.
    verify(judge, never()).evaluate(any(), any(), anyList(), any(), any());
  }

  // La bolsa del curso es de las keys de la plataforma: la key personal del docente no la usa.
  @Test
  void anExhaustedCourseBudgetStillCorrectsWithTheTeachersPersonalKey() {
    when(budget.exhausted(COURSE)).thenReturn(true);
    when(judge.evaluateWithPersonalKey(any(), any(), anyList(), any(), any())).thenReturn(Optional.of(MET));

    assertThat(refiner.refine(question(false), PARTIAL).outcome()).isEqualTo(AiOutcome.APPLIED);
    verify(judge, never()).evaluate(any(), any(), anyList(), any(), any());
  }

  // L7 · CA2: con saldo se usa IA; la bolsa se consulta antes de invocar.
  @Test
  void aCourseWithBudgetLeftUsesTheModelAfterReadingTheBudget() {
    when(budget.exhausted(COURSE)).thenReturn(false);
    when(judge.evaluate(any(), any(), anyList(), any(), any())).thenReturn(MET);

    assertThat(refiner.refine(question(false), PARTIAL).outcome()).isEqualTo(AiOutcome.APPLIED);
    var order = inOrder(budget, judge);
    order.verify(budget).exhausted(COURSE);
    order.verify(judge).evaluate(any(), any(), anyList(), any(), any());
  }

  // L7: el corte tiene su propio interruptor; encendido, la bolsa gastada del curso frena la IA.
  @Test
  void withItsOwnSwitchOnASpentCourseBudgetStopsTheAi() {
    var budgets = mock(CourseBudgetPort.class);
    var consumption = mock(AiConsumptionQueryPort.class);
    when(budgets.latestBudget(COURSE)).thenReturn(Optional.of(
        new CourseBudgetEntry(null, COURSE, 1, new BigDecimal("0.01"), null, null)));
    when(consumption.consumedInCourse(COURSE, true)).thenReturn(new BigDecimal("0.01"));

    assertThat(springRefiner(budgets, consumption, true).refine(question(false), PARTIAL).outcome())
        .isEqualTo(AiOutcome.UNAVAILABLE);
    verify(judge, never()).evaluate(any(), any(), anyList(), any(), any());
  }

  // L7: con su interruptor apagado (por defecto) ni se lee la bolsa.
  @Test
  void withItsOwnSwitchOffTheBudgetIsNotRead() {
    var budgets = mock(CourseBudgetPort.class);
    var consumption = mock(AiConsumptionQueryPort.class);
    when(judge.evaluate(any(), any(), anyList(), any(), any())).thenReturn(MET);

    assertThat(springRefiner(budgets, consumption, false).refine(question(false), PARTIAL).outcome())
        .isEqualTo(AiOutcome.APPLIED);
    verifyNoInteractions(budgets, consumption);
    assertThat(new OpenAnswerAiProperties(true, Duration.ofSeconds(1), DEADLINE, JUDGE_MIN_TIME, null)
        .courseBudgetEnabled()).as("sin dato, apagado").isFalse();
  }

  // Plazo: el modelo recibe lo que dejó la consulta del curso.
  @Test
  void theModelGetsWhatIsLeftOfTheDeadline() {
    var atModel = new AtomicReference<Duration>();
    when(modes.modeOf(COURSE)).thenAnswer(invocation -> {
      clock.addAndGet(Duration.ofSeconds(10).toNanos());
      return CourseAiMode.AI_ENABLED;
    });
    when(judge.evaluate(any(), any(), anyList(), any(), any())).thenAnswer(invocation -> {
      atModel.set(invocation.<OperationDeadline>getArgument(4).remaining());
      return MET;
    });

    assertThat(refiner.refine(question(false), PARTIAL).outcome()).isEqualTo(AiOutcome.APPLIED);
    assertThat(atModel.get()).isEqualTo(Duration.ofSeconds(5));
  }

  // Plazo: si lo que queda no llega al mínimo, no se llama al modelo y es una falla.
  @Test
  void whenTheDeadlineDoesNotReachTheMinimumTheModelIsNotCalled() {
    when(modes.modeOf(COURSE)).thenAnswer(invocation -> {
      clock.addAndGet(DEADLINE.minus(JUDGE_MIN_TIME).plusMillis(1).toNanos());
      return CourseAiMode.AI_ENABLED;
    });

    assertThat(refiner.refine(question(false), PARTIAL).outcome()).isEqualTo(AiOutcome.UNAVAILABLE);
    verifyNoInteractions(judge);
  }

  // Con justo el mínimo todavía se lo llama.
  @Test
  void withExactlyTheMinimumTimeTheModelIsStillCalled() {
    when(modes.modeOf(COURSE)).thenAnswer(invocation -> {
      clock.addAndGet(DEADLINE.minus(JUDGE_MIN_TIME).toNanos());
      return CourseAiMode.AI_ENABLED;
    });
    when(judge.evaluate(any(), any(), anyList(), any(), any())).thenReturn(MET);

    assertThat(refiner.refine(question(false), PARTIAL).outcome()).isEqualTo(AiOutcome.APPLIED);
  }

  // Solo una corrección aplicada trae sugerencia y evaluación.
  @Test
  void aRefinementCarriesAVerdictOnlyWhenTheAiWasApplied() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new AiRefinement(AiOutcome.APPLIED, null, MET));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new AiRefinement(AiOutcome.UNAVAILABLE, PARTIAL, null));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new AiRefinement(AiOutcome.NOT_APPLIED, null, MET));
  }

  private AiCorrectionRefiner refiner(boolean enabled) {
    return new AiCorrectionRefiner(modes, provider(judge),
        new OpenAnswerAiProperties(enabled, Duration.ofSeconds(1), DEADLINE,
            JUDGE_MIN_TIME, null), budget, clock::get);
  }

  private AiCorrectionRefiner springRefiner(
      CourseBudgetPort budgets, AiConsumptionQueryPort consumption, boolean budgetEnabled) {
    return new AiCorrectionRefiner(modes, provider(judge),
        new OpenAnswerAiProperties(true, Duration.ofSeconds(1), DEADLINE,
            JUDGE_MIN_TIME, new OpenAnswerAiProperties.CourseBudget(budgetEnabled)),
        budgets, consumption);
  }

  // Registro 2026-10-31: con criterios se evalúa por criterio, con la
  // instrucción general aparte, y correct sale de la evaluación.
  @Test
  void withCriteriaEachOneIsEvaluatedAndTheSuggestionFollowsTheTotal() {
    var evaluation = new RubricEvaluation(false, 0.5, "Le falta el ejemplo.", "model-x", "open-answer-rubric-v2",
        List.of(new CriterionScore("concepto", "Concepto", BigDecimal.valueOf(100), 0.5, "A medias.")));
    when(judge.evaluateCriteria(eq(STATEMENT), any(), eq(List.of(FRAGMENT)), eq(ANSWER), any()))
        .thenReturn(evaluation);

    AiRefinement refinement = refiner.refine(criteriaQuestion(), PARTIAL);

    assertThat(refinement.outcome()).isEqualTo(AiOutcome.APPLIED);
    assertThat(refinement.verdict().reason()).isEqualTo(ReviewReason.RUBRIC_NOT_MET);
    assertThat(refinement.evaluation().criteria()).hasSize(1);
    var rubric = ArgumentCaptor.forClass(OpenAnswerJudgePort.CriteriaRubric.class);
    verify(judge).evaluateCriteria(any(), rubric.capture(), anyList(), any(), any());
    assertThat(rubric.getValue().generalInstructions()).isEqualTo(RUBRIC);
    assertThat(rubric.getValue().criteria()).isEqualTo(CRITERIA);
    verify(judge, never()).evaluate(any(), any(), anyList(), any(), any());
  }

  @Test
  void withCriteriaAnExhaustedBudgetOnlyUsesTheTeachersKey() {
    when(budget.exhausted(COURSE)).thenReturn(true);
    when(judge.evaluateCriteriaWithPersonalKey(any(), any(), anyList(), any(), any()))
        .thenReturn(Optional.empty());

    assertThat(refiner.refine(criteriaQuestion(), PARTIAL).outcome()).isEqualTo(AiOutcome.UNAVAILABLE);
    verify(judge, never()).evaluateCriteria(any(), any(), anyList(), any(), any());

    when(judge.evaluateCriteriaWithPersonalKey(any(), any(), anyList(), any(), any()))
        .thenReturn(Optional.of(MET));
    assertThat(refiner.refine(criteriaQuestion(), PARTIAL).outcome()).isEqualTo(AiOutcome.APPLIED);
  }

  @Test
  void withCriteriaAnInvalidOutputIsUnavailable() {
    when(judge.evaluateCriteria(any(), any(), anyList(), any(), any()))
        .thenThrow(new AiCorrectionUnavailableException("salida inválida", null));

    assertThat(refiner.refine(criteriaQuestion(), PARTIAL).outcome()).isEqualTo(AiOutcome.UNAVAILABLE);
  }

  private static final GradingCriteria CRITERIA = new GradingCriteria(
      List.of(new GradingCriterion("concepto", "Concepto", "Explica el aislamiento", BigDecimal.valueOf(100))));

  private static AiQuestion criteriaQuestion() {
    return new AiQuestion(COURSE, STATEMENT, RUBRIC, List.of(FRAGMENT), ANSWER, false, CRITERIA, null, null);
  }

  private static AiQuestion question(boolean suspect) {
    return new AiQuestion(COURSE, STATEMENT, RUBRIC, List.of(FRAGMENT), ANSWER, suspect, null, null, null);
  }

  @SuppressWarnings("unchecked")
  private static <T> ObjectProvider<T> provider(T value) {
    ObjectProvider<T> provider = mock(ObjectProvider.class);
    when(provider.getObject()).thenReturn(value);
    return provider;
  }

  // Re-análisis (2026-11-09): con aclaración del docente evalúa el juez que la recibe, en las
  // cuatro variantes; sin ella, el de siempre.
  @Test
  void withATeacherContextTheTextAndCriteriaEvaluationsUseTheJudgeThatReceivesIt() {
    OpenAnswerJudgePort withContext = mock(OpenAnswerJudgePort.class);
    when(judge.withTeacherContext("Pedía dos ejemplos.")).thenReturn(withContext);
    when(withContext.evaluate(eq(STATEMENT), eq(RUBRIC), eq(List.of(FRAGMENT)), eq(ANSWER), any()))
        .thenReturn(MET);
    when(withContext.evaluateCriteria(eq(STATEMENT), any(), eq(List.of(FRAGMENT)), eq(ANSWER), any()))
        .thenReturn(MET);

    assertThat(refiner.refine(withContext(null), PARTIAL).outcome()).isEqualTo(AiOutcome.APPLIED);
    assertThat(refiner.refine(withContext(CRITERIA), PARTIAL).outcome()).isEqualTo(AiOutcome.APPLIED);

    verify(judge, never()).evaluate(any(), any(), anyList(), any(), any());
    verify(judge, never()).evaluateCriteria(any(), any(), anyList(), any(), any());
  }

  @Test
  void withATeacherContextAnExhaustedBudgetUsesTheTeachersKeyWithIt() {
    when(budget.exhausted(COURSE)).thenReturn(true);
    OpenAnswerJudgePort withContext = mock(OpenAnswerJudgePort.class);
    when(judge.withTeacherContext("Pedía dos ejemplos.")).thenReturn(withContext);
    when(withContext.evaluateWithPersonalKey(any(), any(), anyList(), any(), any())).thenReturn(Optional.of(MET));
    when(withContext.evaluateCriteriaWithPersonalKey(any(), any(), anyList(), any(), any()))
        .thenReturn(Optional.of(MET));

    assertThat(refiner.refine(withContext(null), PARTIAL).outcome()).isEqualTo(AiOutcome.APPLIED);
    assertThat(refiner.refine(withContext(CRITERIA), PARTIAL).outcome()).isEqualTo(AiOutcome.APPLIED);
  }

  @Test
  void withoutATeacherContextTheJudgeIsNeverAskedForOne() {
    when(judge.evaluate(any(), any(), anyList(), any(), any())).thenReturn(MET);

    refiner.refine(question(false), PARTIAL);

    verify(judge, never()).withTeacherContext(any());
  }

  // Un modelo que no sabe recibir la aclaración no corrige sin ella: es UNAVAILABLE.
  @Test
  void aJudgeThatCannotReceiveTheContextIsUnavailable() {
    OpenAnswerJudgePort plain = new OpenAnswerJudgePort() {
      @Override
      public RubricEvaluation evaluate(String statement, String gradingInstructions, List<String> references,
          String studentAnswer, ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline deadline) {
        return MET;
      }
    };
    var withPlainJudge = new AiCorrectionRefiner(modes, provider(plain),
        new OpenAnswerAiProperties(true, Duration.ofSeconds(1), DEADLINE, JUDGE_MIN_TIME,
            new OpenAnswerAiProperties.CourseBudget(false)),
        budget, clock::get);

    assertThat(withPlainJudge.refine(withContext(null), PARTIAL).outcome()).isEqualTo(AiOutcome.UNAVAILABLE);
    assertThat(withPlainJudge.refine(question(false), PARTIAL).outcome()).isEqualTo(AiOutcome.APPLIED);
  }

  private static AiQuestion withContext(GradingCriteria criteria) {
    return new AiQuestion(COURSE, STATEMENT, RUBRIC, List.of(FRAGMENT), ANSWER, false, criteria,
        "Pedía dos ejemplos.", null);
  }

  // Registro 2026-11-12: con penalizaciones evalúa el juez que las recibe,
  // también encima del que recibió la aclaración del docente.
  @Test
  void withPenaltiesTheEvaluationUsesTheJudgeThatReceivesThem() {
    OpenAnswerJudgePort withContext = mock(OpenAnswerJudgePort.class);
    OpenAnswerJudgePort withBoth = mock(OpenAnswerJudgePort.class);
    OpenAnswerJudgePort withPenalties = mock(OpenAnswerJudgePort.class);
    when(judge.withTeacherContext("Pedía dos ejemplos.")).thenReturn(withContext);
    when(withContext.withPenalties(penalties())).thenReturn(withBoth);
    when(judge.withPenalties(penalties())).thenReturn(withPenalties);
    when(withBoth.evaluateCriteria(any(), any(), anyList(), any(), any())).thenReturn(MET);
    when(withPenalties.evaluate(any(), any(), anyList(), any(), any())).thenReturn(MET);

    assertThat(refiner.refine(withPenalties("Pedía dos ejemplos.", CRITERIA), PARTIAL).outcome())
        .isEqualTo(AiOutcome.APPLIED);
    assertThat(refiner.refine(withPenalties(null, null), PARTIAL).outcome()).isEqualTo(AiOutcome.APPLIED);

    verify(judge, never()).evaluate(any(), any(), anyList(), any(), any());
    verify(withContext, never()).evaluateCriteria(any(), any(), anyList(), any(), any());
  }

  // Un modelo que no sabe evaluar penalizaciones no corrige sin ellas: es UNAVAILABLE.
  @Test
  void aJudgeThatCannotEvaluatePenaltiesIsUnavailable() {
    OpenAnswerJudgePort plain = new OpenAnswerJudgePort() {
      @Override
      public RubricEvaluation evaluate(String statement, String gradingInstructions, List<String> references,
          String studentAnswer, ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline deadline) {
        return MET;
      }
    };
    var withPlainJudge = new AiCorrectionRefiner(modes, provider(plain),
        new OpenAnswerAiProperties(true, Duration.ofSeconds(1), DEADLINE, JUDGE_MIN_TIME,
            new OpenAnswerAiProperties.CourseBudget(false)),
        budget, clock::get);

    assertThat(withPlainJudge.refine(withPenalties(null, null), PARTIAL).outcome())
        .isEqualTo(AiOutcome.UNAVAILABLE);
  }

  private static AiQuestion withPenalties(String teacherContext, GradingCriteria criteria) {
    return new AiQuestion(COURSE, STATEMENT, RUBRIC, List.of(FRAGMENT), ANSWER, false, criteria, teacherContext,
        penalties());
  }

  private static GradingPenalties penalties() {
    return new GradingPenalties(List.of(
        new GradingPenalty("ortografia", "Ortografía", "Sin faltas", new java.math.BigDecimal("30"))));
  }
}
