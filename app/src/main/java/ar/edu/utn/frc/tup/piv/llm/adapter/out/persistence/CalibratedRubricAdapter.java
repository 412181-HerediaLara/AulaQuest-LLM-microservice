package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.CertifiedDeployments;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Lee la calibración vigente de un intento (la asignada al desafío si está
 * aprobada o congelada y, si no, la activa del curso) y congela la que rigió
 * en su primer intento calificado. */
@Repository
public class CalibratedRubricAdapter implements CalibratedRubricPort {
  /** Logger de los perfiles que no se pudieron leer. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibratedRubricAdapter.class);
  /** Lector del perfil guardado en la corrida. */
  private static final ObjectMapper JSON = new ObjectMapper();
  /** Forma del perfil guardado. */
  private static final TypeReference<Map<String, Object>> PROFILE_TYPE = new TypeReference<>() { };

  /** Acceso al esquema propio del servicio. */
  private final JdbcTemplate jdbc;
  /** Asignaciones de desafíos, donde se congela. */
  private final ChallengeCalibrationAssignmentRepository assignments;

  /** @param jdbcParam base de datos del servicio
   * @param assignmentsParam asignaciones de desafíos */
  public CalibratedRubricAdapter(JdbcTemplate jdbcParam,
      ChallengeCalibrationAssignmentRepository assignmentsParam) {
    this.jdbc = jdbcParam;
    this.assignments = assignmentsParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<GoverningCalibration> governingOf(UUID challengeId, UUID courseCohortId) {
    return GoverningCalibrationQuery.find(jdbc, challengeId, courseCohortId)
        .map(run -> new GoverningCalibration(run.rubricVersionId(), run.runId(), run.teacherPrompt(),
            profileOf(run)));
  }

  /** {@inheritDoc} */
  @Override
  public CertifiedDeployments certifiedDeploymentsOf(UUID calibrationRunId) {
    if (calibrationRunId == null) {
      return CertifiedDeployments.NONE;
    }
    return jdbc.query("select model_deployment_id, inference_policy -> 'team' -> 'members' -> 'b' ->> 'deploymentId'"
        + " as member_b, inference_policy -> 'team' -> 'members' -> 'arbiter' ->> 'deploymentId' as member_arbiter"
        + " from llm.calibration_runs where id = ?",
        (rs, row) -> new CertifiedDeployments(rs.getObject("model_deployment_id", UUID.class),
            uuidOf(rs.getString("member_b")), uuidOf(rs.getString("member_arbiter"))),
        calibrationRunId).stream().findFirst().orElse(CertifiedDeployments.NONE);
  }

  private static UUID uuidOf(String value) {
    try {
      return value == null ? null : UUID.fromString(value);
    } catch (IllegalArgumentException unreadable) {
      return null;
    }
  }

  // El perfil con el que se certificó la corrida. Una corrida anterior al perfil
  // (o con uno ilegible) devuelve nulo y se evalúa con el perfil legacy: no se
  // inventa uno.
  private static EvaluationProfile profileOf(GoverningCalibrationQuery.Governing run) {
    if (run.evaluationProfile() == null) {
      return null;
    }
    try {
      return EvaluationProfile.fromAuditMap(JSON.readValue(run.evaluationProfile(), PROFILE_TYPE));
    } catch (JsonProcessingException | IllegalArgumentException unreadable) {
      LOG.warn("El perfil de la corrida {} no se pudo leer; se evalúa con el perfil legacy [error={}]",
          run.runId(), unreadable.getClass().getSimpleName());
      return null;
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean freezeOnFirstGradedAttempt(
      UUID courseCohortId, UUID challengeId, UUID attemptId, UUID calibrationRunId) {
    try {
      return inSavepoint(() -> assignments.freezeOnFirstGradedAttempt(
          courseCohortId, challengeId, attemptId, calibrationRunId));
    } catch (DuplicateKeyException race) {
      // Dos primeros intentos a la vez: el INSERT del segundo choca con la
      // fila del primero (por el índice (curso, desafío), que ON CONFLICT no
      // cubre). Al repetir ya la ve y no cambia nada.
      return inSavepoint(() -> assignments.freezeOnFirstGradedAttempt(
          courseCohortId, challengeId, attemptId, calibrationRunId));
    }
  }

  /** Corre la escritura en un savepoint: si falla, Postgres aborta la
   * transacción entera y se perdería la nota que se está publicando. Sin
   * transacción en curso, corre directo.
   * @param write escritura a proteger
   * @return lo que devuelve la escritura */
  private boolean inSavepoint(java.util.function.BooleanSupplier write) {
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
      return write.getAsBoolean();
    }
    return Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection -> {
      var savepoint = connection.setSavepoint();
      try {
        boolean result = write.getAsBoolean();
        connection.releaseSavepoint(savepoint);
        return result;
      } catch (RuntimeException failure) {
        connection.rollback(savepoint);
        throw failure;
      }
    }));
  }
}
