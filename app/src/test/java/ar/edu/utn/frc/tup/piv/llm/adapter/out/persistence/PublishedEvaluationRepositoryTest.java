package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository.DimensionRow;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository.EvaluationRow;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.support.FixedOrganizationScope;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class PublishedEvaluationRepositoryTest {

  private JdbcTemplate jdbc;
  private PublishedEvaluationRepository repository;

  @BeforeEach
  void setUp() {
    jdbc = mock(JdbcTemplate.class);
    repository = new PublishedEvaluationRepository(jdbc, new FixedOrganizationScope());
    headerInsertReturns(1);
  }

  private void headerInsertReturns(int rows) {
    when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(rows);
  }

  @Test
  void append_insertsHeaderAndAllDimensions() {
    UUID evaluationId = UUID.randomUUID();
    UUID attemptId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    UUID learnerId = UUID.randomUUID();
    UUID rubricVersionId = UUID.randomUUID();
    Instant createdAt = Instant.parse("2026-10-02T10:00:00Z");

    List<DimensionRow> dimensions = List.of(
        new DimensionRow(UUID.randomUUID(), "clarity", "Claridad", new java.math.BigDecimal("40"), 1, 85),
        new DimensionRow(UUID.randomUUID(), "accuracy", "Exactitud", new java.math.BigDecimal("60"), 2, 90));

    EvaluationRow row = PublishedEvaluationRows.flat(
        evaluationId,
        attemptId,
        cohortId,
        learnerId,
        rubricVersionId,
        "MODULAR_CUSTOM",
        "openai",
        "gpt-4o",
        "v1",
        "v1",
        "a".repeat(64),
        88,
        createdAt,
        dimensions);

    assertThat(repository.append(row)).contains(evaluationId);

    // Verify evaluation header insertion
    verify(jdbc).update(
        anyString(),
        eq(evaluationId),
        eq(attemptId),
        eq(cohortId),
        eq(learnerId),
        eq(rubricVersionId),
        eq("MODULAR_CUSTOM"),
        eq("openai"),
        eq("gpt-4o"),
        eq("v1"),
        eq("v1"),
        eq("a".repeat(64)),
        eq(88),
        eq(Timestamp.from(createdAt)),
        isNull(),
        isNull(),
        isNull(),
        isNull(),
        eq(TestOrganization.ID),
        isNull());

    // Verify 2 dimension insertions: 8 placeholders, the evaluation id only in the WHERE
    verify(jdbc, times(2)).update(
        anyString(),
        any(UUID.class),
        anyString(),
        anyString(),
        any(java.math.BigDecimal.class),
        any(Integer.class),
        any(Integer.class),
        eq(evaluationId),
        eq(TestOrganization.ID));
  }

  @Test
  void append_passesTheCalibrationRunToTheHeaderWhenGiven() {
    UUID calibrationRun = UUID.randomUUID();
    EvaluationRow row = PublishedEvaluationRows.flat(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), "DEFAULT_INSTITUTIONAL", "anthropic", "claude-3-5-sonnet",
        null, null, "b".repeat(64), 75, Instant.parse("2026-10-02T10:00:00Z"), List.of());

    assertThat(repository.append(row, null, calibrationRun)).isPresent();

    verify(jdbc).update(
        anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
        any(), any(), any(), any(), any(), any(), eq(TestOrganization.ID), eq(calibrationRun));
  }

  @Test
  void append_handlesNullIdAndDefaults() {
    UUID attemptId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    UUID learnerId = UUID.randomUUID();
    UUID rubricVersionId = UUID.randomUUID();

    EvaluationRow row = PublishedEvaluationRows.flat(
        null,
        attemptId,
        cohortId,
        learnerId,
        rubricVersionId,
        "DEFAULT_INSTITUTIONAL",
        "anthropic",
        "claude-3-5-sonnet",
        null,
        null,
        "b".repeat(64),
        75,
        null,
        null);

    UUID generatedId = repository.append(row).orElseThrow();

    verify(jdbc).update(
        anyString(),
        eq(generatedId),
        eq(attemptId),
        eq(cohortId),
        eq(learnerId),
        eq(rubricVersionId),
        eq("DEFAULT_INSTITUTIONAL"),
        eq("anthropic"),
        eq("claude-3-5-sonnet"),
        eq(""),
        eq(""),
        eq("b".repeat(64)),
        eq(75),
        any(Timestamp.class),
        isNull(),
        isNull(),
        isNull(),
        isNull(),
        eq(TestOrganization.ID),
        isNull());
  }

  @Test
  void findByAttempt_returnsEvaluationWithDimensionsWhenFound() throws SQLException {
    UUID attemptId = UUID.randomUUID();
    UUID evaluationId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    UUID learnerId = UUID.randomUUID();
    UUID rubricVersionId = UUID.randomUUID();
    Timestamp createdAt = Timestamp.from(Instant.now());

    ResultSet rsEvaluation = mock(ResultSet.class);
    when(rsEvaluation.getObject("id", UUID.class)).thenReturn(evaluationId);
    when(rsEvaluation.getObject("attempt_id", UUID.class)).thenReturn(attemptId);
    when(rsEvaluation.getObject("course_cohort_id", UUID.class)).thenReturn(cohortId);
    when(rsEvaluation.getObject("learner_id", UUID.class)).thenReturn(learnerId);
    when(rsEvaluation.getObject("rubric_version_id", UUID.class)).thenReturn(rubricVersionId);
    when(rsEvaluation.getString("rubric_kind")).thenReturn("MODULAR_CUSTOM");
    when(rsEvaluation.getString("provider")).thenReturn("fake");
    when(rsEvaluation.getString("model_version_id")).thenReturn("mock-model");
    when(rsEvaluation.getString("prompt_version")).thenReturn("p-1");
    when(rsEvaluation.getString("policy_version")).thenReturn("pol-1");
    when(rsEvaluation.getString("evaluated_content_hash")).thenReturn("c".repeat(64));
    when(rsEvaluation.getInt("score")).thenReturn(92);
    when(rsEvaluation.getTimestamp("created_at")).thenReturn(createdAt);
    when(rsEvaluation.getObject("organization_id", UUID.class))
        .thenReturn(TestOrganization.ID);

    ResultSet rsDim = mock(ResultSet.class);
    UUID dimId = UUID.randomUUID();
    when(rsDim.getObject("id", UUID.class)).thenReturn(dimId);
    when(rsDim.getObject("evaluation_id", UUID.class)).thenReturn(evaluationId);
    when(rsDim.getString("dimension_key")).thenReturn("d1");
    when(rsDim.getString("label")).thenReturn("Dim 1");
    when(rsDim.getInt("weight")).thenReturn(100);
    when(rsDim.getInt("display_order")).thenReturn(1);
    when(rsDim.getInt("score")).thenReturn(92);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<RowMapper<EvaluationRow>> evalMapperCaptor = ArgumentCaptor.forClass(RowMapper.class);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<RowMapper<DimensionRow>> dimMapperCaptor = ArgumentCaptor.forClass(RowMapper.class);

    // Mock query execution
    when(jdbc.query(
            anyString(),
            evalMapperCaptor.capture(),
            eq(attemptId),
            eq(TestOrganization.ID)))
        .thenAnswer(invocation -> {
          RowMapper<EvaluationRow> mapper = evalMapperCaptor.getValue();
          return List.of(mapper.mapRow(rsEvaluation, 1));
        });

    when(jdbc.query(
            anyString(),
            dimMapperCaptor.capture(),
            eq(evaluationId),
            eq(TestOrganization.ID)))
        .thenAnswer(invocation -> {
          RowMapper<DimensionRow> mapper = dimMapperCaptor.getValue();
          return List.of(mapper.mapRow(rsDim, 1));
        });

    Optional<EvaluationRow> result = repository.findByAttempt(attemptId);

    assertThat(result).isPresent();
    EvaluationRow found = result.get();
    assertThat(found.id()).isEqualTo(evaluationId);
    assertThat(found.attemptId()).isEqualTo(attemptId);
    assertThat(found.rubricKind()).isEqualTo("MODULAR_CUSTOM");
    assertThat(found.score()).isEqualTo(92);
    assertThat(found.dimensions()).hasSize(1);
    assertThat(found.dimensions().get(0).dimensionKey()).isEqualTo("d1");
    assertThat(found.dimensions().get(0).score()).isEqualTo(92);
  }

  @Test
  void findByAttempt_returnsEmptyWhenNotFound() {
    UUID attemptId = UUID.randomUUID();
    when(jdbc.query(
            anyString(),
            any(RowMapper.class),
            eq(attemptId),
            eq(TestOrganization.ID)))
        .thenReturn(List.of());

    Optional<EvaluationRow> result = repository.findByAttempt(attemptId);
    assertThat(result).isEmpty();
  }

  @Test
  @SuppressWarnings("unchecked")
  void findByAttemptScopesForeignEvaluationsInBothDirections() {
    OrganizationScopeContext scope = new OrganizationScopeContext();
    PublishedEvaluationRepository scopedRepository = new PublishedEvaluationRepository(jdbc, scope);
    UUID organizationA = UUID.randomUUID();
    UUID organizationB = UUID.randomUUID();
    UUID attemptInA = UUID.randomUUID();
    UUID attemptInB = UUID.randomUUID();
    when(jdbc.query(
            anyString(),
            any(RowMapper.class),
            eq(attemptInB),
            eq(organizationA)))
        .thenReturn(List.of());
    when(jdbc.query(
            anyString(),
            any(RowMapper.class),
            eq(attemptInA),
            eq(organizationB)))
        .thenReturn(List.of());

    try (var binding = scope.bindRequest("user", organizationA.toString())) {
      assertThat(scopedRepository.findByAttempt(attemptInB)).isEmpty();
    }
    try (var binding = scope.bindRequest("user", organizationB.toString())) {
      assertThat(scopedRepository.findByAttempt(attemptInA)).isEmpty();
    }

    verify(jdbc)
        .query(
            org.mockito.ArgumentMatchers.contains("WHERE attempt_id = ? AND organization_id is not distinct from coalesce(?::uuid, organization_id)"),
            any(RowMapper.class),
            eq(attemptInB),
            eq(organizationA));
    verify(jdbc)
        .query(
            org.mockito.ArgumentMatchers.contains("WHERE attempt_id = ? AND organization_id is not distinct from coalesce(?::uuid, organization_id)"),
            any(RowMapper.class),
            eq(attemptInA),
            eq(organizationB));
  }

  @Test
  void findByAttemptRequiresOrganizationWhenMultiOrgIsEnabled() {
    OrganizationScopeContext scope = new OrganizationScopeContext();
    PublishedEvaluationRepository scopedRepository = new PublishedEvaluationRepository(jdbc, scope);

    assertThat(org.assertj.core.api.Assertions.catchThrowable(
            () -> scopedRepository.findByAttempt(UUID.randomUUID())))
        .isInstanceOf(OrganizationScopeContext.OrganizationScopeUnavailableException.class);
  }

  @Test
  void append_returnsEmptyAndSkipsDimensionsWhenTheAttemptAlreadyHasAnEvaluation() {
    headerInsertReturns(0);
    EvaluationRow row = PublishedEvaluationRows.flat(
        null, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
        "DEFAULT_INSTITUTIONAL", "fake", "fake-evaluator-v1", "", "", "c".repeat(64), 70, null,
        List.of(new DimensionRow(null, "autonomy", "Autonomía", new java.math.BigDecimal("100"), 1, 70)));

    assertThat(repository.append(row)).isEmpty();

    verify(jdbc, times(0)).update(
        anyString(), any(UUID.class), any(UUID.class), anyString(), anyString(),
        any(java.math.BigDecimal.class), any(Integer.class), any(Integer.class));
  }
}
