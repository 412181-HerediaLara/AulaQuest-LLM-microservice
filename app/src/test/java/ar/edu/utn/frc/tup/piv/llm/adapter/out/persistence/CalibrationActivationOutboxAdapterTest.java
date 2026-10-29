package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.RecalibrationRequired;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.Suspension;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class CalibrationActivationOutboxAdapterTest {
  private static final UUID ACTIVATION = UUID.randomUUID();
  private static final UUID EVENT = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID RUN = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private static final OffsetDateTime OCCURRED = OffsetDateTime.parse("2026-10-04T12:00:00Z");
  private static final String TRACEPARENT =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

  private static JdbcTemplate stubbedJdbc(int... results) {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    org.mockito.stubbing.OngoingStubbing<Integer> stubbing =
        when(jdbc.update(anyString(), any(Object[].class)));
    for (int result : results) {
      stubbing = stubbing.thenReturn(result);
    }
    return jdbc;
  }

  @Test
  void activationEventIdentityIsStablePerActivationAndType() {
    UUID activated = CalibrationActivationEventPort.eventId(ACTIVATION, "CALIBRATION_ACTIVATED");
    UUID repeated = CalibrationActivationEventPort.eventId(ACTIVATION, "CALIBRATION_ACTIVATED");
    UUID suspended = CalibrationActivationEventPort.eventId(ACTIVATION, "CALIBRATION_SUSPENDED");

    assertThat(activated).isEqualTo(repeated).isNotEqualTo(ACTIVATION);
    assertThat(suspended).isNotEqualTo(activated).isNotEqualTo(ACTIVATION);
  }

  @Test
  void activatedPersistsCalibrationEventWithCoursePartitionAndCorrelation() {
    JdbcTemplate jdbc = stubbedJdbc(1);
    CalibrationActivationOutboxAdapter adapter =
        new CalibrationActivationOutboxAdapter(jdbc, "calibration-events");
    Activation event = new Activation(EVENT, ACTIVATION, COURSE, "COURSE", RUN, null, OCCURRED);

    assertThat(adapter.activated(event, new Correlation("req-1", TRACEPARENT))).isTrue();

    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> arguments = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).update(sql.capture(), arguments.capture());

    assertThat(sql.getValue())
        .contains("'CALIBRATION_ACTIVATED'")
        .contains("'activation_id'")
        .contains("'course_id'")
        .contains("'calibration_run_id'")
        .contains("'occurred_at'")
        .doesNotContain("'activationId'", "'courseId'", "'calibrationRunId'")
        .contains("on conflict (event_id) do nothing")
        .doesNotContainIgnoringCase("prompt", "transcript", "secret");

    Object[] values = arguments.getValue();
    assertThat(values).hasSize(13);
    assertThat(values[0]).isEqualTo(EVENT);
    assertThat(values[0]).isNotEqualTo(values[4]);
    assertThat(values[1]).isEqualTo("calibration-events");
    assertThat(values[2]).isEqualTo(COURSE.toString());
    assertThat(values[3]).isEqualTo(Timestamp.from(OCCURRED.toInstant()));
    assertThat(values[4]).isEqualTo(ACTIVATION.toString());
    assertThat(values[5]).isEqualTo(COURSE.toString());
    assertThat(values[6]).isEqualTo("COURSE");
    assertThat(values[7]).isEqualTo(RUN.toString());
    assertThat(values[8]).isNull();
    assertThat(values[9]).isEqualTo(OCCURRED.toString());
    assertThat(values[10]).isEqualTo("req-1");
    assertThat(values[11]).isEqualTo(TRACEPARENT);
    assertThat(sql.getValue()).contains("organization_id", "llm.course_organizations");
    assertThat(values[12]).isEqualTo(COURSE);
  }

  @Test
  void suspendedPersistsReasonCodeAndChallenge() {
    JdbcTemplate jdbc = stubbedJdbc(1);
    CalibrationActivationOutboxAdapter adapter =
        new CalibrationActivationOutboxAdapter(jdbc, "calibration-events");
    Suspension event = new Suspension(
        EVENT, ACTIVATION, COURSE, "COURSE", CHALLENGE, "RECALIBRATION_REQUIRED", OCCURRED);

    assertThat(adapter.suspended(event, new Correlation("req-2", TRACEPARENT))).isTrue();

    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> arguments = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).update(sql.capture(), arguments.capture());

    assertThat(sql.getValue())
        .contains("'CALIBRATION_SUSPENDED'")
        .contains("'activation_id'")
        .contains("'reason_code'")
        .contains("'occurred_at'")
        .doesNotContain("'activationId'", "'reasonCode'")
        .doesNotContainIgnoringCase("reason_detail", "stacktrace", "secret");

    Object[] values = arguments.getValue();
    assertThat(values).hasSize(13);
    assertThat(values[2]).isEqualTo(COURSE.toString());
    assertThat(values[7]).isEqualTo(CHALLENGE.toString());
    assertThat(values[8]).isEqualTo("RECALIBRATION_REQUIRED");
    assertThat(values[11]).isEqualTo(TRACEPARENT);
    assertThat(sql.getValue()).contains("organization_id", "llm.course_organizations");
    assertThat(values[12]).isEqualTo(COURSE);
  }

  @Test
  void recalibrationRequiredPersistsPlatformFactWithRunMessageKey() {
    JdbcTemplate jdbc = stubbedJdbc(1);
    CalibrationActivationOutboxAdapter adapter =
        new CalibrationActivationOutboxAdapter(jdbc, "calibration-events");
    RecalibrationRequired event =
        new RecalibrationRequired(RUN, "PLATFORM", "NEW_RUBRIC_VERSION", OCCURRED);

    assertThat(adapter.recalibrationRequired(event, new Correlation("req-4", TRACEPARENT)))
        .isTrue();

    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> arguments = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).update(sql.capture(), arguments.capture());

    assertThat(sql.getValue())
        .contains("'CALIBRATION_RECALIBRATION_REQUIRED'")
        .contains("on conflict (event_id) do nothing")
        .doesNotContainIgnoringCase("prompt", "transcript", "secret");

    UUID expectedEventId =
        UUID.nameUUIDFromBytes(
            ("llm.calibration-event.v1/CALIBRATION_RECALIBRATION_REQUIRED/"
                    + RUN
                    + "/NEW_RUBRIC_VERSION")
                .getBytes(StandardCharsets.UTF_8));
    Object[] values = arguments.getValue();
    assertThat(values).hasSize(10);
    assertThat(values[0]).isEqualTo(expectedEventId);
    assertThat(values[1]).isEqualTo("calibration-events");
    assertThat(values[2]).isEqualTo(RUN.toString());
    assertThat(values[3]).isEqualTo(Timestamp.from(OCCURRED.toInstant()));
    assertThat(values[4]).isEqualTo(RUN.toString());
    assertThat(values[5]).isEqualTo("PLATFORM");
    assertThat(values[6]).isEqualTo("NEW_RUBRIC_VERSION");
    assertThat(values[7]).isEqualTo(OCCURRED.toString());
    assertThat(values[8]).isEqualTo("req-4");
    assertThat(values[9]).isEqualTo(TRACEPARENT);
    // A platform fact has no organization.
    assertThat(sql.getValue()).doesNotContain("organization_id");
  }

  @Test
  void duplicateEventIsDroppedByTheOutboxConflictClause() {
    JdbcTemplate jdbc = stubbedJdbc(1, 0);
    CalibrationActivationOutboxAdapter adapter =
        new CalibrationActivationOutboxAdapter(jdbc, "calibration-events");
    Activation event = new Activation(EVENT, ACTIVATION, COURSE, "COURSE", RUN, null, OCCURRED);
    Correlation correlation = new Correlation("req-3", TRACEPARENT);

    assertThat(adapter.activated(event, correlation)).isTrue();
    assertThat(adapter.activated(event, correlation)).isFalse();
  }
}
