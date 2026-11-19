package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationStateMachine.CalibrationState;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class JdbcCalibrationWorkflowStoreCoverageTest {

  @Test
  void transitionsARunBetweenStatesWhenTheRowIsUpdated() {
    var jdbc = mock(JdbcTemplate.class);
    var store = new JdbcCalibrationWorkflowStore(jdbc, mock(AuditRepository.class));
    UUID id = UUID.randomUUID();
    when(jdbc.update(
            anyString(), eq("RUNNING"), eq("RUNNING"), eq("RUNNING"), eq(id), eq("QUEUED")))
        .thenReturn(1);

    assertThat(store.transition(id, CalibrationState.QUEUED, CalibrationState.RUNNING)).isTrue();
    verify(jdbc)
        .update(
            contains("update llm.calibration_runs set state"),
            eq("RUNNING"),
            eq("RUNNING"),
            eq("RUNNING"),
            eq(id),
            eq("QUEUED"));
  }

  @Test
  void reportsARejectedTransition() {
    var jdbc = mock(JdbcTemplate.class);
    var store = new JdbcCalibrationWorkflowStore(jdbc, mock(AuditRepository.class));
    when(jdbc.update(anyString(), any(), any(), any(), any(), any())).thenReturn(0);
    assertThat(
            store.transition(UUID.randomUUID(), CalibrationState.RUNNING, CalibrationState.PASSED))
        .isFalse();
  }

  @Test
  void answersWhetherABareRunIsPassed() {
    var jdbc = mock(JdbcTemplate.class);
    var store = new JdbcCalibrationWorkflowStore(jdbc, mock(AuditRepository.class));
    UUID id = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(id))).thenReturn(true);
    assertThat(store.isPassed(id)).isTrue();
    when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(id))).thenReturn(false);
    assertThat(store.isPassed(id)).isFalse();
  }

  @Test
  void answersWhetherARunIsPassedWithinACourse() {
    var jdbc = mock(JdbcTemplate.class);
    var store = new JdbcCalibrationWorkflowStore(jdbc, mock(AuditRepository.class));
    UUID course = UUID.randomUUID(), id = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(id), eq(course))).thenReturn(true);
    assertThat(store.isPassed(course, id)).isTrue();
    when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(id), eq(course))).thenReturn(false);
    assertThat(store.isPassed(course, id)).isFalse();
  }

  @Test
  void activatesACalibrationAndAuditsIt() {
    var jdbc = mock(JdbcTemplate.class);
    var audit = mock(AuditRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    var store = new JdbcCalibrationWorkflowStore(jdbc, audit, events);
    UUID course = UUID.randomUUID(), run = UUID.randomUUID();
    UUID activationId = UUID.randomUUID();
    CallerIdentity actor =
        new CallerIdentity("courses-service", UUID.randomUUID(), "req-3", "trace-3");
    when(jdbc.update(
            anyString(), eq(course), eq(actor.delegatedUserId()), eq(run), eq(course)))
        .thenReturn(1);
    when(jdbc.queryForObject(contains("select activation_id"), eq(UUID.class), eq(course)))
        .thenReturn(activationId);
    when(jdbc.queryForObject(contains("select stage"), eq(String.class), eq(run)))
        .thenReturn("COURSE");

    store.activate(course, run, actor);
    verify(jdbc)
        .update(anyString(), eq(course), eq(actor.delegatedUserId()), eq(run), eq(course));
    verify(audit)
        .record(
            eq("calibration.activated"), eq("calibration-run"), eq(run), eq(actor), anyString());
    ArgumentCaptor<CalibrationActivationEventPort.Activation> activation =
        ArgumentCaptor.forClass(CalibrationActivationEventPort.Activation.class);
    ArgumentCaptor<CalibrationActivationEventPort.Correlation> correlation =
        ArgumentCaptor.forClass(CalibrationActivationEventPort.Correlation.class);
    verify(events).activated(activation.capture(), correlation.capture());
    assertThat(activation.getValue().eventId())
        .isEqualTo(CalibrationActivationEventPort.eventId(activationId, "CALIBRATION_ACTIVATED"))
        .isNotEqualTo(activationId);
    assertThat(activation.getValue().activationId()).isEqualTo(activationId);
    assertThat(activation.getValue().courseId()).isEqualTo(course);
    assertThat(activation.getValue().calibrationRunId()).isEqualTo(run);
    assertThat(activation.getValue().scope()).isEqualTo("COURSE");
    assertThat(correlation.getValue().requestId()).isEqualTo("req-3");
    assertThat(correlation.getValue().traceparent()).isEqualTo("trace-3");
  }

  @Test
  void reportsAConflictWhenNoActivationRowMatchesTheRun() {
    var jdbc = mock(JdbcTemplate.class);
    var audit = mock(AuditRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    var store = new JdbcCalibrationWorkflowStore(jdbc, audit, events);
    UUID course = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    CallerIdentity actor =
        new CallerIdentity("courses-service", UUID.randomUUID(), "req-3", "trace-3");
    when(jdbc.update(anyString(), eq(course), eq(actor.delegatedUserId()), eq(run), eq(course)))
        .thenReturn(0);

    assertThatThrownBy(() -> store.activate(course, run, actor))
        .isInstanceOf(
            ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationActivationConflictException.class);
    verify(audit, org.mockito.Mockito.never())
        .record(anyString(), anyString(), any(), any(), anyString());
    verify(events, org.mockito.Mockito.never()).activated(any(), any());
  }
}
