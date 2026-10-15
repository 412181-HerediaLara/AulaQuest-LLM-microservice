package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationExpirationAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.RecalibrationRequired;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.Suspension;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class CalibrationExpirationServiceTest {

  @Test
  void constructorRequiresAnEventPublisher() {
    assertThatThrownBy(() -> new CalibrationExpirationService(
        mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationExpirationPort.class),
        null,
        new CorrelationFactory()))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("events es obligatorio");
  }

  @Test
  void expiresPassedRunsWhenARubricFamilyChanges() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    UUID familyId = UUID.randomUUID(), runId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class), any(UUID.class)))
        .thenReturn(List.of(runId));

    new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory()).expireByRubric(familyId);

    verify(runs).expire(runId, "NEW_RUBRIC_VERSION");
  }

  @Test
  void expiresPassedRunsWhenAGoldenSetFamilyChanges() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    UUID familyId = UUID.randomUUID(), runId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class), any(UUID.class)))
        .thenReturn(List.of(runId));

    new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory()).expireByGoldenSet(familyId);

    verify(runs).expire(runId, "NEW_GOLDEN_SET_VERSION");
  }

  @Test
  void expiresPassedRunsBeyondTheTimeLimit() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    UUID runId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class))).thenReturn(List.of(runId));

    new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory()).expireByTimeLimit();

    verify(runs).expire(runId, "TIME_LIMIT_EXCEEDED");
  }

  @Test
  void expiresTheActiveRunOfACourseWhenItsSkillsChange() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    UUID courseId = UUID.randomUUID(), runId = UUID.randomUUID();
    UUID activationId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), eq(courseId)))
        .thenReturn(List.of(runId));
    when(jdbc.queryForList(anyString(), eq(UUID.class), eq(runId))).thenReturn(List.of(courseId));
    when(jdbc.queryForObject(org.mockito.ArgumentMatchers.contains("select activation_id"),
        eq(UUID.class), eq(courseId), eq(runId))).thenReturn(activationId);
    when(runs.byId(runId)).thenReturn(Optional.of(run(runId, courseId, "COURSE")));

    new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory()).expireBySkills(courseId);

    verify(runs).expire(runId, "SKILLS_CHANGED");
    ArgumentCaptor<Suspension> event = ArgumentCaptor.forClass(Suspension.class);
    verify(events).suspended(event.capture(), any(Correlation.class));
    assertThat(event.getValue().activationId()).isEqualTo(activationId);
    assertThat(event.getValue().reasonCode()).isEqualTo("SKILLS_CHANGED");
  }

  @Test
  void leavesAlonePassedRunsWhenACourseHasNoActiveCalibration() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    UUID courseId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), eq(courseId))).thenReturn(List.of());

    new CalibrationExpirationService(
        new CalibrationExpirationAdapter(jdbc, runs),
        mock(CalibrationActivationEventPort.class),
        new CorrelationFactory()).expireBySkills(courseId);

    verify(runs, never()).expire(any(), any());
  }

  @Test
  void expiresASingleRunWhenItsSkillsAreNoLongerTheCoursesOnes() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    UUID runId = UUID.randomUUID();

    new CalibrationExpirationService(
        new CalibrationExpirationAdapter(jdbc, runs),
        mock(CalibrationActivationEventPort.class),
        new CorrelationFactory()).expireRunBySkills(runId);

    verify(runs).expire(runId, "SKILLS_CHANGED");
  }

  @Test
  void ignoresEmptyExpirationScans() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    when(jdbc.queryForList(anyString(), eq(UUID.class))).thenReturn(List.of());

    new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory()).expireByTimeLimit();

    verify(runs, never()).expire(any(), any());
  }

  @Test
  void emitsSuspensionFactForAnActiveCourseRun() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    UUID familyId = UUID.randomUUID(), runId = UUID.randomUUID(), courseId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class), any(UUID.class)))
        .thenReturn(List.of(runId));
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class)))
        .thenReturn(List.of(courseId));
    when(jdbc.queryForObject(org.mockito.ArgumentMatchers.contains("select activation_id"), eq(UUID.class),
        eq(courseId), eq(runId))).thenReturn(UUID.randomUUID());
    when(runs.byId(runId)).thenReturn(Optional.of(run(runId, courseId, "COURSE")));

    new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory()).expireByRubric(familyId);

    ArgumentCaptor<Suspension> event = ArgumentCaptor.forClass(Suspension.class);
    ArgumentCaptor<Correlation> correlation = ArgumentCaptor.forClass(Correlation.class);
    verify(events).suspended(event.capture(), correlation.capture());
    assertThat(event.getValue().activationId()).isNotNull();
    assertThat(event.getValue().eventId())
        .isEqualTo(CalibrationActivationEventPort.eventId(
            event.getValue().activationId(), "CALIBRATION_SUSPENDED"))
        .isNotEqualTo(event.getValue().activationId());
    assertThat(event.getValue().courseId()).isEqualTo(courseId);
    assertThat(event.getValue().scope()).isEqualTo("COURSE");
    assertThat(event.getValue().challengeId()).isNull();
    assertThat(event.getValue().reasonCode()).isEqualTo("NEW_RUBRIC_VERSION");
    assertThat(event.getValue().occurredAt()).isNotNull();
    assertThat(correlation.getValue().requestId()).isNotBlank();
    assertThat(correlation.getValue().traceparent()).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
  }

  @Test
  void emitsSuspensionFactWhenTheGoldenSetFamilyChanges() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    UUID familyId = UUID.randomUUID(), runId = UUID.randomUUID(), courseId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class), any(UUID.class)))
        .thenReturn(List.of(runId));
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class)))
        .thenReturn(List.of(courseId));
    when(jdbc.queryForObject(org.mockito.ArgumentMatchers.contains("select activation_id"), eq(UUID.class),
        eq(courseId), eq(runId))).thenReturn(UUID.randomUUID());
    when(runs.byId(runId)).thenReturn(Optional.of(run(runId, courseId, "COURSE")));

    new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory()).expireByGoldenSet(familyId);

    ArgumentCaptor<Suspension> event = ArgumentCaptor.forClass(Suspension.class);
    verify(events).suspended(event.capture(), any(Correlation.class));
    assertThat(event.getValue().reasonCode()).isEqualTo("NEW_GOLDEN_SET_VERSION");
  }

  @Test
  void scopesTheSuspensionToTheRunStageForAPlatformRunActiveInACourse() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    UUID familyId = UUID.randomUUID(), runId = UUID.randomUUID(), courseId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class), any(UUID.class)))
        .thenReturn(List.of(runId));
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class)))
        .thenReturn(List.of(courseId));
    when(jdbc.queryForObject(org.mockito.ArgumentMatchers.contains("select activation_id"), eq(UUID.class),
        eq(courseId), eq(runId))).thenReturn(UUID.randomUUID());
    when(runs.byId(runId)).thenReturn(Optional.of(run(runId, null, "PLATFORM")));

    new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory()).expireByRubric(familyId);

    ArgumentCaptor<Suspension> event = ArgumentCaptor.forClass(Suspension.class);
    verify(events).suspended(event.capture(), any(Correlation.class));
    assertThat(event.getValue().courseId()).isEqualTo(courseId);
    assertThat(event.getValue().scope()).isEqualTo("PLATFORM");
  }

  @Test
  void skipsSuspensionForAPlatformRunWithoutCourseAndRequiresRecalibration() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    UUID runId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class))).thenReturn(List.of(runId));
    when(runs.byId(runId)).thenReturn(Optional.of(run(runId, null, "PLATFORM")));

    new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory()).expireByTimeLimit();

    verify(runs).expire(runId, "TIME_LIMIT_EXCEEDED");
    verify(events, never()).suspended(any(), any());
    ArgumentCaptor<RecalibrationRequired> event =
        ArgumentCaptor.forClass(RecalibrationRequired.class);
    ArgumentCaptor<Correlation> correlation = ArgumentCaptor.forClass(Correlation.class);
    verify(events).recalibrationRequired(event.capture(), correlation.capture());
    assertThat(event.getValue().calibrationRunId()).isEqualTo(runId);
    assertThat(event.getValue().scope()).isEqualTo("PLATFORM");
    assertThat(event.getValue().reasonCode()).isEqualTo("TIME_LIMIT_EXCEEDED");
    assertThat(event.getValue().occurredAt()).isNotNull();
    assertThat(correlation.getValue().requestId()).isNotBlank();
    assertThat(correlation.getValue().traceparent()).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
  }

  @Test
  void requiresRecalibrationForAPlatformRunWhenARubricFamilyChanges() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    UUID familyId = UUID.randomUUID(), runId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class), any(UUID.class)))
        .thenReturn(List.of(runId));
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class))).thenReturn(List.of());
    when(runs.byId(runId)).thenReturn(Optional.of(run(runId, null, "PLATFORM")));

    new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory())
        .expireByRubric(familyId);

    ArgumentCaptor<RecalibrationRequired> event =
        ArgumentCaptor.forClass(RecalibrationRequired.class);
    verify(events).recalibrationRequired(event.capture(), any(Correlation.class));
    assertThat(event.getValue().calibrationRunId()).isEqualTo(runId);
    assertThat(event.getValue().scope()).isEqualTo("PLATFORM");
    assertThat(event.getValue().reasonCode()).isEqualTo("NEW_RUBRIC_VERSION");
    verify(events, never()).suspended(any(), any());
  }

  @Test
  void requiresRecalibrationForAPlatformRunWhenAGoldenSetFamilyChanges() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    UUID familyId = UUID.randomUUID(), runId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class), any(UUID.class)))
        .thenReturn(List.of(runId));
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class))).thenReturn(List.of());
    when(runs.byId(runId)).thenReturn(Optional.of(run(runId, null, "PLATFORM")));

    new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory())
        .expireByGoldenSet(familyId);

    ArgumentCaptor<RecalibrationRequired> event =
        ArgumentCaptor.forClass(RecalibrationRequired.class);
    verify(events).recalibrationRequired(event.capture(), any(Correlation.class));
    assertThat(event.getValue().reasonCode()).isEqualTo("NEW_GOLDEN_SET_VERSION");
  }

  @Test
  void doesNotRequireRecalibrationForACourseRunWithoutActivation() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var events = mock(CalibrationActivationEventPort.class);
    UUID familyId = UUID.randomUUID(), runId = UUID.randomUUID(), courseId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class), any(UUID.class)))
        .thenReturn(List.of(runId));
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class))).thenReturn(List.of());
    when(runs.byId(runId)).thenReturn(Optional.of(run(runId, courseId, "COURSE")));

    new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory())
        .expireByRubric(familyId);

    verify(runs).expire(runId, "NEW_RUBRIC_VERSION");
    verify(events, never()).suspended(any(), any());
    verify(events, never()).recalibrationRequired(any(), any());
  }

  @Test
  void emitsASingleOutboxRowWhenTheSameSuspensionIsRetried() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var outbox = new DeduplicatingOutbox();
    UUID familyId = UUID.randomUUID(), runId = UUID.randomUUID(), courseId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class), any(UUID.class)))
        .thenReturn(List.of(runId));
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class)))
        .thenReturn(List.of(courseId));
    when(runs.byId(runId)).thenReturn(Optional.of(run(runId, courseId, "COURSE")));
    var service = new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), outbox, new CorrelationFactory());

    service.expireByRubric(familyId);
    service.expireByRubric(familyId);

    assertThat(outbox.size()).isEqualTo(1);
  }

  @Test
  void emitsASingleOutboxRowWhenTheSameRecalibrationIsRetried() {
    var jdbc = mock(JdbcTemplate.class);
    var runs = mock(CalibrationRunRepository.class);
    var outbox = new DeduplicatingOutbox();
    UUID familyId = UUID.randomUUID(), runId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class), any(UUID.class)))
        .thenReturn(List.of(runId));
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(UUID.class))).thenReturn(List.of());
    when(runs.byId(runId)).thenReturn(Optional.of(run(runId, null, "PLATFORM")));
    var service = new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), outbox, new CorrelationFactory());

    service.expireByRubric(familyId);
    service.expireByRubric(familyId);

    assertThat(outbox.size()).isEqualTo(1);
  }

  /** Outbox en memoria que replica {@code on conflict (event_id) do nothing}:
   * la fila solo se agrega si su clave de idempotencia no existía. */
  private static final class DeduplicatingOutbox implements CalibrationActivationEventPort {
    private final Set<UUID> eventIds = new LinkedHashSet<>();

    @Override
    public boolean activated(
        CalibrationActivationEventPort.Activation event, Correlation correlation) {
      return eventIds.add(event.activationId());
    }

    @Override
    public boolean suspended(Suspension event, Correlation correlation) {
      return eventIds.add(event.activationId());
    }

    @Override
    public boolean recalibrationRequired(RecalibrationRequired event, Correlation correlation) {
      return eventIds.add(
          UUID.nameUUIDFromBytes(
              ("llm.calibration-event.v1/CALIBRATION_RECALIBRATION_REQUIRED/"
                      + event.calibrationRunId()
                      + "/"
                      + event.reasonCode())
                  .getBytes(StandardCharsets.UTF_8)));
    }

    int size() {
      return eventIds.size();
    }
  }

  private static CalibrationRunRepository.Run run(UUID runId, UUID courseId, String stage) {
    return new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(runId, courseId, stage),
        new CalibrationRunRepository.RunProgress("PASSED", 100),
        new CalibrationRunRepository.RunTargets(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit(
            "MANUAL", java.time.Instant.now(), null, null, null, null));
  }
}
