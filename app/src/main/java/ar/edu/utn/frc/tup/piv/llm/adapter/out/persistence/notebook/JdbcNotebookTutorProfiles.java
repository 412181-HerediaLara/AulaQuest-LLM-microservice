package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorProfilePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.AnswerLength;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.Depth;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.TeachingStyle;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.Tone;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Perfiles del profesor del cuaderno en PostgreSQL (V279). Toda consulta
 * filtra por organización, curso y alumno; la fila con {@code conversation_id}
 * nulo es el predeterminado del alumno en el curso. */
@Repository
public class JdbcNotebookTutorProfiles implements TutorProfilePort {
  /** Filtro del dueño: organización, curso y alumno. */
  private static final String OWNER = " where organization_id = ? and course_cohort_id = ?"
      + " and learner_id = ?";
  /** La conversación pedida, o el predeterminado si no hay ninguna. */
  private static final String PLACE = " and conversation_id is not distinct from ?";
  /** Columnas y valores de un perfil nuevo. */
  private static final String INSERT = "insert into llm.notebook_tutor_profiles (organization_id,"
      + " course_cohort_id, learner_id, conversation_id, display_name, tone, teaching_style, depth,"
      + " answer_length, instructions) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
  /** Reemplazo del perfil que ya estaba guardado. */
  private static final String REPLACE = " do update set display_name = excluded.display_name,"
      + " tone = excluded.tone, teaching_style = excluded.teaching_style, depth = excluded.depth,"
      + " answer_length = excluded.answer_length, instructions = excluded.instructions,"
      + " updated_at = now()";
  /** Choque con el predeterminado del alumno en el curso. */
  private static final String ON_DEFAULT = " on conflict (organization_id, course_cohort_id, learner_id)"
      + " where conversation_id is null";
  /** Choque con el perfil de la conversación. */
  private static final String ON_CONVERSATION = " on conflict (conversation_id)"
      + " where conversation_id is not null";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param organizationsParam organización del pedido */
  public JdbcNotebookTutorProfiles(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<TutorProfile> find(UUID courseCohortId, UUID learnerId, UUID conversationId) {
    return jdbc.query("select display_name, tone, teaching_style, depth, answer_length, instructions"
        + " from llm.notebook_tutor_profiles" + OWNER + PLACE, (rs, n) -> map(rs),
        organizations.organizationFilter(), courseCohortId, learnerId, conversationId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public void save(UUID courseCohortId, UUID learnerId, UUID conversationId, TutorProfile profile) {
    jdbc.update(INSERT + (conversationId == null ? ON_DEFAULT : ON_CONVERSATION) + REPLACE,
        organizations.organizationForWrite(), courseCohortId, learnerId, conversationId,
        profile.displayName(), profile.tone().name(), profile.teachingStyle().name(), profile.depth().name(),
        profile.answerLength().name(), profile.instructions());
  }

  /** {@inheritDoc} */
  @Override
  public boolean delete(UUID courseCohortId, UUID learnerId, UUID conversationId) {
    return jdbc.update("delete from llm.notebook_tutor_profiles" + OWNER + PLACE,
        organizations.organizationFilter(), courseCohortId, learnerId, conversationId) > 0;
  }

  private static TutorProfile map(ResultSet rs) throws SQLException {
    return new TutorProfile(rs.getString("display_name"), Tone.valueOf(rs.getString("tone")),
        TeachingStyle.valueOf(rs.getString("teaching_style")), Depth.valueOf(rs.getString("depth")),
        AnswerLength.valueOf(rs.getString("answer_length")), rs.getString("instructions"));
  }
}
