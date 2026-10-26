package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentVerificationPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Reads deployment identity and the latest explicit availability observation. */
@Component
public final class JdbcDeploymentVerificationPort implements DeploymentVerificationPort {
  /** Maximum persisted provider fingerprint length from the verification contract. */
  private static final int MAX_FINGERPRINT_LENGTH = 255;
  /** JDBC client for deployment and availability metadata. */
  private final JdbcTemplate jdbc;

  /** Creates the adapter.
   * @param jdbcParam service database JDBC client */
  public JdbcDeploymentVerificationPort(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<ObservedDeployment> observe(UUID deploymentId) {
    return jdbc.query("SELECT d.id, c.provider_key, d.model_id, d.model_version, "
        + "f.last_provider_fingerprint, s.availability "
        + "FROM llm.model_deployments d JOIN llm.provider_credentials c ON c.id=d.credential_id "
        + "LEFT JOIN llm.model_deployment_fingerprint_observations f ON f.deployment_id=d.id "
        + "LEFT JOIN LATERAL (SELECT availability FROM llm.evaluator_availability_snapshots "
        + "WHERE deployment_id=d.id ORDER BY observed_at DESC LIMIT 1) s ON true "
        + "WHERE d.id=? AND d.state='ENABLED' AND s.availability='AVAILABLE'", (rs, row) -> new ObservedDeployment(
            rs.getObject("id", UUID.class), rs.getString("last_provider_fingerprint"), rs.getString("provider_key"),
            rs.getString("model_id"), rs.getString("model_version")), deploymentId)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public void recordObservation(UUID deploymentId, String providerFingerprint) {
    jdbc.update("INSERT INTO llm.model_deployment_fingerprint_observations "
        + "(deployment_id,last_provider_fingerprint,last_observed_at,observation_count) "
        + "VALUES(?,?,now(),1) ON CONFLICT(deployment_id) DO UPDATE SET "
        + "last_provider_fingerprint=EXCLUDED.last_provider_fingerprint, "
        + "last_observed_at=EXCLUDED.last_observed_at, "
        + "observation_count=llm.model_deployment_fingerprint_observations.observation_count+1",
        deploymentId, normalize(providerFingerprint));
  }

  private static String normalize(String fingerprint) {
    if (fingerprint == null || fingerprint.isBlank()) {
      return null;
    }
    String normalized = fingerprint.trim();
    if (normalized.length() > MAX_FINGERPRINT_LENGTH) {
      throw new IllegalArgumentException("Provider fingerprint exceeds its storage limit");
    }
    return normalized;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<ObservedDeployment> calibrationBaseline(UUID courseCohortId, UUID activationId) {
    return jdbc.query("SELECT r.model_deployment_id AS id, a.deployment_provider AS provider_key, "
        + "a.deployment_model AS model_id, a.deployment_model_version AS model_version, "
        + "a.deployment_provider_fingerprint AS provider_fingerprint "
        + "FROM llm.active_calibrations a JOIN llm.calibration_runs r "
        + "ON r.id=a.calibration_run_id "
        + "WHERE a.course_id=? AND a.calibration_run_id=?", (rs, row) -> new ObservedDeployment(
            rs.getObject("id", UUID.class), rs.getString("provider_fingerprint"), rs.getString("provider_key"),
            rs.getString("model_id"), rs.getString("model_version")), courseCohortId, activationId)
        .stream().findFirst();
  }
}
