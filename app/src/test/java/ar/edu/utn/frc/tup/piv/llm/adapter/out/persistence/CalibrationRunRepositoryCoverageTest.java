package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;

class CalibrationRunRepositoryCoverageTest {
  private final ObjectMapper json = new ObjectMapper();

  private ResultSet runResultSet(CalibrationRunRepository.Run run) throws SQLException {
    ResultSet rs = mock(ResultSet.class);
    when(rs.getObject("id", UUID.class)).thenReturn(run.id());
    when(rs.getObject("course_id", UUID.class)).thenReturn(run.courseId());
    when(rs.getString("stage")).thenReturn(run.stage());
    when(rs.getString("state")).thenReturn(run.state());
    when(rs.getInt("progress")).thenReturn(run.progress());
    when(rs.getObject("rubric_version_id", UUID.class)).thenReturn(run.rubricVersionId());
    when(rs.getObject("golden_set_version_id", UUID.class)).thenReturn(run.goldenSetVersionId());
    when(rs.getObject("model_deployment_id", UUID.class)).thenReturn(run.modelDeploymentId());
    when(rs.getBigDecimal("mae_final")).thenReturn(run.maeFinal());
    when(rs.getObject("max_individual_error", Integer.class)).thenReturn(run.maxIndividualError());
    when(rs.getString("reason")).thenReturn(run.reason());
    when(rs.getTimestamp("created_at"))
        .thenReturn(run.createdAt() == null ? null : Timestamp.from(run.createdAt()));
    when(rs.getTimestamp("finished_at"))
        .thenReturn(run.finishedAt() == null ? null : Timestamp.from(run.finishedAt()));
    when(rs.getString("failure_code")).thenReturn(run.failureCode());
    when(rs.getString("failure_detail")).thenReturn(run.failureDetail());
    when(rs.getString("expiration_reason")).thenReturn(run.expirationReason());
    return rs;
  }

  private Answer<List<?>> rows(ResultSet rs, int count) {
    return invocation -> {
      RowMapper<?> mapper = invocation.getArgument(1);
      List<Object> mapped = new ArrayList<>();
      for (int i = 0; i < count; i++) mapped.add(mapper.mapRow(rs, i));
      return mapped;
    };
  }

  /**
   * Same as {@link #rows(ResultSet, int)} but builds and stubs the ResultSet at invocation time,
   * avoiding stubbing inside the outer when(...) (Mockito UnfinishedStubbingException).
   */
  private Answer<List<?>> runRows(CalibrationRunRepository.Run run, int count) {
    return invocation -> {
      RowMapper<?> mapper = invocation.getArgument(1);
      ResultSet rs = runResultSet(run);
      List<Object> mapped = new ArrayList<>();
      for (int i = 0; i < count; i++) mapped.add(mapper.mapRow(rs, i));
      return mapped;
    };
  }

  private CalibrationRunRepository.Run run() {
    return new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(UUID.randomUUID(), UUID.randomUUID(), "COURSE"),
        new CalibrationRunRepository.RunProgress("QUEUED", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(BigDecimal.ONE, 3),
        new CalibrationRunRepository.RunAudit("MANUAL", Instant.now(), null, null, null, null));
  }

  @Test
  void createReturnsTheExistingIdempotentRun() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID course = UUID.randomUUID(), key = UUID.randomUUID();
    CalibrationRunRepository.Run expected = run();
    when(jdbc.query(
            contains("r.idempotency_key=?"),
            any(RowMapper.class),
            any(UUID.class),
            any(UUID.class)))
        .thenAnswer(runRows(expected, 1));

    CalibrationRunRepository.Run result =
        repository.createCourse(
            course,
            new CalibrationRunRepository.CalibrationTarget(
                expected.rubricVersionId(), expected.goldenSetVersionId(), expected.modelDeploymentId()),
            key,
            UUID.randomUUID());

    assertThat(result).isEqualTo(expected);
    verify(jdbc, never())
        .update(
            anyString(),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class));
  }

  @Test
  void createInsertsAndReloadsANewRunForAnUnknownKey() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID course = UUID.randomUUID(), rubric = UUID.randomUUID(), golden = UUID.randomUUID();
    UUID deployment = UUID.randomUUID(), key = UUID.randomUUID(), actor = UUID.randomUUID();
    CalibrationRunRepository.Run expected =
        new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(UUID.randomUUID(), course, "COURSE"),
        new CalibrationRunRepository.RunProgress("QUEUED", 0),
        new CalibrationRunRepository.RunTargets(rubric, golden, deployment),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", Instant.now(), null, null, null, null));
    when(jdbc.query(
            contains("r.idempotency_key=?"),
            any(RowMapper.class),
            any(UUID.class),
            any(UUID.class)))
        .thenReturn(List.of());
    when(jdbc.update(
            anyString(),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class)))
        .thenReturn(1);
    when(jdbc.query(contains("where r.id=?"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(runRows(expected, 1));

    CalibrationRunRepository.Run result =
        repository.createCourse(
            course, new CalibrationRunRepository.CalibrationTarget(rubric, golden, deployment), key, actor);

    assertThat(result).isEqualTo(expected);
    verify(jdbc)
        .update(
            contains("insert into llm.calibration_runs"),
            any(UUID.class),
            eq(course),
            eq(rubric),
            eq(golden),
            eq(deployment),
            eq(actor),
            eq(key),
            eq(rubric),
            eq(course),
            eq(golden),
            eq(course));
    verify(jdbc)
        .update(
            contains("f.deleted_at is null"),
            any(UUID.class),
            eq(course),
            eq(rubric),
            eq(golden),
            eq(deployment),
            eq(actor),
            eq(key),
            eq(rubric),
            eq(course),
            eq(golden),
            eq(course));
  }

  @Test
  void createThrowsWhenThePublishedVersionsDoNotBelongToTheCourse() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID course = UUID.randomUUID(), key = UUID.randomUUID();
    when(jdbc.query(
            contains("r.idempotency_key=?"),
            any(RowMapper.class),
            any(UUID.class),
            any(UUID.class)))
        .thenReturn(List.of());
    when(jdbc.update(
            anyString(),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class)))
        .thenReturn(0);

    assertThatThrownBy(
            () ->
                repository.createCourse(
                    course,
                    new CalibrationRunRepository.CalibrationTarget(
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
                    key,
                    UUID.randomUUID()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void createStabilityCreatesAGroupWithSeededRuns() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID course = UUID.randomUUID(), key = UUID.randomUUID();
    CalibrationRunRepository.Run first = run();
    when(jdbc.query(
            contains("select id from llm.calibration_stability_groups"),
            any(RowMapper.class),
            any(UUID.class),
            any(UUID.class)))
        .thenReturn(List.of());
    when(jdbc.update(anyString(), any(), any(), any())).thenReturn(1);
    when(jdbc.update(
            anyString(),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(Integer.class),
            any(Long.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class)))
        .thenReturn(1);
    when(jdbc.query(
            contains("where r.stability_group_id=?"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(runRows(first, 3));

    List<CalibrationRunRepository.Run> result =
        repository.createStability(
            course,
            new CalibrationRunRepository.CalibrationTarget(
                first.rubricVersionId(), first.goldenSetVersionId(), first.modelDeploymentId()),
            key,
            UUID.randomUUID(),
            List.of(1L, 2L, 3L));

    assertThat(result).hasSize(3);
    verify(jdbc)
        .update(contains("insert into llm.calibration_stability_groups"), any(), any(), any());
    verify(jdbc, times(3))
        .update(
            contains("stability_group_id"),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any());
  }

  @Test
  void createStabilityReusesTheExistingGroup() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID course = UUID.randomUUID(), key = UUID.randomUUID(), groupId = UUID.randomUUID();
    CalibrationRunRepository.Run first = run();
    when(jdbc.query(
            contains("select id from llm.calibration_stability_groups"),
            any(RowMapper.class),
            any(UUID.class),
            any(UUID.class)))
        .thenAnswer(
            invocation -> {
              RowMapper<?> mapper = invocation.getArgument(1);
              ResultSet rs = mock(ResultSet.class);
              when(rs.getObject(1, UUID.class)).thenReturn(groupId);
              return List.of(mapper.mapRow(rs, 0));
            });
    when(jdbc.query(
            contains("where r.stability_group_id=?"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(runRows(first, 1));

    List<CalibrationRunRepository.Run> result =
        repository.createStability(
            course,
            new CalibrationRunRepository.CalibrationTarget(
                first.rubricVersionId(), first.goldenSetVersionId(), first.modelDeploymentId()),
            key,
            UUID.randomUUID(),
            List.of(1L, 2L, 3L));

    assertThat(result).hasSize(1);
    verify(jdbc, never())
        .update(contains("insert into llm.calibration_stability_groups"), any(), any(), any());
  }

  @Test
  void createStabilityThrowsWhenAStableRunCannotBeInserted() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID course = UUID.randomUUID(), key = UUID.randomUUID();
    when(jdbc.query(
            contains("select id from llm.calibration_stability_groups"),
            any(RowMapper.class),
            any(UUID.class),
            any(UUID.class)))
        .thenReturn(List.of());
    when(jdbc.update(anyString(), any(), any(), any())).thenReturn(1);
    when(jdbc.update(
            anyString(),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(Integer.class),
            any(Long.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class)))
        .thenReturn(1)
        .thenReturn(0);

    assertThatThrownBy(
            () ->
                repository.createStability(
                    course,
                    new CalibrationRunRepository.CalibrationTarget(
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
                    key,
                    UUID.randomUUID(),
                    List.of(1L, 2L, 3L)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void createDraftRunWhenRunAlreadyExistsReturnsIt() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID course = UUID.randomUUID();
    UUID draftId = UUID.randomUUID();
    CalibrationRunRepository.Run expected = run();
    when(jdbc.query(
            contains("r.calibration_draft_id=?"),
            any(RowMapper.class),
            eq(course),
            eq(draftId)))
        .thenAnswer(runRows(expected, 1));

    var target = new CalibrationRunRepository.CalibrationTarget(
        expected.rubricVersionId(), expected.goldenSetVersionId(), expected.modelDeploymentId());
    var result = repository.createDraftRun(course, draftId, target, UUID.randomUUID(), UUID.randomUUID());

    assertThat(result).isEqualTo(expected);
    verify(jdbc, never()).update(contains("insert into llm.calibration_stability_groups"), any(), any(), any());
  }

  @Test
  void createDraftRunWhenGroupInsertConflictsReturnsExistingRun() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID course = UUID.randomUUID();
    UUID draftId = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    CalibrationRunRepository.Run expected = run();

    when(jdbc.query(
            contains("r.calibration_draft_id=?"),
            any(RowMapper.class),
            eq(course),
            eq(draftId)))
        .thenReturn(List.of())
        .thenAnswer(runRows(expected, 1));

    when(jdbc.query(
            contains("select id from llm.calibration_stability_groups"),
            any(RowMapper.class),
            eq(course),
            eq(key)))
        .thenReturn(List.of());

    when(jdbc.update(
            contains("insert into llm.calibration_stability_groups"),
            any(UUID.class),
            eq(course),
            eq(key)))
        .thenReturn(0);

    var target = new CalibrationRunRepository.CalibrationTarget(
        expected.rubricVersionId(), expected.goldenSetVersionId(), expected.modelDeploymentId());
    var result = repository.createDraftRun(course, draftId, target, key, UUID.randomUUID());

    assertThat(result).isEqualTo(expected);
  }

  @Test
  void createDraftRunConcurrentSubmitsBothReturnRunWithoutThrowing() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID course = UUID.randomUUID();
    UUID draftId = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    CalibrationRunRepository.Run expected = run();

    when(jdbc.query(
            contains("r.calibration_draft_id=?"),
            any(RowMapper.class),
            eq(course),
            eq(draftId)))
        .thenReturn(List.of())
        .thenAnswer(runRows(expected, 1));

    when(jdbc.query(
            contains("select id from llm.calibration_stability_groups"),
            any(RowMapper.class),
            eq(course),
            eq(key)))
        .thenReturn(List.of());

    AtomicInteger groupInserts = new AtomicInteger();
    when(jdbc.update(
            contains("insert into llm.calibration_stability_groups"),
            any(UUID.class),
            eq(course),
            eq(key)))
        .thenAnswer(inv -> groupInserts.getAndIncrement() == 0 ? 1 : 0);

    when(jdbc.update(
            contains("llm.calibration_runs"),
            any(), any(), any(), any(), any(), any(), any(), any(),
            any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(1);

    when(jdbc.query(contains("where r.id=?"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(runRows(expected, 1));

    var target = new CalibrationRunRepository.CalibrationTarget(
        expected.rubricVersionId(), expected.goldenSetVersionId(), expected.modelDeploymentId());

    var executor = Executors.newFixedThreadPool(2);
    var barrier = new CyclicBarrier(2);
    var f1 = executor.submit(() -> {
      barrier.await();
      return repository.createDraftRun(course, draftId, target, key, UUID.randomUUID());
    });
    var f2 = executor.submit(() -> {
      barrier.await();
      return repository.createDraftRun(course, draftId, target, key, UUID.randomUUID());
    });

    var r1 = f1.get(5, TimeUnit.SECONDS);
    var r2 = f2.get(5, TimeUnit.SECONDS);

    assertThat(r1).isEqualTo(expected);
    assertThat(r2).isEqualTo(expected);
    executor.shutdown();
  }

  @Test
  void createPlatformInsertsAndReloadsTheInstitutionalRun() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    CalibrationRunRepository.Run expected =
        new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(UUID.randomUUID(), null, "PLATFORM"),
        new CalibrationRunRepository.RunProgress("QUEUED", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", Instant.now(), null, null, null, null));
    when(jdbc.update(
            anyString(),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(),
            any(),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class)))
        .thenReturn(1);
    when(jdbc.query(contains("where r.id=?"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(runRows(expected, 1));

    CalibrationRunRepository.Run result =
        repository.createPlatform(
            new CalibrationRunRepository.CalibrationTarget(
                expected.rubricVersionId(), expected.goldenSetVersionId(), expected.modelDeploymentId()),
            UUID.randomUUID());

    assertThat(result).isEqualTo(expected);
  }

  @Test
  void platformRequestHashReadsTheFingerprintOfTheRunCreatedWithThatKey() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID key = UUID.randomUUID();
    when(jdbc.query(contains("request_hash from llm.calibration_runs"), any(RowMapper.class), eq(key), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)))
        .thenReturn(List.of("abc123"))
        .thenReturn(List.of());

    assertThat(repository.platformRequestHash(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, key)).contains("abc123");
    assertThat(repository.platformRequestHash(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, key)).isEmpty();
  }

  @Test
  void aRunThatFailsOrExpiresReevaluatesWhichPassedInstitutionalRunBecomesTheProfile() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    when(jdbc.update(contains("state='FAILED',failure_code=?"), any(), any(), any())).thenReturn(1, 0);

    assertThat(repository.fail(UUID.randomUUID(), "CODE", "detalle")).isTrue();
    verify(jdbc, times(1)).update(contains("insert into llm.institutional_calibration_profiles"));
    assertThat(repository.fail(UUID.randomUUID(), "CODE", "detalle")).isFalse();
    verify(jdbc, times(1)).update(contains("insert into llm.institutional_calibration_profiles"));

    repository.expire(UUID.randomUUID(), "motivo");
    verify(jdbc, times(2)).update(contains("insert into llm.institutional_calibration_profiles"));
  }

  @Test
  void latestPlatformRunRubricReadsTheTemplateOfTheNewestInstitutionalRun() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID rubric = UUID.randomUUID();
    when(jdbc.query(contains("order by r.created_at desc limit 1"), any(RowMapper.class), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)))
        .thenReturn(List.of(rubric))
        .thenReturn(List.of());

    assertThat(repository.latestPlatformRunRubric(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)).contains(rubric);
    assertThat(repository.latestPlatformRunRubric(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)).isEmpty();
  }

  @Test
  void createPlatformThrowsWhenInstitutionalVersionsAreMissing() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    when(jdbc.update(
            anyString(),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(),
            any(),
            any(UUID.class),
            any(UUID.class),
            any(UUID.class)))
        .thenReturn(0);
    assertThatThrownBy(
            () ->
                repository.createPlatform(
                    new CalibrationRunRepository.CalibrationTarget(
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
                    UUID.randomUUID()))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value())
            .isEqualTo("LLM_INSTITUTIONAL_RESOURCES_NOT_PUBLISHED:409"));
  }

  @Test
  void createPlatformReturnsExistingRunWhenIdempotencyKeyMatches() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    CalibrationRunRepository.Run expected =
        new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(UUID.randomUUID(), null, "PLATFORM"),
        new CalibrationRunRepository.RunProgress("QUEUED", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", Instant.now(), null, null, null, null));
    UUID key = UUID.randomUUID();
    when(jdbc.query(contains("r.idempotency_key=?"), any(RowMapper.class), eq(key), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)))
        .thenAnswer(runRows(expected, 1));

    CalibrationRunRepository.Run result =
        repository.createPlatform(
            new CalibrationRunRepository.CalibrationTarget(
                expected.rubricVersionId(), expected.goldenSetVersionId(), expected.modelDeploymentId()),
            key,
            UUID.randomUUID());

    assertThat(result).isEqualTo(expected);
  }

  @Test
  void claimNextQueuedClaimsTheFirstAvailableRun() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    CalibrationRunRepository.Run expected =
        new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(UUID.randomUUID(), UUID.randomUUID(), "COURSE"),
        new CalibrationRunRepository.RunProgress("RUNNING", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", Instant.now(), null, null, null, null));
    when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(runRows(expected, 1));
    assertThat(repository.claimNextQueued()).contains(expected);
    when(jdbc.query(anyString(), any(RowMapper.class))).thenReturn(List.of());
    assertThat(repository.claimNextQueued()).isEmpty();
  }

  @Test
  void findLocatesARunByCourseAndId() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    CalibrationRunRepository.Run expected = run();
    when(jdbc.query(
            contains("where r.course_id=? and r.id=?"),
            any(RowMapper.class),
            any(UUID.class),
            any(UUID.class)))
        .thenAnswer(runRows(expected, 1));
    assertThat(repository.find(expected.courseId(), expected.id())).contains(expected);
    when(jdbc.query(
            contains("where r.course_id=? and r.id=?"),
            any(RowMapper.class),
            any(UUID.class),
            any(UUID.class)))
        .thenReturn(List.of());
    assertThat(repository.find(expected.courseId(), expected.id())).isEmpty();
  }

  @Test
  void byIdReturnsARunWhenPresent() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    CalibrationRunRepository.Run expected = run();
    when(jdbc.query(contains("where r.id=?"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(runRows(expected, 1));
    assertThat(repository.byId(expected.id())).contains(expected);
    when(jdbc.query(contains("where r.id=?"), any(RowMapper.class), any(UUID.class)))
        .thenReturn(List.of());
    assertThat(repository.byId(expected.id())).isEmpty();
  }

  @Test
  void listsRunsForACourse() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    CalibrationRunRepository.Run expected = run();
    when(jdbc.query(
            contains("where r.course_id=? order by r.created_at desc"),
            any(RowMapper.class),
            any(UUID.class)))
        .thenAnswer(runRows(expected, 1));
    assertThat(repository.list(expected.courseId())).containsExactly(expected);
  }

  @Test
  void listsPlatformRuns() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    CalibrationRunRepository.Run expected = run();
    when(jdbc.query(contains("where r.stage='PLATFORM'"), any(RowMapper.class), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)))
        .thenAnswer(runRows(expected, 1));
    assertThat(repository.listPlatform(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)).containsExactly(expected);
  }

  @Test
  void listsAPageOfPlatformRuns() throws SQLException {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    CalibrationRunRepository.Run expected = run();
    when(jdbc.query(contains("limit ? offset ?"), any(RowMapper.class), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID), eq(5), eq(10L)))
        .thenAnswer(runRows(expected, 1));
    assertThat(repository.listPlatform(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, 5, 10L)).containsExactly(expected);
  }

  @Test
  void countsPlatformRuns() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    when(jdbc.queryForObject(contains("stage='PLATFORM'"), eq(Long.class), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(7L);
    assertThat(repository.countPlatform(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)).isEqualTo(7L);
    when(jdbc.queryForObject(contains("stage='PLATFORM'"), eq(Long.class), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(null);
    assertThat(repository.countPlatform(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)).isZero();
  }

  @Test
  void stabilityGroupsMapsGroupsAndTheirNestedRuns() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID course = UUID.randomUUID(), groupId = UUID.randomUUID();
    CalibrationRunRepository.Run nested = run();
    ResultSet groupRs = mock(ResultSet.class);
    when(groupRs.getObject("id", UUID.class)).thenReturn(groupId);
    when(groupRs.getString("state")).thenReturn("RUNNING");
    when(groupRs.getBigDecimal("mae_spread")).thenReturn(BigDecimal.ONE);
    when(groupRs.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.now()));
    when(groupRs.getTimestamp("finished_at")).thenReturn(null, Timestamp.from(Instant.now()));
    when(jdbc.query(
            contains("state,mae_spread,created_at,finished_at"),
            any(RowMapper.class),
            any(UUID.class)))
        .thenAnswer(rows(groupRs, 2));
    when(jdbc.query(
            contains("where r.stability_group_id=?"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(runRows(nested, 1));

    var groups = repository.stabilityGroups(course);

    assertThat(groups).hasSize(2);
    assertThat(groups.get(0).id()).isEqualTo(groupId);
    assertThat(groups.get(0).runs()).hasSize(1);
    assertThat(groups.get(0).finishedAt()).isNull();
    assertThat(groups.get(1).finishedAt()).isNotNull();
  }

  @Test
  void profileReturnsTheInstitutionalReference() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID golden = UUID.randomUUID(), rubric = UUID.randomUUID();
    ResultSet profileRs = mock(ResultSet.class);
    when(profileRs.getObject("golden_set_version_id", UUID.class)).thenReturn(golden);
    when(profileRs.getObject("rubric_version_id", UUID.class)).thenReturn(rubric);
    when(profileRs.getTimestamp("configured_at")).thenReturn(Timestamp.from(Instant.now()));
    when(jdbc.query(contains("from llm.institutional_calibration_profiles"), any(RowMapper.class), eq(TestOrganization.ID)))
        .thenAnswer(rows(profileRs, 1));
    var profile = repository.profile(TestOrganization.ID);
    assertThat(profile).isPresent();
    assertThat(profile.get().goldenSetVersionId()).isEqualTo(golden);
    assertThat(profile.get().rubricVersionId()).isEqualTo(rubric);

    when(jdbc.query(contains("from llm.institutional_calibration_profiles"), any(RowMapper.class), eq(TestOrganization.ID)))
        .thenReturn(List.of());
    assertThat(repository.profile(TestOrganization.ID)).isEmpty();
  }

  @Test
  void profileRequiresPublishedPlatformVersions() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID golden = UUID.randomUUID(), rubric = UUID.randomUUID(), actor = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(golden), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID), eq(rubric), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)))
        .thenReturn(null);
    assertThatThrownBy(() -> repository.profile(TestOrganization.ID, golden, rubric, actor))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value())
            .isEqualTo("LLM_INSTITUTIONAL_RESOURCES_NOT_PUBLISHED:409"));

    when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(golden), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID), eq(rubric), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(0);
    assertThatThrownBy(() -> repository.profile(TestOrganization.ID, golden, rubric, actor))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value())
            .isEqualTo("LLM_INSTITUTIONAL_RESOURCES_NOT_PUBLISHED:409"));

    when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(golden), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID), eq(rubric), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(1);
    repository.profile(TestOrganization.ID, golden, rubric, actor);
    verify(jdbc).update(anyString(), eq(TestOrganization.ID), eq(golden), eq(rubric), eq(actor));
  }

  @Test
  void executionBuildsTheFullContext() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID runId = UUID.randomUUID(), caseId = UUID.randomUUID();
    CalibrationRunRepository.Run run =
        new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(runId, UUID.randomUUID(), "COURSE"),
        new CalibrationRunRepository.RunProgress("RUNNING", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", Instant.now(), null, null, null, null));
    when(jdbc.query(contains("where r.id=?"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(runRows(run, 1));

    UUID deploymentId = UUID.randomUUID(), credentialId = UUID.randomUUID();
    ResultSet deploymentRs = mock(ResultSet.class);
    when(deploymentRs.getObject("id", UUID.class)).thenReturn(deploymentId);
    when(deploymentRs.getObject("credential_id", UUID.class)).thenReturn(credentialId);
    when(deploymentRs.getString("provider_key")).thenReturn("openai-compatible");
    when(deploymentRs.getString("model_id")).thenReturn("gpt-4o-mini");
    when(jdbc.query(
            contains("from llm.model_deployments d"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(rows(deploymentRs, 1));

    doAnswer(
            invocation -> {
              RowCallbackHandler handler = invocation.getArgument(1);
              ResultSet dimensionRs = mock(ResultSet.class);
              when(dimensionRs.getString("dimension_key")).thenReturn("AUTONOMY");
              when(dimensionRs.getBigDecimal("weight")).thenReturn(BigDecimal.valueOf(20));
              when(dimensionRs.getString("criterion")).thenReturn("Evidencia de autonomía");
              when(dimensionRs.getString("anchors")).thenReturn("alto/medio/bajo");
              handler.processRow(dimensionRs);
              return null;
            })
        .when(jdbc)
        .query(
            contains("from llm.rubric_dimension_v2"),
            any(RowCallbackHandler.class),
            any(UUID.class));

    ResultSet caseRs = mock(ResultSet.class);
    when(caseRs.getObject("id", UUID.class)).thenReturn(caseId);
    when(caseRs.getString("transcript")).thenReturn("{\"role\":\"TUTOR\"}");
    when(caseRs.getString("challenge_context")).thenReturn("{\"topic\":\"colas\"}");
    when(caseRs.getString("reference_scores"))
        .thenReturn(
            "{\"AUTONOMY\":85,\"CLARITY\":80,\"PROGRESSION\":90,\"COMPLIANCE\":75,\"EFFICIENCY\":70}");
    when(jdbc.query(contains("from llm.golden_set_cases"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(rows(caseRs, 1));

    when(jdbc.query(contains("select calibration_seed"), any(RowMapper.class), any(UUID.class)))
        .thenReturn(List.of(123L));

    var execution = repository.execution(runId);

    assertThat(execution.run()).isEqualTo(run);
    assertThat(execution.deployment().id()).isEqualTo(deploymentId);
    assertThat(execution.deployment().modelId()).isEqualTo("gpt-4o-mini");
    assertThat(execution.weights()).containsEntry(Dimension.AUTONOMY, 20);
    assertThat(execution.rubric()).contains("AUTONOMY").contains("peso 20");
    assertThat(execution.cases()).hasSize(1);
    assertThat(execution.cases().get(0).id()).isEqualTo(caseId);
    assertThat(execution.cases().get(0).humanScores()).containsEntry(Dimension.AUTONOMY, 85);
    assertThat(execution.seed()).isEqualTo(123L);
  }

  @Test
  void executionRebuildsWithANullSeedWhenNoneWasPersisted() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    CalibrationRunRepository.Run run =
        new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(UUID.randomUUID(), UUID.randomUUID(), "COURSE"),
        new CalibrationRunRepository.RunProgress("RUNNING", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", Instant.now(), null, null, null, null));
    when(jdbc.query(contains("where r.id=?"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(runRows(run, 1));
    ResultSet deploymentRs = stubDeployment();
    when(jdbc.query(
            contains("from llm.model_deployments d"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(rows(deploymentRs, 1));
    doAnswer(
            invocation -> {
              RowCallbackHandler handler = invocation.getArgument(1);
              ResultSet dimensionRs = mock(ResultSet.class);
              when(dimensionRs.getString("dimension_key")).thenReturn("AUTONOMY");
              when(dimensionRs.getBigDecimal("weight")).thenReturn(BigDecimal.valueOf(20));
              when(dimensionRs.getString("criterion")).thenReturn("Evidencia de autonomía");
              when(dimensionRs.getString("anchors")).thenReturn("alto/medio/bajo");
              handler.processRow(dimensionRs);
              return null;
            })
        .when(jdbc)
        .query(
            contains("from llm.rubric_dimension_v2"),
            any(RowCallbackHandler.class),
            any(UUID.class));
    ResultSet caseRs = mock(ResultSet.class);
    when(caseRs.getObject("id", UUID.class)).thenReturn(UUID.randomUUID());
    when(caseRs.getString("transcript")).thenReturn("{\"role\":\"TUTOR\"}");
    when(caseRs.getString("challenge_context")).thenReturn("{\"topic\":\"colas\"}");
    when(caseRs.getString("reference_scores"))
        .thenReturn(
            "{\"AUTONOMY\":85,\"CLARITY\":80,\"PROGRESSION\":90,\"COMPLIANCE\":75,\"EFFICIENCY\":70}");
    when(jdbc.query(contains("from llm.golden_set_cases"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(rows(caseRs, 1));
    when(jdbc.query(contains("select calibration_seed"), any(RowMapper.class), any(UUID.class)))
        .thenReturn(List.of());

    assertThat(repository.execution(run.id()).seed()).isNull();
  }

  @Test
  void executionRejectsANonRunningRun() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    CalibrationRunRepository.Run run =
        new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(UUID.randomUUID(), UUID.randomUUID(), "COURSE"),
        new CalibrationRunRepository.RunProgress("QUEUED", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", Instant.now(), null, null, null, null));
    when(jdbc.query(contains("where r.id=?"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(runRows(run, 1));
    assertThatThrownBy(() -> repository.execution(run.id()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void executionRejectsARunWithoutAnActiveCredential() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    CalibrationRunRepository.Run run =
        new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(UUID.randomUUID(), UUID.randomUUID(), "COURSE"),
        new CalibrationRunRepository.RunProgress("RUNNING", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", Instant.now(), null, null, null, null));
    when(jdbc.query(contains("where r.id=?"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(runRows(run, 1));
    when(jdbc.query(
            contains("from llm.model_deployments d"), any(RowMapper.class), any(UUID.class)))
        .thenReturn(List.of());
    assertThatThrownBy(() -> repository.execution(run.id()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void executionRejectsAGoldenSetWithoutCases() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    CalibrationRunRepository.Run run =
        new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(UUID.randomUUID(), UUID.randomUUID(), "COURSE"),
        new CalibrationRunRepository.RunProgress("RUNNING", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", Instant.now(), null, null, null, null));
    when(jdbc.query(contains("where r.id=?"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(runRows(run, 1));
    ResultSet deploymentRs = stubDeployment();
    when(jdbc.query(
            contains("from llm.model_deployments d"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(rows(deploymentRs, 1));
    doAnswer(
            invocation -> {
              RowCallbackHandler handler = invocation.getArgument(1);
              ResultSet dimensionRs = mock(ResultSet.class);
              when(dimensionRs.getString("dimension_key")).thenReturn("AUTONOMY");
              when(dimensionRs.getBigDecimal("weight")).thenReturn(BigDecimal.valueOf(20));
              when(dimensionRs.getString("criterion")).thenReturn("Evidencia de autonomía");
              when(dimensionRs.getString("anchors")).thenReturn("alto/medio/bajo");
              handler.processRow(dimensionRs);
              return null;
            })
        .when(jdbc)
        .query(
            contains("from llm.rubric_dimension_v2"),
            any(RowCallbackHandler.class),
            any(UUID.class));
    when(jdbc.query(contains("from llm.golden_set_cases"), any(RowMapper.class), any(UUID.class)))
        .thenReturn(List.of());

    assertThatThrownBy(() -> repository.execution(run.id()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void executionRejectsCorruptedGoldenSetData() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new CalibrationRunRepository(jdbc, json, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    CalibrationRunRepository.Run run =
        new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(UUID.randomUUID(), UUID.randomUUID(), "COURSE"),
        new CalibrationRunRepository.RunProgress("RUNNING", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", Instant.now(), null, null, null, null));
    when(jdbc.query(contains("where r.id=?"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(runRows(run, 1));
    ResultSet deploymentRs = stubDeployment();
    when(jdbc.query(
            contains("from llm.model_deployments d"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(rows(deploymentRs, 1));
    doAnswer(
            invocation -> {
              RowCallbackHandler handler = invocation.getArgument(1);
              ResultSet dimensionRs = mock(ResultSet.class);
              when(dimensionRs.getString("dimension_key")).thenReturn("AUTONOMY");
              when(dimensionRs.getBigDecimal("weight")).thenReturn(BigDecimal.valueOf(20));
              when(dimensionRs.getString("criterion")).thenReturn("Evidencia de autonomía");
              when(dimensionRs.getString("anchors")).thenReturn("alto/medio/bajo");
              handler.processRow(dimensionRs);
              return null;
            })
        .when(jdbc)
        .query(
            contains("from llm.rubric_dimension_v2"),
            any(RowCallbackHandler.class),
            any(UUID.class));
    ResultSet caseRs = mock(ResultSet.class);
    when(caseRs.getObject("id", UUID.class)).thenReturn(UUID.randomUUID());
    when(caseRs.getString("transcript")).thenReturn("not-json");
    when(caseRs.getString("challenge_context")).thenReturn("{\"topic\":\"colas\"}");
    when(caseRs.getString("reference_scores"))
        .thenReturn(
            "{\"AUTONOMY\":85,\"CLARITY\":80,\"PROGRESSION\":90,\"COMPLIANCE\":75,\"EFFICIENCY\":70}");
    when(jdbc.query(contains("from llm.golden_set_cases"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(rows(caseRs, 1));

    assertThatThrownBy(() -> repository.execution(run.id()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Datos de calibración inválidos");
  }

  private ResultSet stubDeployment() throws SQLException {
    ResultSet deploymentRs = mock(ResultSet.class);
    when(deploymentRs.getObject("id", UUID.class)).thenReturn(UUID.randomUUID());
    when(deploymentRs.getObject("credential_id", UUID.class)).thenReturn(UUID.randomUUID());
    when(deploymentRs.getString("provider_key")).thenReturn("openai-compatible");
    when(deploymentRs.getString("model_id")).thenReturn("gpt-4o-mini");
    return deploymentRs;
  }
}
