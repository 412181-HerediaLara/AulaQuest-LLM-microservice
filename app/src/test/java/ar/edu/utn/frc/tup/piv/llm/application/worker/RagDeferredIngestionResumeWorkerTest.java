package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionWorkerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.InProcessEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@DisplayName("RagDeferredIngestionResumeWorker — Reanudación por modo de IA")
class RagDeferredIngestionResumeWorkerTest {

  private RagIngestionWorkerQueuePort jobs;
  private CourseAiModePort modePort;
  private CourseAiGuard guard;
  private RagDeferredIngestionResumeWorker worker;

  @BeforeEach
  void setUp() {
    jobs = mock(RagIngestionWorkerQueuePort.class);
    modePort = mock(CourseAiModePort.class);
    guard = new CourseAiGuard(modePort);
    worker = new RagDeferredIngestionResumeWorker(jobs, guard, 10);
  }

  @Test
  void resumesDeferredJobsWhenCourseHasAiEnabled() {
    UUID cohortId = UUID.randomUUID();
    when(jobs.findCohortsWithDeferredAfter(null, 10)).thenReturn(List.of(cohortId));
    when(modePort.modeOf(cohortId)).thenReturn(CourseAiMode.AI_ENABLED);
    when(jobs.resumeDeferred(cohortId)).thenReturn(3);

    int resumed = worker.resumeDeferred();

    assertThat(resumed).isEqualTo(3);
    verify(jobs).resumeDeferred(cohortId);
  }

  @ParameterizedTest
  @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
  void doesNotResumeDeferredJobsWhenCourseLacksAi(CourseAiMode mode) {
    UUID cohortId = UUID.randomUUID();
    when(jobs.findCohortsWithDeferredAfter(null, 10)).thenReturn(List.of(cohortId));
    when(modePort.modeOf(cohortId)).thenReturn(mode);

    int resumed = worker.resumeDeferred();

    assertThat(resumed).isZero();
    verify(jobs, never()).resumeDeferred(any());
  }

  @Test
  void handlesMultipleCohortsOnlyResumingThoseWithAiEnabled() {
    UUID aiCohort = UUID.randomUUID();
    UUID noAiCohort = UUID.randomUUID();
    UUID unknownCohort = UUID.randomUUID();

    when(jobs.findCohortsWithDeferredAfter(null, 10)).thenReturn(List.of(aiCohort, noAiCohort, unknownCohort));
    when(modePort.modeOf(aiCohort)).thenReturn(CourseAiMode.AI_ENABLED);
    when(modePort.modeOf(noAiCohort)).thenReturn(CourseAiMode.NO_AI);
    when(modePort.modeOf(unknownCohort)).thenReturn(CourseAiMode.UNKNOWN);
    when(jobs.resumeDeferred(aiCohort)).thenReturn(2);

    int resumed = worker.resumeDeferred();

    assertThat(resumed).isEqualTo(2);
    verify(jobs).resumeDeferred(aiCohort);
    verify(jobs, never()).resumeDeferred(noAiCohort);
    verify(jobs, never()).resumeDeferred(unknownCohort);
  }

  @Test
  void returnsZeroWhenNoCohortsHaveDeferredJobs() {
    when(jobs.findCohortsWithDeferredAfter(null, 10)).thenReturn(List.of());

    int resumed = worker.resumeDeferred();

    assertThat(resumed).isZero();
    verify(jobs, never()).resumeDeferred(any());
  }

  @Test
  void pagesThroughCohortsSoNoneIsStarvedByCohortsStillWithoutAi() {
    worker = new RagDeferredIngestionResumeWorker(jobs, guard, 2);
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    UUID third = UUID.randomUUID();
    when(jobs.findCohortsWithDeferredAfter(null, 2)).thenReturn(List.of(first, second));
    when(jobs.findCohortsWithDeferredAfter(second, 2)).thenReturn(List.of(third));
    when(modePort.modeOf(first)).thenReturn(CourseAiMode.NO_AI);
    when(modePort.modeOf(second)).thenReturn(CourseAiMode.NO_AI);
    when(modePort.modeOf(third)).thenReturn(CourseAiMode.AI_ENABLED);
    when(jobs.resumeDeferred(third)).thenReturn(1);

    assertThat(worker.resumeDeferred()).isZero();
    assertThat(worker.resumeDeferred()).isEqualTo(1);
    worker.resumeDeferred();

    verify(jobs).resumeDeferred(third);
    verify(jobs, org.mockito.Mockito.times(2)).findCohortsWithDeferredAfter(null, 2);
  }

  @Test
  void resumesDeferredJobsOfNoAiCourseWithLocalEmbeddings() {
    UUID cohortId = UUID.randomUUID();
    InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
    when(inProcess.forCourse(cohortId)).thenReturn(true);
    when(jobs.findCohortsWithDeferredAfter(null, 10)).thenReturn(List.of(cohortId));
    when(modePort.modeOf(cohortId)).thenReturn(CourseAiMode.NO_AI);
    when(jobs.resumeDeferred(cohortId)).thenReturn(4);
    RagDeferredIngestionResumeWorker localWorker = new RagDeferredIngestionResumeWorker(
        jobs, new CourseAiGuard(modePort, id -> CalibrationPermission.DENIED, inProcess), 10);

    assertThat(localWorker.resumeDeferred()).isEqualTo(4);
    verify(jobs).resumeDeferred(cohortId);
  }
}
