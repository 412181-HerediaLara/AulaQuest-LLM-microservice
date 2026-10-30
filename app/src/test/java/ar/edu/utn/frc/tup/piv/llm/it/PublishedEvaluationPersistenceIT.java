package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRows;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository.DimensionRow;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository.EvaluationRow;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationOwner;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Pruebas de integración sobre PostgreSQL real con Testcontainers para verificar
 * la persistencia inmutable de evaluaciones publicadas (US #368):
 * - append inserta fila madre y dimensiones hijas en llm.published_evaluations y dimensions.
 * - segundo append con el mismo attempt_id no inserta (devuelve vacío) y el índice único sigue rechazando un INSERT directo.
 * - UPDATE sobre published_evaluations es rechazado por el trigger prevent_evaluation_mutation.
 * - DELETE sobre published_evaluations es rechazado por el trigger prevent_evaluation_mutation.
 * - UPDATE sobre published_evaluation_dimensions es rechazado por el trigger.
 * - evaluated_content_hash coincide con el SHA-256 (64 hex) del contenido evaluado.
 */
class PublishedEvaluationPersistenceIT extends AbstractIntegrationIT {

  private static final String SEEDED_RUBRIC = "10000000-0000-0000-0000-000000000002";

  @Autowired
  private PublishedEvaluationRepository repository;

  @Autowired
  private OrganizationScopeContext organizationScope;

  private OrganizationScopeContext.Binding organizationBinding;

  /** The repository runs outside an HTTP request, so the test states its organization. */
  @BeforeEach
  void bindTestOrganization() {
    organizationBinding = organizationScope.bindOrganization(TestOrganization.ID);
  }

  @AfterEach
  void closeTestOrganization() {
    organizationBinding.close();
  }

  private String sha256(String text) {
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  @DisplayName("append inserta evaluación y dimensiones, y se recupera fielmente por attemptId")
  void appendInsertsMotherAndChildrenAndCanBeFound() {
    UUID attemptId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    UUID learnerId = UUID.randomUUID();
    UUID rubricVersionId = UUID.fromString(SEEDED_RUBRIC);
    String transcriptText = "[{\"role\":\"STUDENT\",\"content\":\"Hola evaluador\"}]";
    String contentHash = sha256(transcriptText);

    List<DimensionRow> dimensions = List.of(
        new DimensionRow(null, "clarity", "Claridad conceptual", new java.math.BigDecimal("60"), 1, 90),
        new DimensionRow(null, "efficiency", "Eficiencia de consulta", new java.math.BigDecimal("40"), 2, 85));

    EvaluationRow row = PublishedEvaluationRows.flat(
        null,
        attemptId,
        cohortId,
        learnerId,
        rubricVersionId,
        "MODULAR_CUSTOM",
        "fake",
        "fake-evaluator-v1",
        "p-1",
        "pol-1",
        contentHash,
        88,
        Instant.now(),
        dimensions);

    UUID savedId = repository.append(row).orElseThrow();
    assertThat(savedId).isNotNull();

    var found = repository.findByAttempt(attemptId);
    assertThat(found).isPresent();
    EvaluationRow persisted = found.get();
    assertThat(persisted.id()).isEqualTo(savedId);
    assertThat(persisted.attemptId()).isEqualTo(attemptId);
    assertThat(persisted.courseCohortId()).isEqualTo(cohortId);
    assertThat(persisted.learnerId()).isEqualTo(learnerId);
    assertThat(persisted.rubricVersionId()).isEqualTo(rubricVersionId);
    assertThat(persisted.rubricKind()).isEqualTo("MODULAR_CUSTOM");
    assertThat(persisted.score()).isEqualTo(88);
    assertThat(persisted.evaluatedContentHash()).isEqualTo(contentHash);
    assertThat(persisted.dimensions()).hasSize(2);
    assertThat(persisted.dimensions().get(0).dimensionKey()).isEqualTo("clarity");
    assertThat(persisted.dimensions().get(0).score()).isEqualTo(90);
    assertThat(persisted.dimensions().get(1).dimensionKey()).isEqualTo("efficiency");
    assertThat(persisted.dimensions().get(1).score()).isEqualTo(85);

    // El alumno delegado se valida contra la organización de la fila.
    assertThat(repository.findOwnerByAttempt(attemptId))
        .contains(new PublishedEvaluationOwner(learnerId, TestOrganization.ID));
    assertThat(repository.findOwnerByAttempt(UUID.randomUUID())).isEmpty();
  }

  @Test
  @DisplayName("segundo append del mismo attempt_id no inserta y el índice único sigue vigente")
  void aDuplicateAttemptIdIsNotStoredTwiceAndTheUniqueIndexStillHolds() {
    UUID attemptId = UUID.randomUUID();
    UUID rubricVersionId = UUID.fromString(SEEDED_RUBRIC);
    String contentHash = sha256("test-transcript");

    EvaluationRow first = PublishedEvaluationRows.flat(
        null,
        attemptId,
        UUID.randomUUID(),
        UUID.randomUUID(),
        rubricVersionId,
        "DEFAULT_INSTITUTIONAL",
        "fake",
        "fake-evaluator-v1",
        "",
        "",
        contentHash,
        80,
        Instant.now(),
        List.of(new DimensionRow(null, "autonomy", "Autonomía", new java.math.BigDecimal("100"), 1, 80)));

    repository.append(first);

    EvaluationRow duplicate = PublishedEvaluationRows.flat(
        null,
        attemptId,
        UUID.randomUUID(),
        UUID.randomUUID(),
        rubricVersionId,
        "DEFAULT_INSTITUTIONAL",
        "fake",
        "fake-evaluator-v1",
        "",
        "",
        contentHash,
        90,
        Instant.now(),
        List.of(new DimensionRow(null, "autonomy", "Autonomía", new java.math.BigDecimal("100"), 1, 90)));

    assertThat(repository.append(duplicate)).isEmpty();
    assertThat(repository.findByAttempt(attemptId).orElseThrow().score()).isEqualTo(80);
    assertThat(jdbc.queryForObject(
            "SELECT count(*) FROM llm.published_evaluations WHERE attempt_id = ?", Integer.class, attemptId))
        .isEqualTo(1);
    assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO llm.published_evaluations (attempt_id, course_cohort_id, learner_id,"
                + " rubric_version_id, rubric_kind, provider, model_version_id,"
                + " evaluated_content_hash, score, organization_id)"
                + " VALUES (?, gen_random_uuid(), gen_random_uuid(),"
                + " ?, 'DEFAULT_INSTITUTIONAL', 'fake', 'm', ?, 50,"
                + " 'a0000000-0000-4000-8000-000000000001'::uuid)",
            attemptId, rubricVersionId, contentHash))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("un UPDATE sobre published_evaluations es rechazado por el trigger append-only")
  void updateOnPublishedEvaluationsIsRejectedByTrigger() {
    UUID attemptId = UUID.randomUUID();
    UUID rubricVersionId = UUID.fromString(SEEDED_RUBRIC);
    String contentHash = sha256("test-trigger-update");

    EvaluationRow row = PublishedEvaluationRows.flat(
        null,
        attemptId,
        UUID.randomUUID(),
        UUID.randomUUID(),
        rubricVersionId,
        "DEFAULT_INSTITUTIONAL",
        "fake",
        "fake-evaluator-v1",
        "",
        "",
        contentHash,
        70,
        Instant.now(),
        List.of());

    UUID evalId = repository.append(row).orElseThrow();

    assertThatThrownBy(() -> jdbc.update(
        "UPDATE llm.published_evaluations SET score = 100 WHERE id = ?", evalId))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("Una evaluación publicada no se edita ni se borra");
  }

  @Test
  @DisplayName("un DELETE sobre published_evaluations es rechazado por el trigger append-only")
  void deleteOnPublishedEvaluationsIsRejectedByTrigger() {
    UUID attemptId = UUID.randomUUID();
    UUID rubricVersionId = UUID.fromString(SEEDED_RUBRIC);
    String contentHash = sha256("test-trigger-delete");

    EvaluationRow row = PublishedEvaluationRows.flat(
        null,
        attemptId,
        UUID.randomUUID(),
        UUID.randomUUID(),
        rubricVersionId,
        "DEFAULT_INSTITUTIONAL",
        "fake",
        "fake-evaluator-v1",
        "",
        "",
        contentHash,
        70,
        Instant.now(),
        List.of());

    UUID evalId = repository.append(row).orElseThrow();

    assertThatThrownBy(() -> jdbc.update(
        "DELETE FROM llm.published_evaluations WHERE id = ?", evalId))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("Una evaluación publicada no se edita ni se borra");
  }

  @Test
  @DisplayName("un UPDATE sobre published_evaluation_dimensions es rechazado por el trigger append-only")
  void updateOnPublishedEvaluationDimensionsIsRejectedByTrigger() {
    UUID attemptId = UUID.randomUUID();
    UUID rubricVersionId = UUID.fromString(SEEDED_RUBRIC);
    String contentHash = sha256("test-dim-trigger");

    UUID dimId = UUID.randomUUID();
    EvaluationRow row = PublishedEvaluationRows.flat(
        null,
        attemptId,
        UUID.randomUUID(),
        UUID.randomUUID(),
        rubricVersionId,
        "DEFAULT_INSTITUTIONAL",
        "fake",
        "fake-evaluator-v1",
        "",
        "",
        contentHash,
        85,
        Instant.now(),
        List.of(new DimensionRow(dimId, "autonomy", "Autonomía", new java.math.BigDecimal("100"), 1, 85)));

    repository.append(row);

    assertThatThrownBy(() -> jdbc.update(
        "UPDATE llm.published_evaluation_dimensions SET score = 99 WHERE id = ?", dimId))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("Una evaluación publicada no se edita ni se borra");
  }


  @Test
  @DisplayName("los pesos decimales sobreviven el viaje de ida y vuelta por NUMERIC(5,2)")
  void decimalWeightsSurviveTheRoundTrip() {
    UUID attemptId = UUID.randomUUID();
    UUID rubricId = UUID.fromString(SEEDED_RUBRIC);

    EvaluationRow row = PublishedEvaluationRows.flat(
        null,
        attemptId,
        UUID.randomUUID(),
        UUID.randomUUID(),
        rubricId,
        "MODULAR_CUSTOM",
        "fake",
        "fake-model",
        "p1",
        "pol",
        "xyz",
        80,
        Instant.now(),
        List.of(
            new DimensionRow(null, "dim1", "L1", new java.math.BigDecimal("33.33"), 1, 90),
            new DimensionRow(null, "dim2", "L2", new java.math.BigDecimal("33.33"), 2, 80),
            new DimensionRow(null, "dim3", "L3", new java.math.BigDecimal("33.34"), 3, 70)
        )
    );

    repository.append(row);

    java.util.Optional<EvaluationRow> recoveredOpt = repository.findByAttempt(attemptId);
    assertThat(recoveredOpt).isPresent();
    EvaluationRow recovered = recoveredOpt.get();

    assertThat(recovered.dimensions()).hasSize(3);
    assertThat(recovered.dimensions().get(0).weight()).isEqualByComparingTo(new java.math.BigDecimal("33.33"));
    assertThat(recovered.dimensions().get(0).weight().scale()).isEqualTo(2);
    assertThat(recovered.dimensions().get(1).weight()).isEqualByComparingTo(new java.math.BigDecimal("33.33"));
    assertThat(recovered.dimensions().get(2).weight()).isEqualByComparingTo(new java.math.BigDecimal("33.34"));
  }
}
