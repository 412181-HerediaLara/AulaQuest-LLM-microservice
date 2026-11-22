package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationForCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationForRelease;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationOwner;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedLearnerEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationPublicationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PublishedEvaluationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Repositorio append-only de evaluaciones publicadas (US #368).
 * Guarda la trazabilidad del intento evaluado y sus N dimensiones. No expone
 * update ni delete: la base rechaza esas mutaciones con un trigger. */
@Repository
public class PublishedEvaluationRepository
    implements AttemptEvaluationLookupPort, AttemptEvaluationPublicationPort,
    PublishedEvaluationQueryPort {

  /** Inserta la cabecera; si el intento ya tiene evaluación, no inserta nada. */
  private static final String INSERT_EVALUATION =
      """
      INSERT INTO llm.published_evaluations (
        id, attempt_id, course_cohort_id, learner_id, rubric_version_id, rubric_kind,
        provider, model_version_id, prompt_version, policy_version,
        evaluated_content_hash, score, created_at, confidence, effective_prompt,
        request_id, traceparent, organization_id, calibration_run_id
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
      ON CONFLICT (attempt_id) DO NOTHING
      """;

  /** Inserta la justificación de una dimensión (US #4423). */
  private static final String INSERT_JUSTIFICATION =
      """
      INSERT INTO llm.published_evaluation_justifications (evaluation_id, dimension_key, justification)
      SELECT p.id, ?, ? FROM llm.published_evaluations p
      WHERE p.id = ? AND p.organization_id is not distinct from coalesce(?::uuid, p.organization_id)
      """;

  /** Inserta la transcripción evaluada (US #4423). */
  private static final String INSERT_TRANSCRIPT =
      "INSERT INTO llm.published_evaluation_transcripts (evaluation_id, transcript)"
          + " SELECT p.id, ?::jsonb FROM llm.published_evaluations p"
          + " WHERE p.id = ? AND p.organization_id is not distinct from coalesce(?::uuid, p.organization_id)";

  /** Lee la confianza y el prompt efectivo de una evaluación. */
  private static final String SELECT_PROVENANCE =
      "SELECT confidence, effective_prompt, request_id, traceparent, organization_id"
          + " FROM llm.published_evaluations WHERE id = ? AND organization_id is not distinct from coalesce(?::uuid, organization_id)";

  /** Lee las justificaciones de una evaluación. */
  private static final String SELECT_JUSTIFICATIONS =
      """
      SELECT dimension_key, justification FROM llm.published_evaluation_justifications
      WHERE evaluation_id = ? AND EXISTS (
        SELECT 1 FROM llm.published_evaluations p
        WHERE p.id = published_evaluation_justifications.evaluation_id AND p.organization_id
          is not distinct from coalesce(?::uuid, p.organization_id))
      """;

  /** Lee la transcripción evaluada como texto JSON. */
  private static final String SELECT_TRANSCRIPT =
      "SELECT t.transcript::text FROM llm.published_evaluation_transcripts t"
          + " JOIN llm.published_evaluations p ON p.id = t.evaluation_id"
          + " WHERE t.evaluation_id = ? AND p.organization_id is not distinct from coalesce(?::uuid, p.organization_id)";

  /** Inserta una dimensión evaluada. */
  private static final String INSERT_DIMENSION =
      """
      INSERT INTO llm.published_evaluation_dimensions (
        id, evaluation_id, dimension_key, label, weight, display_order, score
      ) SELECT ?, p.id, ?, ?, ?, ?, ? FROM llm.published_evaluations p
        WHERE p.id = ? AND p.organization_id is not distinct from coalesce(?::uuid, p.organization_id)
      """;

  /** Busca la evaluación de un intento. */
  private static final String SELECT_EVALUATION_BY_ATTEMPT =
      """
      SELECT id, attempt_id, course_cohort_id, learner_id, rubric_version_id, rubric_kind,
             provider, model_version_id, prompt_version, policy_version,
             evaluated_content_hash, score, created_at, organization_id
      FROM llm.published_evaluations
      WHERE attempt_id = ? AND organization_id is not distinct from coalesce(?::uuid, organization_id)
      """;

  /** Alumno y organización de la evaluación de un intento. */
  private static final String SELECT_OWNER_BY_ATTEMPT =
      "SELECT learner_id, organization_id FROM llm.published_evaluations"
          + " WHERE attempt_id = ? AND organization_id is not distinct from coalesce(?::uuid, organization_id)";

  /** Busca las dimensiones de una evaluación, en orden de presentación. */
  private static final String SELECT_DIMENSIONS_BY_EVALUATION_ID =
      """
      SELECT d.id, d.dimension_key, d.label, d.weight, d.display_order, d.score
      FROM llm.published_evaluation_dimensions d
      JOIN llm.published_evaluations p ON p.id = d.evaluation_id
      WHERE d.evaluation_id = ? AND p.organization_id is not distinct from coalesce(?::uuid, p.organization_id)
      ORDER BY d.display_order ASC
      """;

  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;
  /** Contexto de organización validado para lecturas y escrituras. */
  private final OrganizationScopeContext organizationScope;


  /** @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param organizationScopeParam contexto de organización de la operación */
  @Autowired
  public PublishedEvaluationRepository(
      JdbcTemplate jdbcParam, OrganizationScopeContext organizationScopeParam) {
    this.jdbc = jdbcParam;
    this.organizationScope = organizationScopeParam;
  }

  /** Persiste la evaluación sin explicación (evaluaciones previas a #4423).
   * @param row evaluación con su cabecera y dimensiones
   * @return el id asignado, o vacío si el intento ya tenía evaluación */
  @Transactional
  public Optional<UUID> append(EvaluationRow row) {
    return append(row, null);
  }

  /** Persiste la evaluación, sus dimensiones y su explicación en la misma
   * transacción. Un consumidor concurrente del mismo intento no falla: no
   * inserta y recibe vacío, sin abortar su transacción.
   * @param row evaluación con su cabecera y dimensiones
   * @param explanation confianza, prompt, justificaciones y transcripción
   * @return el id asignado, o vacío si el intento ya tenía evaluación */
  @Transactional
  public Optional<UUID> append(EvaluationRow row, EvaluationExplanation explanation) {
    return append(row, explanation, null);
  }

  /** Persiste la evaluación con la calibración con que se evaluó (E3).
   * @param row evaluación con su cabecera y dimensiones
   * @param explanation confianza, prompt, justificaciones y transcripción
   * @param calibrationRunId calibración vigente al evaluar, o {@code null}
   * @return el id asignado, o vacío si el intento ya tenía evaluación */
  @Transactional
  public Optional<UUID> append(
      EvaluationRow row, EvaluationExplanation explanation, UUID calibrationRunId) {
    UUID evaluationId = row.id() != null ? row.id() : UUID.randomUUID();
    if (!insertHeader(evaluationId, row, explanation, calibrationRunId)) {
      return Optional.empty();
    }
    if (row.dimensions() != null) {
      row.dimensions().forEach(dim -> insertDimension(evaluationId, dim));
    }
    if (explanation != null) {
      appendExplanation(evaluationId, explanation);
    }
    return Optional.of(evaluationId);
  }

  /** Persists application models through the existing row mapper.
   * @param evaluation application evaluation to publish
   * @param explanation safe explanation and trace data
   * @return generated evaluation id, or empty when it already exists */
  @Override
  @Transactional
  public Optional<UUID> publish(
      ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation evaluation,
      ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation explanation) {
    UUID calibrationRunId = evaluation.versions().calibrationRunId();
    EvaluationRow row =
        new EvaluationRow(
            evaluation.id(),
            new EvaluatedAttempt(
                evaluation.attempt().attemptId(),
                evaluation.attempt().courseCohortId(),
                evaluation.attempt().learnerId(),
                evaluation.attempt().evaluatedContentHash()),
            new EvaluationVersions(
                evaluation.versions().rubricVersionId(),
                evaluation.versions().rubricKind(),
                evaluation.versions().provider(),
                evaluation.versions().modelVersionId(),
                evaluation.versions().promptVersion(),
                evaluation.versions().policyVersion()),
            evaluation.score(),
            evaluation.createdAt(),
            evaluation.dimensions().stream()
                .map(
                    dimension ->
                        new DimensionRow(
                            dimension.id(),
                            dimension.dimensionKey(),
                            dimension.label(),
                            dimension.weight(),
                            dimension.displayOrder(),
                            dimension.score()))
                .toList());
    EvaluationExplanation persistedExplanation =
        new EvaluationExplanation(
            explanation.confidence(),
            explanation.effectivePrompt(),
            explanation.justifications(),
            explanation.transcriptJson(),
            new Trace(explanation.trace().requestId(), explanation.trace().traceparent()));
    return append(row, persistedExplanation, calibrationRunId);
  }

  private boolean insertHeader(
      UUID evaluationId, EvaluationRow row, EvaluationExplanation explanation, UUID calibrationRunId) {
    Instant createdAt = row.createdAt() != null ? row.createdAt() : Instant.now();
    EvaluatedAttempt attempt = row.attempt();
    EvaluationVersions versions = row.versions();
    Optional<EvaluationExplanation> explained = Optional.ofNullable(explanation);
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
        Objects.requireNonNullElse(versions.promptVersion(), ""),
        Objects.requireNonNullElse(versions.policyVersion(), ""),
        attempt.evaluatedContentHash(),
        row.score(),
        Timestamp.from(createdAt),
        explained.map(EvaluationExplanation::confidence).orElse(null),
        explained.map(EvaluationExplanation::effectivePrompt).orElse(null),
        explained.map(EvaluationExplanation::trace).map(Trace::requestId).orElse(null),
        explained.map(EvaluationExplanation::trace).map(Trace::traceparent).orElse(null),
        organizationScope.organizationForWrite(),
        calibrationRunId);
    return inserted > 0;
  }

  private void insertDimension(UUID evaluationId, DimensionRow dim) {
    jdbc.update(
        INSERT_DIMENSION,
        dim.id() != null ? dim.id() : UUID.randomUUID(),
        dim.dimensionKey(),
        Objects.requireNonNullElse(dim.label(), ""),
        dim.weight(),
        dim.displayOrder(),
        dim.score(),
        evaluationId,
        organizationScope.organizationFilter());
  }

  private void appendExplanation(UUID evaluationId, EvaluationExplanation explanation) {
    explanation.justifications().forEach(
        (key, text) -> jdbc.update(
            INSERT_JUSTIFICATION,
            key,
            text,
            evaluationId,
            organizationScope.organizationFilter()));
    if (explanation.transcriptJson() != null) {
      jdbc.update(
          INSERT_TRANSCRIPT,
          explanation.transcriptJson(),
          evaluationId,
          organizationScope.organizationFilter());
    }
  }

  /** @param evaluationId evaluación publicada
   * @return su explicación, o vacío si es previa a la US #4423 */
  public Optional<EvaluationExplanation> findExplanation(UUID evaluationId) {
    Optional<Provenance> provenance =
        jdbc.query(
                SELECT_PROVENANCE,
                (rs, rowNum) -> new Provenance(
                    rs.getBigDecimal("confidence"),
                    rs.getString("effective_prompt"),
                    new Trace(rs.getString("request_id"), rs.getString("traceparent"))),
                evaluationId,
                organizationScope.organizationFilter())
            .stream()
            .findFirst()
            .filter(found -> found.confidence() != null);
    if (provenance.isEmpty()) {
      return Optional.empty();
    }
    Map<String, String> justifications = new LinkedHashMap<>();
    jdbc.query(
        SELECT_JUSTIFICATIONS,
        (org.springframework.jdbc.core.RowCallbackHandler)
            rs -> justifications.put(rs.getString(1), rs.getString(2)),
        evaluationId,
        organizationScope.organizationFilter());
    String transcript =
        jdbc.query(
                SELECT_TRANSCRIPT,
                (rs, rowNum) -> rs.getString(1),
                evaluationId,
                organizationScope.organizationFilter())
            .stream()
            .findFirst()
            .orElse(null);
    return Optional.of(
        new EvaluationExplanation(
            provenance.get().confidence(),
            provenance.get().effectivePrompt(),
            justifications,
            transcript,
            provenance.get().trace()));
  }

  /** @param confidence confianza guardada, nula antes de la US #4423
   * @param effectivePrompt prompt efectivo guardado
   * @param trace traza de la operación que evaluó */
  private record Provenance(BigDecimal confidence, String effectivePrompt, Trace trace) { }

  /** @param requestId X-Request-Id de la operación que evaluó
   * @param traceparent traceparent W3C de la operación que evaluó */
  public record Trace(String requestId, String traceparent) { }

  /** @param confidence confianza del evaluador, 0.00 a 1.00
   * @param effectivePrompt prompt de sistema con que se evaluó (nunca sale)
   * @param justifications justificación breve por clave de dimensión
   * @param transcriptJson transcripción evaluada, como texto JSON
   * @param trace traza de la operación que evaluó */
  public record EvaluationExplanation(
      BigDecimal confidence,
      String effectivePrompt,
      Map<String, String> justifications,
      String transcriptJson,
      Trace trace) { }

  /** Toma un candado de la transacción sobre el intento. Serializa a quienes
   * lo resuelven a la vez (listener y worker) y se suelta al terminar.
   * @param attemptId intento que se va a resolver */
  @Override
  public void lockAttempt(UUID attemptId) {
    jdbc.queryForList(
        "select pg_advisory_xact_lock(hashtextextended(?::text, 0))", attemptId.toString());
  }

  /** @param attemptId identificador del intento cerrado
   * @return la evaluación con sus dimensiones, si existe */
  public Optional<EvaluationRow> findByAttempt(UUID attemptId) {
    return jdbc.query(
            SELECT_EVALUATION_BY_ATTEMPT,
            (rs, rowNum) -> mapEvaluation(rs),
            attemptId,
            organizationScope.organizationFilter())
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean alreadyEvaluated(UUID attemptId) {
    return findByAttempt(attemptId).isPresent();
  }

  /** Finds learner and cohort metadata for an evaluated attempt.
   * @param attemptId evaluated attempt identifier
   * @return published metadata when present */
  @Override
  public Optional<PublishedEvaluationAttempt> findPublishedByAttempt(UUID attemptId) {
    return findByAttempt(attemptId)
        .map(row -> new PublishedEvaluationAttempt(
            row.id(), row.learnerId(), row.courseCohortId(), row.createdAt()));
  }

  /** Finds the original score snapshot used for a correction.
   * @param attemptId evaluated attempt identifier
   * @return correction baseline when present */
  @Override
  public Optional<PublishedEvaluationForCorrection> findPublishedForCorrection(UUID attemptId) {
    return findByAttempt(attemptId)
        .map(row -> new PublishedEvaluationForCorrection(
            row.id(),
            row.learnerId(),
            row.courseCohortId(),
            row.rubricVersionId(),
            row.score(),
            row.dimensions().stream()
                .map(dimension -> new PublishedEvaluationForCorrection.DimensionScore(
                    dimension.dimensionKey(),
                    dimension.displayOrder(),
                    dimension.score(),
                    dimension.weight()))
                .toList()));
  }

  /** Reads what releasing a held score needs: versions, scores, weights
   * and justifications.
   * @param attemptId evaluated attempt identifier
   * @return the evaluation when it exists in the current scope */
  @Override
  public Optional<PublishedEvaluationForRelease> findForRelease(UUID attemptId) {
    return findByAttempt(attemptId)
        .map(row -> new PublishedEvaluationForRelease(
            row.learnerId(),
            new PublishedEvaluationForRelease.Rubric(
                row.versions().rubricVersionId(),
                row.versions().rubricKind(),
                row.versions().provider(),
                row.versions().modelVersionId()),
            row.score(),
            row.dimensions().stream()
                .map(dimension -> new PublishedEvaluationForRelease.Dimension(
                    dimension.dimensionKey(), dimension.weight(), dimension.score()))
                .toList(),
            findExplanation(row.id())
                .map(EvaluationExplanation::justifications)
                .orElse(Map.of()),
            withoutCalibrationRun(row.id())));
  }

  private boolean withoutCalibrationRun(UUID evaluationId) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT calibration_run_id IS NULL FROM llm.published_evaluations WHERE id = ?",
            Boolean.class,
            evaluationId));
  }

  /** Finds the published score and explanation visible to the learner.
   * @param attemptId evaluated attempt identifier
   * @return learner-visible result when present */
  @Override
  public Optional<PublishedLearnerEvaluation> findForLearner(UUID attemptId) {
    return findByAttempt(attemptId)
        .map(row -> {
          EvaluationExplanation explanation = findExplanation(row.id()).orElse(null);
          return new PublishedLearnerEvaluation(
              new PublishedLearnerEvaluation.Identity(
                  row.id(), row.attemptId(), row.learnerId(), row.courseCohortId()),
              new PublishedLearnerEvaluation.Result(
                  row.score(), row.rubricVersionId(), row.createdAt()),
              explanation == null ? null : explanation.transcriptJson(),
              explanation == null ? Map.of() : explanation.justifications(),
              row.dimensions().stream()
                  .map(dimension -> new PublishedLearnerEvaluation.Dimension(
                      dimension.dimensionKey(),
                      dimension.label(),
                      dimension.weight(),
                      dimension.score()))
                  .toList());
        });
  }

  /** Reads the owner without binding the row organization to the request.
   * @param attemptId evaluated attempt identifier
   * @return learner and organization of the row when present */
  @Override
  public Optional<PublishedEvaluationOwner> findOwnerByAttempt(UUID attemptId) {
    return jdbc.query(
            SELECT_OWNER_BY_ATTEMPT,
            (rs, rowNum) -> new PublishedEvaluationOwner(
                rs.getObject("learner_id", UUID.class),
                rs.getObject("organization_id", UUID.class)),
            attemptId,
            organizationScope.organizationFilter())
        .stream()
        .findFirst();
  }

  private EvaluationRow mapEvaluation(ResultSet rs) throws SQLException {
    organizationScope.bindResourceOrganization(rs.getObject("organization_id", UUID.class));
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
        evaluationId,
        organizationScope.organizationFilter());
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
