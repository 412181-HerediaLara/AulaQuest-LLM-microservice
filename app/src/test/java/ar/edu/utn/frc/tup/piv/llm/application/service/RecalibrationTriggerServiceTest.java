package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class RecalibrationTriggerServiceTest {

  @Test
  void enqueuesMonthlyDueRuns() {
    var jdbc = mock(JdbcTemplate.class);
    new RecalibrationTriggerService(jdbc).enqueueMonthlyDue();
    verify(jdbc).update(anyString());
  }

  @Test
  void enqueuesRunsAfterAModelChange() {
    var jdbc = mock(JdbcTemplate.class);
    UUID deployment = UUID.randomUUID();
    when(jdbc.update(anyString(), any(), any(), any())).thenReturn(1);
    new RecalibrationTriggerService(jdbc).enqueueForModelChange(deployment);
    verify(jdbc).update(anyString(), eq(deployment), eq(deployment), eq(deployment));
  }

  @Test
  void enqueuesTheRecalibrationOfOneCourseWhenItChangesEvaluator() {
    var jdbc = mock(JdbcTemplate.class);
    UUID course = UUID.randomUUID();
    UUID deployment = UUID.randomUUID();

    new RecalibrationTriggerService(jdbc).enqueueForCourseModelChange(course, deployment);

    verify(jdbc).update(org.mockito.ArgumentMatchers.contains("a.course_id=?"), eq(deployment), eq(course),
        eq(deployment));
  }

  @Test
  void theDefaultCourseTriggerFallsBackToTheModelChange() {
    var calls = new java.util.ArrayList<UUID>();
    ar.edu.utn.frc.tup.piv.llm.application.worker.RecalibrationScheduler.RecalibrationTrigger trigger =
        new ar.edu.utn.frc.tup.piv.llm.application.worker.RecalibrationScheduler.RecalibrationTrigger() {
          @Override
          public void enqueueMonthlyDue() { }

          @Override
          public void enqueueForModelChange(UUID deploymentId) {
            calls.add(deploymentId);
          }
        };
    UUID deployment = UUID.randomUUID();

    trigger.enqueueForCourseModelChange(UUID.randomUUID(), deployment);

    org.assertj.core.api.Assertions.assertThat(calls).containsExactly(deployment);
  }

  @Test
  void handlesAnEmptyModelChangeScan() {
    var jdbc = mock(JdbcTemplate.class);
    UUID deployment = UUID.randomUUID();
    when(jdbc.update(anyString(), any(), any(), any())).thenReturn(0);
    new RecalibrationTriggerService(jdbc).enqueueForModelChange(deployment);
    verify(jdbc).update(anyString(), eq(deployment), eq(deployment), eq(deployment));
  }
}
