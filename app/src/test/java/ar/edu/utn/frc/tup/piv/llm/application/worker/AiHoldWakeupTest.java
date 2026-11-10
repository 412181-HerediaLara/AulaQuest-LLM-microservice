package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiHoldPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorPolicyHold;
import ar.edu.utn.frc.tup.piv.llm.application.service.RowOrganizationScope;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El despertador (fase 4a): los prácticos retenidos retoman su turno siempre; las evaluaciones, solo si la
 * política ya las deja servir; la revisión recorre los cursos retenidos y un curso que falla no corta a los demás. */
class AiHoldWakeupTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final EvaluatorPolicyHold.Hold HELD = new EvaluatorPolicyHold.Hold("FUNCTION_OFF",
      Duration.ofHours(72));

  private final AiHoldPort holds = mock(AiHoldPort.class);
  private final EvaluatorPolicyHold evaluator = mock(EvaluatorPolicyHold.class);
  private final RowOrganizationScope rows = mock(RowOrganizationScope.class);
  private final AiHoldWakeup wakeup = new AiHoldWakeup(holds, evaluator, rows, 10);

  AiHoldWakeupTest() {
    org.mockito.Mockito.doAnswer(call -> {
      ((Runnable) call.getArgument(1)).run();
      return null;
    }).when(rows).run(any(), any());
  }

  @Test
  void aCourseWhosePolicyNowServesResumesItsEvaluationsAndItsPracticals() {
    when(evaluator.holdFor(COURSE, null)).thenReturn(Optional.empty());

    wakeup.wake(COURSE);

    verify(holds).wakePracticals(COURSE);
    verify(holds).wakeEvaluations(COURSE);
  }

  @Test
  void aCourseWhosePolicyStillCutsKeepsItsEvaluationsHeld() {
    when(evaluator.holdFor(COURSE, null)).thenReturn(Optional.of(HELD));

    wakeup.wake(COURSE);

    verify(holds).wakePracticals(COURSE);
    verify(holds, never()).wakeEvaluations(any());
  }

  @Test
  void theReviewWalksEveryHeldCourseOfBothQueuesUnderItsOrganization() {
    UUID other = UUID.randomUUID();
    when(holds.heldEvaluationCohorts(10)).thenReturn(List.of(COURSE));
    when(holds.heldPracticalCohorts(10)).thenReturn(List.of(other));
    when(evaluator.holdFor(any(), any())).thenReturn(Optional.empty());

    wakeup.review();

    verify(rows).run(eq(COURSE), any());
    verify(rows).run(eq(other), any());
    verify(holds).wakeEvaluations(COURSE);
    verify(holds).wakePracticals(other);
  }

  @Test
  void aCourseThatFailsDoesNotStopTheOthersNorTheCaller() {
    UUID broken = UUID.randomUUID();
    when(holds.heldEvaluationCohorts(10)).thenReturn(List.of(broken, COURSE));
    when(holds.heldPracticalCohorts(10)).thenReturn(List.of());
    when(evaluator.holdFor(any(), any())).thenReturn(Optional.empty());
    doThrow(new IllegalStateException("curso sin dueño")).when(rows).run(eq(broken), any());

    wakeup.review();
    wakeup.wake(broken);

    verify(holds).wakeEvaluations(COURSE);
    verify(holds, never()).wakeEvaluations(broken);
  }
}
