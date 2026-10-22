package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyOverridePort;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Adaptador JDBC que encuentra las asignaciones con modelos de keys personales. */
@Repository
public class PersonalKeyOverrideRepository implements PersonalKeyOverridePort {
  /** Las cinco ubicaciones posibles de un modelo de key personal. */
  private static final String FIND_SQL = """
      select place, course_cohort_id, function, deployment_id, owner_user_id, kind from (
        select 'COURSE_PRINCIPAL' place, f.course_cohort_id, f.function, d.id deployment_id, c.owner_user_id,
               coalesce(d.capabilities->>'kind','chat') kind
        from llm.course_function_model_config f join llm.model_deployments d on d.id = f.model_deployment_id
        join llm.provider_credentials c on c.id = d.credential_id where c.scope = 'USER'
        union all
        select 'COURSE_PREVIOUS', f.course_cohort_id, f.function, d.id, c.owner_user_id,
               coalesce(d.capabilities->>'kind','chat')
        from llm.course_function_model_config f join llm.model_deployments d on d.id = f.previous_model_deployment_id
        join llm.provider_credentials c on c.id = d.credential_id where c.scope = 'USER'
        union all
        select 'COURSE_BACKUP', b.course_cohort_id, b.function, d.id, c.owner_user_id,
               coalesce(d.capabilities->>'kind','chat')
        from llm.course_function_model_backups b join llm.model_deployments d on d.id = b.model_deployment_id
        join llm.provider_credentials c on c.id = d.credential_id where c.scope = 'USER'
        union all
        select 'GLOBAL', null, f.function, d.id, c.owner_user_id, coalesce(d.capabilities->>'kind','chat')
        from llm.function_model_config f join llm.model_deployments d on d.id = f.model_deployment_id
        join llm.provider_credentials c on c.id = d.credential_id where c.scope = 'USER'
        union all
        select 'GLOBAL', null, b.function, d.id, c.owner_user_id, coalesce(d.capabilities->>'kind','chat')
        from llm.function_model_backups b join llm.model_deployments d on d.id = b.model_deployment_id
        join llm.provider_credentials c on c.id = d.credential_id where c.scope = 'USER'
      ) personal order by place, course_cohort_id, function
      """;

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio */
  public PersonalKeyOverrideRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<PersonalOverride> find() {
    return jdbc.query(FIND_SQL, (rs, row) -> new PersonalOverride(Place.valueOf(rs.getString("place")),
        rs.getObject("course_cohort_id", UUID.class), rs.getString("function"),
        rs.getObject("deployment_id", UUID.class), rs.getObject("owner_user_id", UUID.class),
        rs.getString("kind").toLowerCase(Locale.ROOT)));
  }

  /** {@inheritDoc} */
  @Override
  public boolean clearPrevious(UUID course, String function) {
    return jdbc.update("update llm.course_function_model_config set previous_model_deployment_id=null"
        + " where course_cohort_id=? and function=? and previous_model_deployment_id is not null",
        course, function) > 0;
  }

  /** {@inheritDoc} */
  @Override
  public boolean deleteBackup(UUID course, String function, UUID deploymentId) {
    return jdbc.update("delete from llm.course_function_model_backups"
        + " where course_cohort_id=? and function=? and model_deployment_id=?", course, function, deploymentId) > 0;
  }
}
