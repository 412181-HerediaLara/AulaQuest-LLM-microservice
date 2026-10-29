package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.AppealPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.AppealStatus;
import ar.edu.utn.frc.tup.piv.llm.application.model.AppealSummary;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationAppeal;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationAppealPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Apelaciones sobre evaluaciones publicadas, append-only (US #4424). */
@Repository
public class EvaluationAppealRepository implements EvaluationAppealPort {
  /** Inserta la apelación; una evaluación ya apelada no inserta nada. */
  private static final String INSERT_SQL =
      "insert into llm.evaluation_appeals (id, evaluation_id, attempt_id, course_cohort_id,"
          + " learner_id, reason, created_at)"
          + " select ?, p.id, ?, p.course_cohort_id, p.learner_id, ?, ?"
          + " from llm.published_evaluations p where p.id = ? and p.organization_id"
          + " is not distinct from coalesce(?::uuid, p.organization_id)"
          + " and p.attempt_id = ? and p.course_cohort_id = ? and p.learner_id = ?"
          + " on conflict (evaluation_id) do nothing";

  /** Apelación de una evaluación. */
  private static final String BY_EVALUATION =
      "select a.id, a.evaluation_id, a.attempt_id, a.course_cohort_id, a.learner_id,"
          + " a.reason, a.created_at"
          + " from llm.evaluation_appeals a join llm.published_evaluations p"
          + " on p.id = a.evaluation_id where a.evaluation_id = ? and p.organization_id"
          + " is not distinct from coalesce(?::uuid, p.organization_id)";

  /** Apelaciones del curso con su nota original y el resultado que las resolvió. */
  private static final String LISTING =
      "select a.id, a.evaluation_id, a.attempt_id, a.course_cohort_id, a.learner_id, a.reason,"
          + " a.created_at, p.score::int as score, c.outcome from llm.evaluation_appeals a"
          + " join llm.published_evaluations p on p.id = a.evaluation_id"
          + " left join llm.evaluation_corrections c on c.appeal_id = a.id"
          + " where a.course_cohort_id = ? and p.organization_id is not distinct from coalesce(?::uuid, p.organization_id)";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Contexto de organización validado para la operación. */
  private final OrganizationScopeContext organizationScope;


  /** @param jdbcParam acceso JDBC
   * @param organizationScopeParam contexto de organización de la operación */
  @Autowired
  public EvaluationAppealRepository(
      JdbcTemplate jdbcParam, OrganizationScopeContext organizationScopeParam) {
    this.jdbc = jdbcParam;
    this.organizationScope = organizationScopeParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<EvaluationAppeal> insert(EvaluationAppeal appeal) {
    int inserted =
        jdbc.update(
            INSERT_SQL,
            appeal.id(),
            appeal.owner().attemptId(),
            appeal.reason(),
            Timestamp.from(appeal.createdAt()),
            appeal.evaluationId(),
            organizationScope.organizationFilter(),
            appeal.owner().attemptId(),
            appeal.owner().courseCohortId(),
            appeal.owner().learnerId());
    return inserted > 0 ? Optional.of(appeal) : Optional.empty();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<EvaluationAppeal> findByEvaluation(UUID evaluationId) {
    return jdbc.query(
            BY_EVALUATION,
            (rs, row) -> appeal(rs),
            evaluationId,
            organizationScope.organizationFilter())
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public AppealPage list(UUID courseId, AppealStatus status, int page, int size) {
    String filter = statusFilter(status);
    Integer total =
        jdbc.queryForObject(
            "select count(*) from (" + LISTING + filter + ") u",
            Integer.class,
            courseId,
            organizationScope.organizationFilter());
    List<AppealSummary> items =
        jdbc.query(
            LISTING + filter + " order by a.created_at desc, a.id limit ? offset ?",
            (rs, row) -> summary(rs),
            courseId,
            organizationScope.organizationFilter(),
            size,
            (long) page * size);
    return new AppealPage(items, total == null ? 0 : total, page, size);
  }

  private static String statusFilter(AppealStatus status) {
    if (status == null) {
      return "";
    }
    return switch (status) {
      case OPEN -> " and c.id is null";
      case RESOLVED -> " and c.outcome = 'CORRECTED'";
      case REJECTED -> " and c.outcome = 'UPHELD'";
    };
  }

  private static EvaluationAppeal appeal(ResultSet rs) throws SQLException {
    return new EvaluationAppeal(
        rs.getObject("id", UUID.class),
        rs.getObject("evaluation_id", UUID.class),
        new EvaluationAppeal.Owner(
            rs.getObject("attempt_id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("learner_id", UUID.class)),
        rs.getString("reason"),
        rs.getTimestamp("created_at").toInstant());
  }

  private static AppealSummary summary(ResultSet rs) throws SQLException {
    String outcome = rs.getString("outcome");
    return new AppealSummary(
        appeal(rs),
        AppealStatus.of(outcome == null ? null : CorrectionOutcome.valueOf(outcome)),
        rs.getInt("score"));
  }
}
