package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC adapter for ordered candidates. It never exposes credential material. */
@Repository
public class FunctionModelCandidateRepository implements ModelCandidateChainPort {
  private final JdbcTemplate jdbc;

  public FunctionModelCandidateRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  @Override
  public RuntimeChain loadRuntime(ModelFunction function) {
    var rows = jdbc.query(
        "select c.enabled,0 as priority,d.id,c.provider_key,d.model_id,d.model_version,d.state::text,"
            + "d.credential_id from llm.function_model_config f join llm.model_deployments d"
            + " on d.id=f.model_deployment_id join llm.provider_credentials c on c.id=d.credential_id"
            + " where f.function=? union all select f.enabled,b.priority,d.id,c.provider_key,d.model_id,"
            + "d.model_version,d.state::text,d.credential_id from llm.function_model_config f"
            + " join llm.function_model_backups b on b.function=f.function join llm.model_deployments d"
            + " on d.id=b.model_deployment_id join llm.provider_credentials c on c.id=d.credential_id"
            + " where f.function=? order by priority",
        (rs, row) -> new Row(rs.getBoolean(1), new ModelCandidate(rs.getInt(2),
            new ModelDeploymentSummary(rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7)), rs.getObject(8, UUID.class))), key(function), key(function));
    if (rows.isEmpty()) {
      throw new IllegalStateException("La función no tiene modelo asignado");
    }
    return new RuntimeChain(function, rows.getFirst().enabled(), rows.stream().map(Row::candidate).toList());
  }

  @Override
  public LiveCandidateState readLive(UUID deploymentId) {
    return jdbc.query(
        "select d.id,d.state::text,d.credential_id,d.provider_key,d.model_id,c.id,c.state::text,c.provider_key"
            + " from llm.model_deployments d left join llm.provider_credentials c on c.id=d.credential_id"
            + " where d.id=?", (rs, row) -> new LiveCandidateState(true, rs.getString(2),
                rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5), rs.getObject(6) != null,
                rs.getString(7), rs.getString(8)), deploymentId).stream().findFirst()
        .orElse(new LiveCandidateState(false, null, null, null, null, false, null, null));
  }

  public void lock(ModelFunction function) {
    jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?,0))", Long.class,
        "llm:model-assignment:" + function.name());
  }

  public List<AdminDeployment> lockDeployments(List<UUID> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
    return jdbc.query("select d.id,d.state::text,d.credential_id,d.provider_key,c.state::text,c.provider_key"
            + " from llm.model_deployments d join llm.provider_credentials c on c.id=d.credential_id"
            + " where d.id in (" + placeholders + ") order by d.id for share", (rs, row) ->
                new AdminDeployment(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
                    rs.getString(4), rs.getString(5), rs.getString(6)), ids.toArray());
  }

  public void deleteBackups(ModelFunction function) {
    jdbc.update("delete from llm.function_model_backups where function=?", key(function));
  }

  public void insertBackup(ModelFunction function, int priority, UUID deploymentId) {
    jdbc.update("insert into llm.function_model_backups(function,priority,model_deployment_id) values(?,?,?)",
        key(function), priority, deploymentId);
  }

  private static String key(ModelFunction function) {
    return function.name().toLowerCase(Locale.ROOT);
  }

  private record Row(boolean enabled, ModelCandidate candidate) { }

  public record AdminDeployment(UUID id, String deploymentState, UUID credentialId, String providerKey,
                                String credentialState, String credentialProviderKey) { }
}
