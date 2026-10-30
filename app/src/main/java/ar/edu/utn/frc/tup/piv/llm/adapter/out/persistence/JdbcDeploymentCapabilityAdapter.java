package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** JDBC access to the deployment capability snapshot.
 * The write is a JSONB merge: existing keys such as {@code kind} survive. */
@Repository
public class JdbcDeploymentCapabilityAdapter implements DeploymentCapabilityPort {
  /** Minimum accepted row limit. */
  private static final int MIN_LIMIT = 1;
  /** Selects chat deployments whose certified snapshot is missing, unusable or stale. */
  private static final String SELECT_UNCERTIFIED =
      "select d.id,d.provider_key,d.model_id,d.model_version,d.credential_id"
          + " from llm.model_deployments d"
          + " join llm.provider_credentials c on c.id=d.credential_id"
          + " where d.candidate_archived_at is null"
          + " and c.state='ACTIVE'"
          + " and coalesce(d.capabilities->>'kind','chat')='chat'"
          + " and btrim(d.model_version)<>''"
          + " and case"
          + " when jsonb_typeof(d.capabilities->'context_window_tokens')"
          + " is distinct from 'number' then true"
          + " when (d.capabilities->>'context_window_tokens')::numeric<=0 then true"
          + " when coalesce(d.capabilities->>'tokenizer_id','')='' then true"
          + " when coalesce(d.capabilities->>'snapshot_version','')='' then true"
          + " when coalesce(d.capabilities->>'signature','')='' then true"
          + " when coalesce(d.capabilities->>'observed_at','')='' then true"
          + " when (d.capabilities->>'observed_at') ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}T'"
          + " and (d.capabilities->>'observed_at')::timestamptz<? then true"
          + " else false end";
  /** Predicate that skips deployments currently under backoff. */
  private static final String NOT_IN = " and d.id not in (";
  /** Stable order and bounded page size. */
  private static final String ORDER_AND_LIMIT = " order by d.created_at limit ?";
  /** JSONB merge that preserves keys the snapshot does not declare. */
  private static final String MERGE_SNAPSHOT =
      "update llm.model_deployments set capabilities=capabilities||cast(? as jsonb) where id=?";
  /** Maps one deployment row to its certification reference. */
  private static final RowMapper<DeploymentRef> ROW_MAPPER = (rs, rowNum) -> new DeploymentRef(
      rs.getObject("id", UUID.class),
      rs.getString("provider_key"),
      rs.getString("model_id"),
      rs.getString("model_version"),
      rs.getObject("credential_id", UUID.class));

  /** JDBC access to the service-owned database. */
  private final JdbcTemplate jdbc;
  /** Serializer for the snapshot JSONB payload. */
  private final ObjectMapper json;

  /** @param jdbcParam JDBC access to the service-owned database
   * @param jsonParam serializer for the snapshot payload */
  public JdbcDeploymentCapabilityAdapter(JdbcTemplate jdbcParam, ObjectMapper jsonParam) {
    this.jdbc = jdbcParam;
    this.json = jsonParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<DeploymentRef> findUncertified(int limit, Collection<UUID> excludedIds,
      Instant staleBefore) {
    if (limit < MIN_LIMIT) {
      return List.of();
    }
    List<UUID> excluded = excludedIds == null ? List.of() : List.copyOf(excludedIds);
    StringBuilder sql = new StringBuilder(SELECT_UNCERTIFIED);
    if (!excluded.isEmpty()) {
      sql.append(NOT_IN)
          .append(String.join(",", Collections.nCopies(excluded.size(), "?")))
          .append(')');
    }
    sql.append(ORDER_AND_LIMIT);
    List<Object> arguments = new ArrayList<>();
    // PgJDBC no infiere el tipo de un java.time.Instant en un parámetro;
    // Timestamp sí.
    arguments.add(Timestamp.from(staleBefore == null ? Instant.EPOCH : staleBefore));
    arguments.addAll(excluded);
    arguments.add(limit);
    return jdbc.query(sql.toString(), ROW_MAPPER, arguments.toArray());
  }

  /** {@inheritDoc} */
  @Override
  public void mergeSnapshot(UUID deploymentId, Map<String, Object> snapshot) {
    jdbc.update(MERGE_SNAPSHOT, write(snapshot), deploymentId);
  }

  private String write(Map<String, Object> snapshot) {
    try {
      return json.writeValueAsString(snapshot);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudo serializar el snapshot de capabilities", exception);
    }
  }
}
