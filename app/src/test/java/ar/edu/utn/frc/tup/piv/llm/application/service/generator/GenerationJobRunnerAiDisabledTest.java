package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DraftProducerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationRequestStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.RetryPolicy;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * AC-12: Job encolado de un curso que perdió la IA termina FAILED con failure_code=AI_DISABLED
 * sin reintento y sin llamar al modelo (ni al productor).
 */
@DisplayName("GenerationJobRunner — Modo sin IA (AC-12)")
class GenerationJobRunnerAiDisabledTest {

  private static final RetryPolicy POLICY =
      new RetryPolicy(3, Duration.ofSeconds(30), Duration.ofMinutes(10));

  private final GenerationRequestStore store = mock(GenerationRequestStore.class);
  private final DraftProducerPort producer = mock(DraftProducerPort.class);
  private final CourseAiModePort modes = mock(CourseAiModePort.class);
  private final CourseAiGuard guard = new CourseAiGuard(modes);
  private final GenerationJobRunner runner =
      new GenerationJobRunner(store, producer, POLICY, guard, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows());

  private GenerationRequest claimed(int attempts) {
    var request = GenerationFixtures.request(GenerationStatus.GENERATING, attempts);
    when(store.claimNext(POLICY.maxRunning())).thenReturn(Optional.of(request));
    return request;
  }

  @Test
  void requestOfCourseWithNoAiFailsDirectlyWithAiDisabledWithoutCallingProducer() {
    var request = claimed(1);
    when(modes.modeOf(request.courseCohortId())).thenReturn(CourseAiMode.NO_AI);

    assertThat(runner.runNext()).isTrue();

    verify(store)
        .fail(request.id(), 1, GenerationJobRunner.AI_DISABLED, "Este curso no usa IA.");
    verifyNoInteractions(producer);
    verify(store, never()).retryLater(any(), anyInt(), any(), anyString());
    verify(store, never()).markReady(any(), anyInt());
  }

  @Test
  void requestOfUnknownCourseFailsDirectlyWithAiDisabledWithoutCallingProducer() {
    var request = claimed(1);
    when(modes.modeOf(request.courseCohortId())).thenReturn(CourseAiMode.UNKNOWN);

    assertThat(runner.runNext()).isTrue();

    verify(store)
        .fail(request.id(), 1, GenerationJobRunner.AI_DISABLED, "Este curso no usa IA.");
    verifyNoInteractions(producer);
    verify(store, never()).retryLater(any(), anyInt(), any(), anyString());
    verify(store, never()).markReady(any(), anyInt());
  }

  @Test
  void requestOfFailingCourseModeCheckFailsDirectlyWithAiDisabledWithoutCallingProducer() {
    var request = claimed(2);
    when(modes.modeOf(request.courseCohortId())).thenThrow(new RuntimeException("courses unavailable"));

    assertThat(runner.runNext()).isTrue();

    verify(store)
        .fail(request.id(), 2, GenerationJobRunner.AI_DISABLED, "Este curso no usa IA.");
    verifyNoInteractions(producer);
    verify(store, never()).retryLater(any(), anyInt(), any(), anyString());
    verify(store, never()).markReady(any(), anyInt());
  }

  @Test
  void aFailingTeacherKeyFailsTheRequestRightAwayWithAnExplainedReason() {
    var request = claimed(1);
    when(modes.modeOf(request.courseCohortId())).thenReturn(CourseAiMode.AI_ENABLED);
    org.mockito.Mockito.doThrow(new ar.edu.utn.frc.tup.piv.llm.domain.generator.PersonalKeyFailureException(null))
        .when(producer).produce(request);

    assertThat(runner.runNext()).isTrue();

    verify(store).fail(request.id(), 1, GenerationJobRunner.PERSONAL_KEY_FAILED,
        ar.edu.utn.frc.tup.piv.llm.domain.generator.PersonalKeyFailureException.DETAIL);
    verify(store, never()).retryLater(any(), anyInt(), any(), anyString());
  }

  @Test
  void requestOfAiEnabledCourseCallsProducerAndMarksReady() {
    var request = claimed(1);
    when(modes.modeOf(request.courseCohortId())).thenReturn(CourseAiMode.AI_ENABLED);

    assertThat(runner.runNext()).isTrue();

    var order = inOrder(producer, store);
    order.verify(producer).produce(request);
    order.verify(store).markReady(request.id(), 1);
    verify(store, never()).fail(eq(request.id()), anyInt(), anyString(), anyString());
  }
}
