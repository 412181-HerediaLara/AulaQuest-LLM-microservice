package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalCredentialOrganizationPort;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Adaptador JDBC de las keys personales sin organización. */
@Repository
public class PersonalCredentialOrganizationRepository implements PersonalCredentialOrganizationPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio */
  public PersonalCredentialOrganizationRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<Unassigned> lockUnassigned(int limit, Unassigned after) {
    return jdbc.query(
        "select k.id,k.owner_user_id,k.created_at from llm.provider_credentials k"
            + " where k.scope='USER' and k.organization_id is null and k.state='ACTIVE'"
            + " and not exists (select 1 from llm.personal_key_course_activation a"
            + " join llm.model_deployments d on d.id=a.model_deployment_id"
            + " where d.credential_id=k.id and a.enabled)"
            + (after == null ? "" : " and (k.created_at,k.id) > (?,?)")
            + " order by k.created_at,k.id limit ? for update of k skip locked",
        (rs, row) -> new Unassigned(rs.getObject("id", UUID.class), rs.getObject("owner_user_id", UUID.class),
            rs.getTimestamp("created_at").toInstant()),
        after == null ? new Object[] {limit}
            : new Object[] {java.sql.Timestamp.from(after.createdAt()), after.credentialId(), limit});
  }

  /** {@inheritDoc} */
  @Override
  public boolean assign(UUID credentialId, UUID organizationId) {
    return jdbc.update("update llm.provider_credentials set organization_id=?,updated_at=now()"
        + " where id=? and scope='USER' and organization_id is null", organizationId, credentialId) == 1;
  }
}
