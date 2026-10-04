package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Repositorio append-only de evaluaciones publicadas (US #368).
 * Guarda la trazabilidad del intento evaluado y sus N dimensiones. No expone
 * update ni delete: la base rechaza esas mutaciones con un trigger. */
@Repository
public class PublishedEvaluationRepository {

  /** Inserta la cabecera; si el intento ya tiene evaluación, no inserta nada. */
  private static final String INSERT_EVALUATION =
      """
      INSERT INTO llm.published_evaluations (
        id, attempt_id, course_cohort_id, learner_id, rubric_version_id, rubric_kind,
        provider, model_version_id, prompt_version, policy_version,
        evaluated_content_hash, score, created_at
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
      ON CONFLICT (attempt_id) DO NOTHING
      """;

  /** Inserta una dimensión evaluada. */
  private static final String INSERT_DIMENSION =
      """
      INSERT INTO llm.published_evaluation_dimensions (
        id, evaluation_id, dimension_key, label, weight, display_order, score
      ) VALUES (?, ?, ?, ?, ?, ?, ?)
      """;

  /** Busca la evaluación de un intento. */
  private static final String SELECT_EVALUATION_BY_ATTEMPT =
      """
      SELECT id, attempt_id, course_cohort_id, learner_id, rubric_version_id, rubric_kind,
             provider, model_version_id, prompt_version, policy_version,
             evaluated_content_hash, score, created_at
      FROM llm.published_evaluations
      WHERE attempt_id = ?
      """;

  /** Busca las dimensiones de una evaluación, en orden de presentación. */
  private static final String SELECT_DIMENSIONS_BY_EVALUATION_ID =
      """
      SELECT id, dimension_key, label, weight, display_order, score
      FROM llm.published_evaluation_dimensions
      WHERE evaluation_id = ?
      ORDER BY display_order ASC
      """;

  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio */
  public PublishedEvaluationRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Persiste la evaluación y sus dimensiones en la misma transacción. Dos
   * consumidores concurrentes del mismo intento no fallan: el segundo no
   * inserta y recibe vacío, sin abortar su transacción.
   * @param row evaluación con su cabecera y dimensiones
   * @return el id asignado, o vacío si el intento ya tenía evaluación */
  @Transactional
  public Optional<UUID> append(EvaluationRow row) {
    UUID evaluationId = row.id() != null ? row.id() : UUID.randomUUID();
    Instant createdAt = row.createdAt() != null ? row.createdAt() : Instant.now();
    EvaluatedAttempt attempt = row.attempt();
    EvaluationVersions versions = row.versions();

    int inserted = jdbc.update(
        INSERT_EVALUATION,
        evaluationId,
        attempt.attemptId(),
        attempt.courseCohortId(),
        attempt.learnerId(),
        versions.rubricVersionId(),
        versions.rubricKind(),
        versions.provider(),
        versions.modelVersionId(),
        versions.promptVersion() != null ? versions.promptVersion() : "",
        versions.policyVersion() != null ? versions.policyVersion() : "",
        attempt.evaluatedContentHash(),
        row.score(),
        Timestamp.from(createdAt));
    if (inserted == 0) {
      return Optional.empty();
    }

    if (row.dimensions() != null) {
      for (DimensionRow dim : row.dimensions()) {
        UUID dimensionId = dim.id() != null ? dim.id() : UUID.randomUUID();
        jdbc.update(
            INSERT_DIMENSION,
            dimensionId,
            evaluationId,
            dim.dimensionKey(),
            dim.label() != null ? dim.label() : "",
            dim.weight(),
            dim.displayOrder(),
            dim.score());
      }
    }

    return Optional.of(evaluationId);
  }

  /** @param attemptId identificador del intento cerrado
   * @return la evaluación con sus dimensiones, si existe */
  public Optional<EvaluationRow> findByAttempt(UUID attemptId) {
    return jdbc.query(SELECT_EVALUATION_BY_ATTEMPT, (rs, rowNum) -> mapEvaluation(rs), attemptId)
        .stream()
        .findFirst();
  }

  private EvaluationRow mapEvaluation(ResultSet rs) throws SQLException {
    UUID evaluationId = rs.getObject("id", UUID.class);
    return new EvaluationRow(
        evaluationId,
        new EvaluatedAttempt(
            rs.getObject("attempt_id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("learner_id", UUID.class),
            rs.getString("evaluated_content_hash")),
        new EvaluationVersions(
            rs.getObject("rubric_version_id", UUID.class),
            rs.getString("rubric_kind"),
            rs.getString("provider"),
            rs.getString("model_version_id"),
            rs.getString("prompt_version"),
            rs.getString("policy_version")),
        rs.getInt("score"),
        rs.getTimestamp("created_at").toInstant(),
        findDimensions(evaluationId));
  }

  private List<DimensionRow> findDimensions(UUID evaluationId) {
    return jdbc.query(
        SELECT_DIMENSIONS_BY_EVALUATION_ID,
        (rs, rowNum) -> new DimensionRow(
            rs.getObject("id", UUID.class),
            rs.getString("dimension_key"),
            rs.getString("label"),
            rs.getBigDecimal("weight"),
            rs.getInt("display_order"),
            rs.getInt("score")),
        evaluationId);
  }

  /** @param id identificador de la fila, opcional al insertar
   * @param dimensionKey clave de la dimensión dentro de la evaluación
   * @param label etiqueta legible de la dimensión
   * @param weight peso porcentual de la dimensión (0 a 100)
   * @param displayOrder orden de presentación, de 1 a N
   * @param score puntaje otorgado a la dimensión (0 a 100) */
  public record DimensionRow(
      UUID id,
      String dimensionKey,
      String label,
      BigDecimal weight,
      int displayOrder,
      int score) { }

  /** @param attemptId intento evaluado
   * @param courseCohortId cohorte del intento, clave de partición
   * @param learnerId alumno evaluado
   * @param evaluatedContentHash SHA-256 (64 hex) de lo evaluado */
  public record EvaluatedAttempt(
      UUID attemptId, UUID courseCohortId, UUID learnerId, String evaluatedContentHash) { }

  /** @param rubricVersionId versión de rúbrica aplicada
   * @param rubricKind DEFAULT_INSTITUTIONAL o MODULAR_CUSTOM
   * @param provider proveedor LLM que evaluó
   * @param modelVersionId modelo LLM que evaluó
   * @param promptVersion versión del prompt usado
   * @param policyVersion versión de la política aplicada */
  public record EvaluationVersions(
      UUID rubricVersionId,
      String rubricKind,
      String provider,
      String modelVersionId,
      String promptVersion,
      String policyVersion) { }

  /** @param id identificador de la evaluación, opcional al insertar
   * @param attempt intento evaluado y huella de lo evaluado
   * @param versions versiones y proveedor con que se evaluó
   * @param score puntaje ponderado final (0 a 100)
   * @param createdAt momento de creación del registro
   * @param dimensions dimensiones evaluadas, en orden de presentación */
  public record EvaluationRow(
      UUID id,
      EvaluatedAttempt attempt,
      EvaluationVersions versions,
      int score,
      Instant createdAt,
      List<DimensionRow> dimensions) {

    /** @return intento evaluado */
    public UUID attemptId() {
      return attempt.attemptId();
    }

    /** @return cohorte del intento */
    public UUID courseCohortId() {
      return attempt.courseCohortId();
    }

    /** @return alumno evaluado */
    public UUID learnerId() {
      return attempt.learnerId();
    }

    /** @return SHA-256 de lo evaluado */
    public String evaluatedContentHash() {
      return attempt.evaluatedContentHash();
    }

    /** @return versión de rúbrica aplicada */
    public UUID rubricVersionId() {
      return versions.rubricVersionId();
    }

    /** @return clase de rúbrica aplicada */
    public String rubricKind() {
      return versions.rubricKind();
    }

    /** @return proveedor LLM que evaluó */
    public String provider() {
      return versions.provider();
    }

    /** @return modelo LLM que evaluó */
    public String modelVersionId() {
      return versions.modelVersionId();
    }

    /** @return versión del prompt usado */
    public String promptVersion() {
      return versions.promptVersion();
    }

    /** @return versión de la política aplicada */
    public String policyVersion() {
      return versions.policyVersion();
    }
  }
}
