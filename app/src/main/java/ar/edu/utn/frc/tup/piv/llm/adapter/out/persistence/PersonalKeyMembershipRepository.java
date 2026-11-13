package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Adaptador JDBC de la baja de activaciones por membresía (V247). */
@Repository
public class PersonalKeyMembershipRepository implements PersonalKeyMembershipPort {
  /** Evento de la baja automática. */
  private static final String EVENT_AUTO_DEACTIVATED = "AUTO_DEACTIVATED";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Avisos in-app al dueño de la activación, o {@code null}. */
  private TeacherNoticePort notices;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio */
  public PersonalKeyMembershipRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** @param noticesParam avisos in-app al dueño de la activación */
  @Autowired(required = false)
  void setNotices(TeacherNoticePort noticesParam) {
    this.notices = noticesParam;
  }

  /** {@inheritDoc} */
  @Transactional
  @Override
  public int deactivateByMembership(UUID owner, UUID course, String cause) {
    return deactivate("a.owner_user_id=? and a.course_cohort_id=?", new Object[] {owner, course}, cause);
  }

  /** {@inheritDoc} */
  @Override
  public List<Enabled> listEnabled() {
    return jdbc.query("select id,organization_id,owner_user_id,course_cohort_id,function"
        + " from llm.personal_key_course_activation where enabled order by course_cohort_id,owner_user_id,function",
        (rs, row) -> new Enabled(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
            rs.getObject("owner_user_id", UUID.class), rs.getObject("course_cohort_id", UUID.class),
            rs.getString("function")));
  }

  /** {@inheritDoc} */
  @Transactional
  @Override
  public boolean deactivateEnabled(UUID id, String cause) {
    return deactivate("a.id in (select x.id from llm.personal_key_course_activation x where x.id=? and x.enabled"
        + " for update skip locked)", new Object[] {id}, cause) > 0;
  }

  // Baja lógica: la fila queda con quién (su dueño), cuándo y por qué, y su evento.
  private int deactivate(String where, Object[] args, String reason) {
    var params = new ArrayList<>();
    params.add(reason);
    params.addAll(List.of(args));
    var closed = jdbc.query("update llm.personal_key_course_activation a set enabled=false,updated_at=now(),"
        + "deactivated_at=now(),deactivated_by=a.owner_user_id,deactivation_reason=?"
        + " where a.enabled and " + where
        + " returning a.organization_id,a.course_cohort_id,a.function,a.owner_user_id,a.model_deployment_id,"
        + "a.deactivated_at",
        (rs, row) -> new Closed(rs.getObject("organization_id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class), rs.getString("function"),
            rs.getObject("owner_user_id", UUID.class), rs.getObject("model_deployment_id", UUID.class),
            rs.getTimestamp("deactivated_at").toInstant()),
        params.toArray());
    closed.forEach(c -> jdbc.update("insert into llm.personal_key_activation_events(event_type,organization_id,"
        + "course_cohort_id,function,owner_user_id,model_deployment_id,actor_user_id,reason)"
        + " values(?,?,?,?,?,?,?,?)", EVENT_AUTO_DEACTIVATED, c.organization(), c.course(), c.function(),
        c.owner(), c.deployment(), c.owner(), reason));
    // Un aviso por activación cerrada (adenda §6.4).
    if (notices != null) {
      closed.forEach(c -> notices.keyAutoDeactivated(c.course(), PersonalKeyUse.parse(c.function()).function(),
          c.owner(), label(reason), c.deactivatedAt()));
    }
    return closed.size();
  }

  // Solo lectura es un cambio de rol; lo demás, dejar el curso.
  private static TeacherNoticePort.AutoDeactivation label(String cause) {
    return "PROFESSOR_READ_ONLY".equals(cause) ? TeacherNoticePort.AutoDeactivation.ROLE_CHANGED
        : TeacherNoticePort.AutoDeactivation.LEFT_COURSE;
  }

  private record Closed(UUID organization, UUID course, String function, UUID owner, UUID deployment,
      Instant deactivatedAt) { }
}
