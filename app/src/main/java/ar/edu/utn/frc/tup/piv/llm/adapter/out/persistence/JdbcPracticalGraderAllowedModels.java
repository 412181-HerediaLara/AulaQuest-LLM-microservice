package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.PracticalGraderAllowedModels;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JDBC storage of the models an organization admits for practical grading. */
@Repository
public class JdbcPracticalGraderAllowedModels implements PracticalGraderAllowedModels {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam JDBC template */
  public JdbcPracticalGraderAllowedModels(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<Model> list(UUID organizationId) {
    return jdbc.query("select provider_key,model_id from llm.practical_grader_allowed_model"
        + " where organization_id=? order by provider_key,model_id",
        (rs, row) -> new Model(rs.getString("provider_key"), rs.getString("model_id")), organizationId);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void replace(UUID organizationId, List<Model> models, UUID actor, Instant at) {
    jdbc.update("delete from llm.practical_grader_allowed_model where organization_id=?", organizationId);
    for (Model model : models) {
      jdbc.update("insert into llm.practical_grader_allowed_model(id,organization_id,provider_key,model_id,"
          + "created_at,created_by_user_id) values(?,?,?,?,?,?)", UUID.randomUUID(), organizationId,
          model.providerKey(), model.modelId(), Timestamp.from(at), actor);
    }
  }
}
