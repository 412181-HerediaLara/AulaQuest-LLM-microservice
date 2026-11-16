package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiFunctionsReadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Adaptador JDBC de las lecturas del panel de funciones de IA del curso. */
@Repository
public class CourseAiFunctionsReadRepository implements CourseAiFunctionsReadPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio */
  public CourseAiFunctionsReadRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Map<PersonalKeyUse, Terms> termsOf(UUID course, UUID owner) {
    Map<PersonalKeyUse, Terms> terms = new HashMap<>();
    jdbc.query("select function,student_cap_usd,student_cap_period,terms_version,terms_accepted_at"
        + " from llm.personal_key_course_activation where enabled and course_cohort_id=? and owner_user_id=?",
        rs -> {
          Timestamp accepted = rs.getTimestamp("terms_accepted_at");
          // 'embedding' ya es válido en la tabla (V261) pero todavía no es un uso: se omite.
          String function = rs.getString("function");
          var found = new Terms(rs.getBigDecimal("student_cap_usd"), rs.getString("student_cap_period"),
              rs.getString("terms_version"), accepted == null ? null : accepted.toInstant());
          Arrays.stream(PersonalKeyUse.values()).filter(use -> use.wire().equals(function)).findFirst()
              .ifPresent(use -> terms.put(use, found));
        }, course, owner);
    return terms;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<String> ragIndexModel(UUID course) {
    return jdbc.queryForList("select c.embedding_model from llm.rag_chunks c"
        + " join llm.rag_documents d on d.id=c.document_id and d.active"
        + " where d.course_cohort_id=? and c.embedding_model is not null"
        + " group by c.embedding_model order by count(*) desc, c.embedding_model limit 1",
        String.class, course).stream().findFirst();
  }
}
