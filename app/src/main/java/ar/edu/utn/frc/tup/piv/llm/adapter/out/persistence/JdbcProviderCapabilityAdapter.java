package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCapabilityPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.postgresql.util.PGobject;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Reads certified provider metadata from a deployment row.
 * The metadata is stored in the service-owned PostgreSQL database.
 */
@Repository
public class JdbcProviderCapabilityAdapter implements ProviderCapabilityPort {
  /** JSON parser for PostgreSQL capability metadata. */
  private static final ObjectMapper MAPPER = new ObjectMapper();
  /** Query for the certified capability snapshot belonging to a deployment. */
  private static final String QUERY =
      "select model_version, capabilities from llm.model_deployments where id = ?";

  /** JDBC access to the service-owned database. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam JDBC access to the service-owned database */
  public JdbcProviderCapabilityAdapter(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Looks up and validates the deployment capability snapshot.
   * @param deploymentId deployment whose certified metadata is requested
   * @return certified snapshot, or empty when the row or metadata is unavailable
   */
  @Override
  public Optional<CapabilitySnapshot> findByDeployment(UUID deploymentId) {
    if (deploymentId == null) {
      return Optional.empty();
    }
    return jdbc.query(QUERY, (rs, rowNum) -> {
      String deploymentVersion = rs.getString("model_version");
      Object rawCapabilities = rs.getObject("capabilities");
      String json = rawCapabilities instanceof PGobject pgObject
          ? pgObject.getValue() : rawCapabilities == null ? null : rawCapabilities.toString();
      return parse(deploymentId, deploymentVersion, json);
    }, deploymentId).stream().flatMap(Optional::stream).findFirst();
  }

  private Optional<CapabilitySnapshot> parse(
      UUID deploymentId, String deploymentVersion, String json) {
    try {
      JsonNode capabilities = MAPPER.readTree(json);
      if (capabilities == null || !capabilities.isObject()) {
        return Optional.empty();
      }
      JsonNode tokens = capabilities.get("context_window_tokens");
      if (tokens == null || !tokens.canConvertToLong()) {
        return Optional.empty();
      }
      String tokenizerId = text(capabilities, "tokenizer_id");
      String snapshotVersion = text(capabilities, "snapshot_version");
      String signature = text(capabilities, "signature");
      Instant observedAt = instant(capabilities.get("observed_at"));
      if (tokens.longValue() < MIN_CONTEXT_WINDOW_TOKENS || tokenizerId == null
          || snapshotVersion == null || signature == null || observedAt == null
          || deploymentVersion == null || deploymentVersion.isBlank()) {
        return Optional.empty();
      }
      return Optional.of(new CapabilitySnapshot(deploymentId, deploymentVersion,
          new ContextWindow(tokens.longValue(), tokenizerId),
          new Attestation(snapshotVersion, signature), observedAt));
    } catch (Exception exception) {
      return Optional.empty();
    }
  }

  private static String text(JsonNode json, String field) {
    JsonNode value = json.get(field);
    if (value == null || !value.isTextual() || value.textValue().isBlank()) {
      return null;
    }
    return value.textValue();
  }

  private static Instant instant(JsonNode value) {
    if (value == null) {
      return null;
    }
    try {
      if (value.isIntegralNumber()) {
        return Instant.ofEpochMilli(value.longValue());
      }
      return value.isTextual() ? Instant.parse(value.textValue()) : null;
    } catch (RuntimeException exception) {
      return null;
    }
  }
}
