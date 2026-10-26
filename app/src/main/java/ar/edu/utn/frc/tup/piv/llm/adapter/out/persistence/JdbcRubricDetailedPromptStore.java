package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ApprovedEvaluatorPromptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricDetailedPromptPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC del prompt detallado aprobado en {@code rubric_version_v2}. Solo
 * escribe borradores: una versión publicada es inmutable por trigger. */
@Repository
@DetailedPromptEnabled
public class JdbcRubricDetailedPromptStore
    implements RubricDetailedPromptPort, ApprovedEvaluatorPromptPort {
  /** Versiones de rúbrica del curso (cualquier alcance). */
  private static final String OF_COURSE = " from llm.rubric_version_v2 v join llm.rubric_families f"
      + " on f.id = v.family_id where f.course_id = ? and v.id = ?";

  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC a la base propia del servicio */
  public JdbcRubricDetailedPromptStore(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<String> stateOf(UUID courseId, UUID versionId) {
    return jdbc.query("select v.state::text as state" + OF_COURSE, (rs, row) -> rs.getString("state"),
        courseId, versionId).stream().findFirst();
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<ApprovedDetailedPrompt> find(UUID courseId, UUID versionId) {
    return jdbc.query("select v.id, v.detailed_prompt, v.detailed_prompt_origin, v.detailed_prompt_generator_version,"
            + " v.detailed_prompt_approved_by, v.detailed_prompt_approved_at" + OF_COURSE
            + " and v.detailed_prompt is not null",
        (rs, row) -> new ApprovedDetailedPrompt(rs.getObject("id", UUID.class), rs.getString("detailed_prompt"),
            rs.getString("detailed_prompt_origin"), rs.getString("detailed_prompt_generator_version"),
            new ApprovedDetailedPrompt.Approval(rs.getObject("detailed_prompt_approved_by", UUID.class),
                rs.getObject("detailed_prompt_approved_at", OffsetDateTime.class).toInstant())),
        courseId, versionId).stream().findFirst();
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<String> approvedPromptOf(UUID rubricVersionId) {
    return jdbc.query("select detailed_prompt from llm.rubric_version_v2 where id = ?"
            + " and detailed_prompt is not null",
        (rs, row) -> rs.getString("detailed_prompt"), rubricVersionId).stream().findFirst();
  }

  /** {@inheritDoc}. */
  @Override
  public boolean approve(UUID courseId, ApprovedDetailedPrompt prompt) {
    return jdbc.update("""
        update llm.rubric_version_v2 v
        set detailed_prompt = ?, detailed_prompt_origin = ?, detailed_prompt_generator_version = ?,
            detailed_prompt_approved_by = ?, detailed_prompt_approved_at = ?
        from llm.rubric_families f
        where v.family_id = f.id and f.course_id = ? and v.id = ? and v.state = 'DRAFT'
        """,
        prompt.detailedPrompt(), prompt.origin(), prompt.generatorVersion(), prompt.approval().approvedBy(),
        Timestamp.from(prompt.approval().approvedAt()), courseId, prompt.rubricVersionId()) == 1;
  }
}
