package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RubricVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationReviewFlagPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorIncidentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationConfig;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.PromptSources;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAvailabilityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorSkillDirectives;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** US #7901: con la bolsa del curso gastada el evaluador estaciona el intento sin invocar al
 * modelo, sin publicar `SCORE_DEFERRED` y sin abrir un incidente de evaluador caído. */
class AttemptEvaluationCourseBudgetTest {
  private static final String REASON = "COURSE_BUDGET_EXHAUSTED";
  /** Sin skills: el prompt queda igual que antes de la US #7638. */
  private static final EvaluatorSkillDirectives NO_SKILLS =
      new EvaluatorSkillDirectives(mock(EvaluatorSkillCatalogRepository.class), 500, 2000);

  private final ObjectMapper mapper = new ObjectMapper();
  private final ClosedAttempt attempt =
      new ClosedAttempt(
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          mapper
              .createArrayNode()
              .add(mapper.createObjectNode().put("role", "student").put("content", "no entiendo")));

  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final DeferredEvaluationPort queue = mock(DeferredEvaluationPort.class);
  private final EvaluatorIncidentPort incidents = mock(EvaluatorIncidentPort.class);
  private final EvaluationAvailabilityService availability =
      mock(EvaluationAvailabilityService.class);
  private final EvaluationOutcomeRecorder outcomes =
      new EvaluationOutcomeRecorder(
          events,
          queue,
          incidents,
          new EvaluationMetrics(null),
          mock(EvaluationReviewFlagPort.class),
          availability);
  private final AttemptEvaluationService service =
      new AttemptEvaluationService(
          new PromptSources(
              mock(RubricVersionRepository.class), NO_SKILLS, mock(CalibratedRubricPort.class)),
          models,
          mock(PublishedEvaluationRepository.class),
          mapper,
          new EvaluationConfig(
              UUID.randomUUID(), Duration.ofSeconds(1), Duration.ofMinutes(30), 40),
          outcomes);

  @Test
  void anAttemptWithoutBudgetWaitsParkedAndTheModelIsNeverCalled() {
    when(availability.budgetExhausted(attempt.courseCohortId())).thenReturn(true);

    EvaluationOutcome outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.BUDGET_PENDING);
    verify(models, never()).invoke(any(), any(), any(), any(), any());
    var parked = ArgumentCaptor.forClass(DeferredRetryAttempt.class);
    verify(queue).park(parked.capture(), eq(REASON));
    assertThat(parked.getValue().attemptId()).isEqualTo(attempt.attemptId());
    assertThat(parked.getValue().courseCohortId()).isEqualTo(attempt.courseCohortId());
    assertThat(parked.getValue().transcript()).isEqualTo(attempt.transcript());
  }

  @Test
  void waitingForTheBudgetIsNotAnEvaluatorOutageNorAnAnnouncement() {
    when(availability.budgetExhausted(attempt.courseCohortId())).thenReturn(true);

    service.evaluate(attempt);

    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(incidents, never()).openIncidentIfNone(any(), any());
    verify(queue, never()).enqueue(any(), any(), any());
  }

  @Test
  void aRetryWithoutBudgetParksTheAttemptAgainInsteadOfCountingAFailure() {
    when(availability.budgetExhausted(attempt.courseCohortId())).thenReturn(true);

    EvaluationOutcome outcome = service.retry(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.BUDGET_PENDING);
    verify(queue).park(any(), eq(REASON));
    verify(models, never()).invoke(any(), any(), any(), any(), any());
  }

  @Test
  void anAttemptWithBudgetLeftFollowsTheUsualPathAndIsNotParked() {
    when(availability.budgetExhausted(attempt.courseCohortId())).thenReturn(false);

    // Sin rúbrica en el fixture se difiere por la rúbrica, como siempre: lo que importa es que la
    // bolsa no lo estaciona. Que llega al modelo y se evalúa lo prueba CourseBudgetDeferralIT.
    EvaluationOutcome outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.DEFERRED);
    verify(availability).budgetExhausted(attempt.courseCohortId());
    verify(queue, never()).park(any(), any());
    verify(queue).enqueue(any(), eq("RUBRIC_UNAVAILABLE"), any());
  }

  @Test
  void onlyTheCoursesWithBudgetAgainWakeTheirWaitingAttempts() {
    UUID replenished = UUID.randomUUID();
    UUID stillSpent = UUID.randomUUID();
    when(queue.parkedCohorts(REASON, 10)).thenReturn(List.of(replenished, stillSpent));
    when(availability.budgetExhausted(replenished)).thenReturn(false);
    when(availability.budgetExhausted(stillSpent)).thenReturn(true);
    when(queue.wakeParked(replenished, REASON)).thenReturn(3);

    int resumed = outcomes.resumeBudgetParked(10);

    assertThat(resumed).isEqualTo(3);
    verify(queue).wakeParked(replenished, REASON);
    verify(queue, never()).wakeParked(eq(stillSpent), any());
  }

  @Test
  void nothingIsWokenWhenNoAttemptIsWaiting() {
    when(queue.parkedCohorts(REASON, 10)).thenReturn(List.of());

    assertThat(outcomes.resumeBudgetParked(10)).isZero();
    verify(queue, never()).wakeParked(any(), any());
  }
}
