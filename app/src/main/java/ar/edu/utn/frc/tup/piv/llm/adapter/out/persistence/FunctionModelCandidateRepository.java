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
  /** Result-set column one. */
  private static final int ONE = 1;
  /** Result-set column two. */
  private static final int TWO = 2;
  /** Result-set column three. */
  private static final int THREE = 3;
  /** Result-set column four. */
  private static final int FOUR = 4;
  /** Result-set column five. */
  private static final int FIVE = 5;
  /** Result-set column six. */
  private static final int SIX = 6;
  /** Result-set column seven. */
  private static final int SEVEN = 7;
  /** Result-set column eight. */
  private static final int EIGHT = 8;
  /** JDBC client. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam JDBC client. */
  public FunctionModelCandidateRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Loads the principal and optional backups in priority order. */
  @Override
  public RuntimeChain loadRuntime(ModelFunction function) {
    var rows = jdbc.query(
        "select f.enabled,0 as priority,d.id,c.provider_key,d.model_id,d.model_version,d.state::text,"
            + "d.credential_id from llm.function_model_config f join llm.model_deployments d"
            + " on d.id=f.model_deployment_id join llm.provider_credentials c on c.id=d.credential_id"
            + " where f.function=? union all select f.enabled,b.priority,d.id,c.provider_key,d.model_id,"
            + "d.model_version,d.state::text,d.credential_id from llm.function_model_config f"
            + " join llm.function_model_backups b on b.function=f.function join llm.model_deployments d"
            + " on d.id=b.model_deployment_id join llm.provider_credentials c on c.id=d.credential_id"
            + " where f.function=? order by priority",
        (rs, row) -> new Row(rs.getBoolean(ONE), new ModelCandidate(rs.getInt(TWO),
            new ModelDeploymentSummary(rs.getObject(THREE, UUID.class), rs.getString(FOUR), rs.getString(FIVE),
                rs.getString(SIX), rs.getString(SEVEN)), rs.getObject(EIGHT, UUID.class))), key(function), key(function));
    if (rows.isEmpty()) {
      throw new IllegalStateException("La función no tiene modelo asignado");
    }
    return new RuntimeChain(function, rows.getFirst().enabled(), rows.stream().map(Row::candidate).toList());
  }

  /** Reads mutable deployment and credential state. */
  @Override
  public LiveCandidateState readLive(UUID deploymentId) {
    return jdbc.query(
        "select d.id,d.state::text,d.credential_id,d.provider_key,d.model_id,c.id,c.state::text,c.provider_key"
            + " from llm.model_deployments d left join llm.provider_credentials c on c.id=d.credential_id"
            + " where d.id=?", (rs, row) -> new LiveCandidateState(true, rs.getString(TWO),
                rs.getObject(THREE, UUID.class), rs.getString(FOUR), rs.getString(FIVE), rs.getObject(SIX) != null,
                rs.getString(SEVEN), rs.getString(EIGHT)), deploymentId).stream().findFirst()
        .orElse(new LiveCandidateState(false, null, null, null, null, false, null, null));
  }

  /** @param function target function. */
  public void lock(ModelFunction function) {
    jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?,0))", Long.class,
        "llm:model-assignment:" + function.name());
  }

  /** @param ids deployment ids.
   * @return locked state in UUID order. */
  public List<AdminDeployment> lockDeployments(List<UUID> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
    return jdbc.query("select d.id,d.state::text,d.credential_id,d.provider_key,c.state::text,c.provider_key"
            + " from llm.model_deployments d join llm.provider_credentials c on c.id=d.credential_id"
            + " where d.id in (" + placeholders + ") order by d.id for share", (rs, row) ->
                new AdminDeployment(rs.getObject(ONE, UUID.class), rs.getString(TWO), rs.getObject(THREE, UUID.class),
                    rs.getString(FOUR), rs.getString(FIVE), rs.getString(SIX)), ids.toArray());
  }

  /** @param function target function. */
  public void deleteBackups(ModelFunction function) {
    jdbc.update("delete from llm.function_model_backups where function=?", key(function));
  }

  /** @param function target function.
   * @param priority backup priority.
   * @param deploymentId deployment identifier. */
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
