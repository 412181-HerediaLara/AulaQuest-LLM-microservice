package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.math.BigDecimal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Repositorio append-only para evaluaciones publicadas de intentos (US #368).
 * Guarda la trazabilidad inmutable del intento evaluado y sus N dimensiones.
 * No expone métodos de update ni delete ya que la base de datos rechaza mutaciones.
 */
@Repository
@SuppressWarnings("PMD.CommentSize")
public class PublishedEvaluationRepository {

  /** Consulta SQL para insertar la cabecera de la evaluación publicada. */
  private static final String INSERT_EVALUATION =
      """
      INSERT INTO llm.published_evaluations (
        id, attempt_id, course_cohort_id, learner_id, rubric_version_id, rubric_kind,
        provider, model_version_id, prompt_version, policy_version,
        evaluated_content_hash, score, created_at
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
      """;

  /** Consulta SQL para insertar una dimensión evaluada. */
  private static final String INSERT_DIMENSION =
      """
      INSERT INTO llm.published_evaluation_dimensions (
        id, evaluation_id, dimension_key, label, weight, display_order, score
      ) VALUES (?, ?, ?, ?, ?, ?, ?)
      """;

  /** Consulta SQL para buscar la evaluación por attempt_id. */
  private static final String SELECT_EVALUATION_BY_ATTEMPT =
      """
      SELECT id, attempt_id, course_cohort_id, learner_id, rubric_version_id, rubric_kind,
             provider, model_version_id, prompt_version, policy_version,
             evaluated_content_hash, score, created_at
      FROM llm.published_evaluations
      WHERE attempt_id = ?
      """;

  /** Consulta SQL para buscar las dimensiones de una evaluación. */
  private static final String SELECT_DIMENSIONS_BY_EVALUATION_ID =
      """
      SELECT id, evaluation_id, dimension_key, label, weight, display_order, score
      FROM llm.published_evaluation_dimensions
      WHERE evaluation_id = ?
      ORDER BY display_order ASC
      """;

  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;

  /**
   * Constructor del repositorio de evaluaciones publicadas.
   * @param jdbcParam plantilla JDBC del datasource propio del microservicio.
   */
  public PublishedEvaluationRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /**
   * Persiste una evaluación publicada y todas sus dimensiones hijas en modo append.
   * Ambas inserciones se ejecutan dentro de la misma transacción.
   * @param row fila de la evaluación con su cabecera y lista de dimensiones.
   * @return identificador único asignado a la evaluación publicada.
   */
  @Transactional
  public UUID append(EvaluationRow row) {
    UUID evaluationId = row.id() != null ? row.id() : UUID.randomUUID();
    Instant createdAt = row.createdAt() != null ? row.createdAt() : Instant.now();

    jdbc.update(
        INSERT_EVALUATION,
        evaluationId,
        row.attemptId(),
        row.courseCohortId(),
        row.learnerId(),
        row.rubricVersionId(),
        row.rubricKind(),
        row.provider(),
        row.modelVersionId(),
        row.promptVersion() != null ? row.promptVersion() : "",
        row.policyVersion() != null ? row.policyVersion() : "",
        row.evaluatedContentHash(),
        row.score(),
        java.sql.Timestamp.from(createdAt));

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

    return evaluationId;
  }

  /**
   * Busca una evaluación publicada por el identificador del intento.
   * @param attemptId identificador del intento cerrado.
   * @return la evaluación con sus dimensiones hijas si existe, u opcional vacío.
   */
  public Optional<EvaluationRow> findByAttempt(UUID attemptId) {
    return jdbc.query(
        SELECT_EVALUATION_BY_ATTEMPT,
        (rs, rowNum) -> {
          UUID evaluationId = rs.getObject("id", UUID.class);
          List<DimensionRow> dimensions = findDimensions(evaluationId);
          return new EvaluationRow(
              evaluationId,
              rs.getObject("attempt_id", UUID.class),
              rs.getObject("course_cohort_id", UUID.class),
              rs.getObject("learner_id", UUID.class),
              rs.getObject("rubric_version_id", UUID.class),
              rs.getString("rubric_kind"),
              rs.getString("provider"),
              rs.getString("model_version_id"),
              rs.getString("prompt_version"),
              rs.getString("policy_version"),
              rs.getString("evaluated_content_hash"),
              rs.getInt("score"),
              rs.getTimestamp("created_at").toInstant(),
              dimensions);
        },
        attemptId)
        .stream()
        .findFirst();
  }

  private List<DimensionRow> findDimensions(UUID evaluationId) {
    return jdbc.query(
        SELECT_DIMENSIONS_BY_EVALUATION_ID,
        (rs, rowNum) -> new DimensionRow(
            rs.getObject("id", UUID.class),
            rs.getObject("evaluation_id", UUID.class),
            rs.getString("dimension_key"),
            rs.getString("label"),
            rs.getBigDecimal("weight"),
            rs.getInt("display_order"),
            rs.getInt("score")),
        evaluationId);
  }

  /**
   * Registro con los datos de una dimensión evaluada.
   * @param id identificador único de la fila (opcional al insertar).
   * @param evaluationId identificador de la evaluación cabecera.
   * @param dimensionKey clave única de la dimensión dentro de la evaluación.
   * @param label etiqueta legible de la dimensión.
   * @param weight peso porcentual de la dimensión (0 a 100).
   * @param displayOrder orden de presentación de la dimensión.
   * @param score puntaje otorgado a la dimensión (0 a 100).
   */
  public record DimensionRow(
      UUID id,
      UUID evaluationId,
      String dimensionKey,
      String label,
      BigDecimal weight,
      int displayOrder,
      int score) { }

  /**
   * Registro con los datos inmutables de una evaluación publicada.
   * @param id identificador único de la evaluación (opcional al insertar).
   * @param attemptId identificador del intento.
   * @param courseCohortId cohorte a la que pertenece el intento.
   * @param learnerId alumno evaluado.
   * @param rubricVersionId versión de la rúbrica aplicada.
   * @param rubricKind clase de rúbrica (DEFAULT_INSTITUTIONAL o MODULAR_CUSTOM).
   * @param provider proveedor LLM que realizó la evaluación.
   * @param modelVersionId versión del modelo LLM.
   * @param promptVersion versión del prompt utilizado.
   * @param policyVersion versión de la política de moderación/evaluación.
   * @param evaluatedContentHash hash SHA-256 (64 hex) del contenido evaluado.
   * @param score puntaje ponderado final obtenido (0 a 100).
   * @param createdAt fecha y hora de creación del registro.
   * @param dimensions lista de dimensiones evaluadas.
   */
  public record EvaluationRow(
      UUID id,
      UUID attemptId,
      UUID courseCohortId,
      UUID learnerId,
      UUID rubricVersionId,
      String rubricKind,
      String provider,
      String modelVersionId,
      String promptVersion,
      String policyVersion,
      String evaluatedContentHash,
      int score,
      Instant createdAt,
      List<DimensionRow> dimensions) { }
}
