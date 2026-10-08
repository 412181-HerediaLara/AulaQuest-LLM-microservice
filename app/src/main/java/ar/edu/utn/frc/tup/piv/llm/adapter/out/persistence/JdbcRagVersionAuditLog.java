package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@link RagVersionAuditPort} sobre {@code llm.rag_version_transitions} (V76). */
@Repository
public class JdbcRagVersionAuditLog implements RagVersionAuditPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio */
  public JdbcRagVersionAuditLog(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Inserta la transición; participa de la transacción en curso.
   * @param transition transición a registrar */
  @Override
  public void record(Transition transition) {
    jdbc.update(
        "insert into llm.rag_version_transitions (course_cohort_id, document_id, content_id,"
            + " version, from_state, to_state, actor_user_id, reason, request_id, traceparent)"
            + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        transition.version().courseCohortId(),
        transition.version().documentId(),
        transition.version().contentId(),
        transition.version().version(),
        tag(transition.from()),
        tag(transition.to()),
        transition.actor().userId(),
        transition.reason(),
        transition.actor().requestId(),
        transition.actor().traceparent());
  }

  /** @param courseCohortId cohorte propietaria
   * @param contentId identidad del material en Tema 02
   * @return las transiciones del material, de la más vieja a la más nueva */
  @Override
  public List<Recorded> findByMaterial(UUID courseCohortId, String contentId) {
    return jdbc.query(
        "select document_id, content_id, version, from_state, to_state, actor_user_id, reason,"
            + " request_id, traceparent, created_at from llm.rag_version_transitions"
            + " where course_cohort_id = ? and content_id = ? order by seq",
        (rs, row) ->
            new Recorded(
                new Transition(
                    new VersionRef(
                        courseCohortId,
                        rs.getObject("document_id", UUID.class),
                        rs.getString("content_id"),
                        rs.getInt("version")),
                    state(rs.getString("from_state")),
                    state(rs.getString("to_state")),
                    new Actor(
                        rs.getObject("actor_user_id", UUID.class),
                        rs.getString("request_id"),
                        rs.getString("traceparent")),
                    rs.getString("reason")),
                rs.getObject("created_at", OffsetDateTime.class)),
        courseCohortId,
        contentId);
  }

  private static String tag(MaterialVersionState state) {
    return state == null ? null : state.name().toLowerCase(Locale.ROOT);
  }

  private static MaterialVersionState state(String tag) {
    return tag == null ? null : MaterialVersionState.valueOf(tag.toUpperCase(Locale.ROOT));
  }
}
