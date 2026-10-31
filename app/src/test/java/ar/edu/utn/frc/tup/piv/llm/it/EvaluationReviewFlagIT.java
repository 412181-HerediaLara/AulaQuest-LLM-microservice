package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationReviewFlagPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;

/** US #5002 (tareas #5028 y #5029) contra la base real: la marca de revisión se guarda una sola
 * vez por intento, no se puede modificar ni borrar, y el docente la ve solo en su curso. */
class EvaluationReviewFlagIT extends AbstractIntegrationIT {
  private static final String SEEDED_RUBRIC = "10000000-0000-0000-0000-000000000002";

  @Autowired private EvaluationReviewFlagPort flags;
  @Autowired private OrganizationScopeContext organizationScope;

  private OrganizationScopeContext.Binding organizationBinding;

  private final UUID course = UUID.randomUUID();

  /** The port runs outside an HTTP request, so the test states its organization. */
  @BeforeEach
  void bindTestOrganization() {
    organizationBinding = organizationScope.bindOrganization(TestOrganization.ID);
  }

  @AfterEach
  void closeTestOrganization() {
    organizationBinding.close();
  }

  /** Un intento diferido con señal que después se reintenta y se publica vuelve a guardar la
   * marca en cada pasada: tiene que seguir habiendo una sola fila, con las señales de la primera. */
  @Test
  void flaggingTheSameAttemptAgainKeepsASingleRowWithTheFirstSignals() {
    UUID attempt = UUID.randomUUID();

    flags.flag(attempt, course, List.of("score_instruction", "block_escape"));
    flags.flag(attempt, course, List.of("role_spoofing"));

    assertThat(
            jdbc.queryForList(
                "select array_to_string(signals, ',') from llm.evaluation_review_flags"
                    + " where attempt_id = ?",
                String.class,
                attempt))
        .containsExactly("score_instruction,block_escape");
  }

  @Test
  void aStoredFlagCannotBeUpdatedDeletedOrTruncated() {
    UUID attempt = UUID.randomUUID();
    flags.flag(attempt, course, List.of("score_instruction"));

    assertThatThrownBy(
            () ->
                jdbc.update(
                    "update llm.evaluation_review_flags set signals = '{role_spoofing}'"
                        + " where attempt_id = ?",
                    attempt))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () -> jdbc.update("delete from llm.evaluation_review_flags where attempt_id = ?", attempt))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.execute("truncate table llm.evaluation_review_flags"))
        .isInstanceOf(DataAccessException.class);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.evaluation_review_flags where attempt_id = ?",
                Integer.class,
                attempt))
        .isEqualTo(1);
  }

  @Test
  void aFlagWithoutSignalsIsRejectedByTheTable() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "insert into llm.evaluation_review_flags"
                        + " (attempt_id, course_cohort_id, signals, organization_id)"
                        + " values (?, ?, '{}', 'a0000000-0000-4000-8000-000000000001'::uuid)",
                    UUID.randomUUID(),
                    course))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void theTeacherSeesTheMarkOnPublishedAndDeferredAttemptsAndNoneOnTheRest() throws Exception {
    UUID flaggedPublished = published(course);
    UUID flaggedDeferred = deferred(course);
    UUID clean = published(course);
    flags.flag(flaggedPublished, course, List.of("score_instruction", "block_escape"));
    flags.flag(flaggedDeferred, course, List.of("role_spoofing"));

    JsonNode items = list(course);

    assertThat(item(items, flaggedPublished).get("needs_review").asBoolean()).isTrue();
    assertThat(item(items, flaggedPublished).get("review_signals"))
        .extracting(JsonNode::asText)
        .containsExactly("score_instruction", "block_escape");
    assertThat(item(items, flaggedDeferred).get("needs_review").asBoolean()).isTrue();
    assertThat(item(items, flaggedDeferred).get("review_signals"))
        .extracting(JsonNode::asText)
        .containsExactly("role_spoofing");
    assertThat(item(items, clean).get("needs_review").asBoolean()).isFalse();
    assertThat(item(items, clean).has("review_signals")).isFalse();
  }

  /** Aislamiento entre cursos: el docente del curso B no ve intentos ni marcas del curso A, y una
   * marca guardada con otra cohorte no se le atribuye a un intento de este curso. */
  @Test
  void aTeacherNeverSeesTheMarksOfAnotherCourse() throws Exception {
    UUID otherCourse = UUID.randomUUID();
    UUID foreign = published(otherCourse);
    UUID own = published(course);
    flags.flag(foreign, otherCourse, List.of("score_instruction"));
    flags.flag(own, otherCourse, List.of("role_spoofing"));

    JsonNode items = list(course);

    assertThat(items).hasSize(1);
    assertThat(item(items, own).get("needs_review").asBoolean()).isFalse();
    assertThat(items.toString()).doesNotContain(foreign.toString(), "score_instruction", "role_spoofing");
  }

  private JsonNode list(UUID courseId) throws Exception {
    return body(
            mvc.perform(asTeacher(get("/api/llm/courses/{c}/evaluations", courseId), courseId))
                .andExpect(status().isOk()))
        .get("items");
  }

  private static JsonNode item(JsonNode items, UUID attempt) {
    for (JsonNode item : items) {
      if (attempt.toString().equals(item.get("attempt_id").asText())) {
        return item;
      }
    }
    throw new AssertionError("el listado no trae el intento " + attempt);
  }

  private UUID published(UUID courseId) {
    UUID attempt = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO llm.published_evaluations (id, attempt_id, course_cohort_id, learner_id,"
            + " rubric_version_id, rubric_kind, provider, model_version_id, prompt_version,"
            + " policy_version, evaluated_content_hash, score, confidence, effective_prompt,"
            + " request_id, traceparent, organization_id)"
            + " VALUES (?, ?, ?, ?, ?::uuid, 'MODULAR_CUSTOM', 'fake',"
            + " 'fake-evaluator-v1', 'p-1', 'pol-1', ?, 80, 0.90, 'prompt', 'req-1', ?, '"
            + "a0000000-0000-4000-8000-000000000001'::uuid)",
        UUID.randomUUID(), attempt, courseId, UUID.randomUUID(), SEEDED_RUBRIC, "a".repeat(64),
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    return attempt;
  }

  private UUID deferred(UUID courseId) {
    UUID attempt = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO llm.deferred_evaluations (attempt_id, course_cohort_id, learner_id,"
            + " transcript, retry_count, state, last_reason, organization_id)"
            + " VALUES (?, ?, ?, '[]'::jsonb, 1, 'DEFERRED', 'MODEL_UNAVAILABLE',"
            + " 'a0000000-0000-4000-8000-000000000001'::uuid)",
        attempt, courseId, UUID.randomUUID());
    return attempt;
  }
}
