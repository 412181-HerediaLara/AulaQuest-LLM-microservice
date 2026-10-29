package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationAppeal;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreSnapshot;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class EvaluationOrganizationScopeRepositoryTest {

  @Test
  @SuppressWarnings("unchecked")
  void appealInsertRequiresItsPublishedParentInTheActiveOrganization() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    OrganizationScopeContext scope = new OrganizationScopeContext("on");
    EvaluationAppealRepository repository = new EvaluationAppealRepository(jdbc, scope);
    UUID organization = UUID.randomUUID();
    EvaluationAppeal appeal = appeal();
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);

    Optional<EvaluationAppeal> inserted;
    try (var binding = scope.bindRequest("user", organization.toString())) {
      inserted = repository.insert(appeal);
    }

    assertThat(inserted).isEmpty();
    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).update(sql.capture(), parameters.capture());
    assertThat(sql.getValue())
        .contains("p.organization_id is not distinct from coalesce(?::uuid, p.organization_id)")
        .contains("p.attempt_id = ?")
        .contains("p.course_cohort_id = ?")
        .contains("p.learner_id = ?");
    assertThat(parameters.getValue()).contains(organization);
  }

  @Test
  @SuppressWarnings("unchecked")
  void correctionReadsAndWritesAreScopedThroughThePublishedEvaluation() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    OrganizationScopeContext scope = new OrganizationScopeContext("on");
    EvaluationCorrectionRepository repository =
        new EvaluationCorrectionRepository(jdbc, new ObjectMapper(), scope);
    UUID organization = UUID.randomUUID();
    EvaluationCorrection correction = correction();
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);

    try (var binding = scope.bindRequest("user", organization.toString())) {
      assertThat(repository.insert(correction)).isEmpty();
      repository.lock(correction.target().evaluationId());
    }

    ArgumentCaptor<String> insertSql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> insertParameters = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).update(insertSql.capture(), insertParameters.capture());
    assertThat(insertSql.getValue())
        .contains("p.organization_id is not distinct from coalesce(?::uuid, p.organization_id)")
        .contains("p.attempt_id = ?")
        .contains("p.course_cohort_id = ?")
        .contains("p.learner_id = ?");
    assertThat(insertParameters.getValue()).contains(organization);
    verify(jdbc)
        .query(
            org.mockito.ArgumentMatchers.contains("organization_id is not distinct from coalesce(?::uuid, organization_id) for update"),
            any(RowMapper.class),
            eq(correction.target().evaluationId()),
            eq(organization));
  }

  private static EvaluationAppeal appeal() {
    return new EvaluationAppeal(
        UUID.randomUUID(),
        UUID.randomUUID(),
        new EvaluationAppeal.Owner(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        "Review this score",
        Instant.parse("2026-10-21T12:00:00Z"));
  }

  private static EvaluationCorrection correction() {
    return new EvaluationCorrection(
        UUID.randomUUID(),
        new EvaluationCorrection.Target(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new EvaluationCorrection.Decision(
            null,
            UUID.randomUUID(),
            CorrectionOrigin.AUDIT_SAMPLE,
            CorrectionOutcome.CORRECTED,
            "Correct the published score"),
        new ScoreSnapshot(60, Map.of("quality", 60)),
        new ScoreSnapshot(70, Map.of("quality", 70)),
        Instant.parse("2026-10-21T12:00:00Z"));
  }
}
