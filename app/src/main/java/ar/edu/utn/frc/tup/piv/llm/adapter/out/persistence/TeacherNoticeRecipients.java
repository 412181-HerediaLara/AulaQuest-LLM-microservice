package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Locale;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** A quién avisar: sale de las activaciones de la key personal, que son lo
 * único que tpi-llm sabe de los docentes de un curso (C18). Solo lee. */
@Repository
public class TeacherNoticeRecipients {
  /** Base propia de llm-service. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso a la base de llm-service */
  public TeacherNoticeRecipients(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** @param credentialId key personal
   * @return las activaciones habilitadas que la usan, una por curso y función */
  public List<Holder> usingCredential(UUID credentialId) {
    return jdbc.query("select distinct a.owner_user_id, a.organization_id, a.course_cohort_id, a.function"
        + " from llm.personal_key_course_activation a"
        + " join llm.model_deployments d on d.id=a.model_deployment_id"
        + " where a.enabled and d.credential_id=? and a.owner_user_id is not null",
        (rs, row) -> holder(rs), credentialId);
  }

  /** @param courseId curso
   * @param function función en minúsculas, como la guarda la activación
   * @return el dueño de la activación habilitada o, si no hay, el de la última
   *     desactivada */
  public Optional<UUID> ownerOf(UUID courseId, String function) {
    return jdbc.query("select a.owner_user_id from llm.personal_key_course_activation a"
        + " where a.course_cohort_id=? and a.function=? and a.owner_user_id is not null"
        + " order by a.enabled desc, a.deactivated_at desc nulls first, a.updated_at desc limit 1",
        (rs, row) -> rs.getObject(1, UUID.class), courseId, function).stream().findFirst();
  }

  /** @param organizationId organization of the course
   * @param courseId course
   * @param function policy function
   * @return distinct owners of governed activations */
  public List<UUID> ownersOfPolicy(UUID organizationId, UUID courseId, ModelFunction function) {
    String[] functions = PolicyActivationFunctions.forPolicy(function);
    return jdbc.query("select distinct owner_user_id from (select distinct on (a.function)"
        + " a.function,a.owner_user_id from llm.personal_key_course_activation a"
        + " where a.organization_id=? and a.course_cohort_id=? and a.function in (?,?)"
        + " and a.owner_user_id is not null order by a.function,a.enabled desc,"
        + " a.deactivated_at desc nulls first,a.updated_at desc) owners",
        (rs, row) -> rs.getObject(1, UUID.class), organizationId, courseId, functions[0], functions[1]);
  }

  /** @param organizationId organización
   * @param function función en minúsculas, como la guarda la activación
   * @param enabledOnly solo las activaciones habilitadas; si no, también las
   *     desactivadas (C18)
   * @return los dueños de esa función en la organización, uno por curso */
  public List<Holder> ofFunction(UUID organizationId, String function, boolean enabledOnly) {
    String[] functions = PolicyActivationFunctions.forPolicy(ModelFunction.valueOf(function.toUpperCase(Locale.ROOT)));
    return jdbc.query("select distinct a.owner_user_id, a.organization_id, a.course_cohort_id, a.function"
        + " from llm.personal_key_course_activation a"
        + " where a.organization_id=? and a.function in (?,?) and a.owner_user_id is not null"
        + " and not exists (select 1 from llm.course_function_policy p where p.organization_id=a.organization_id"
        + " and p.course_cohort_id=a.course_cohort_id and p.function=? and p.active)"
        + (enabledOnly ? " and a.enabled" : ""),
        (rs, row) -> holder(rs), organizationId, functions[0], functions[1], function);
  }

  private static Holder holder(java.sql.ResultSet rs) throws java.sql.SQLException {
    return new Holder(rs.getObject("owner_user_id", UUID.class), rs.getObject("organization_id", UUID.class),
        rs.getObject("course_cohort_id", UUID.class), rs.getString("function"));
  }

  /** @param owner docente dueño de la activación
   * @param organization organización de la activación
   * @param course curso
   * @param function función en minúsculas */
  public record Holder(UUID owner, UUID organization, UUID course, String function) { }
}
