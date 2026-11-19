package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.AiDoubtResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.AttemptEvaluationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.TeacherEvaluationSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDoubtView;
import ar.edu.utn.frc.tup.piv.llm.application.model.LearnerEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationState;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubtState;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** R4: los contratos de la nota dudosa coinciden con lo que el servicio escribe y con lo que el
 * front espera, campo por campo (modelos de {@code ai-grade-review.models.ts}). */
class EvaluationDoubtContractTest {
  private static final Path OPENAPI = Path.of("..", "docs", "contracts", "llm-service.openapi.yaml");
  private static final Path ASYNCAPI = Path.of("..", "docs", "contracts", "llm-service.asyncapi.yaml");
  private static final ObjectMapper JSON = new ObjectMapper()
      .findAndRegisterModules()
      .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
      .setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL);

  @SuppressWarnings("unchecked")
  private static Map<String, Object> load(Path path) throws IOException {
    try (InputStream in = Files.newInputStream(path)) {
      return new Yaml().load(in);
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> schema(Map<String, Object> doc, String name) {
    var components = (Map<String, Object>) doc.get("components");
    return (Map<String, Object>) ((Map<String, Object>) components.get("schemas")).get(name);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> properties(Map<String, Object> schema) {
    return (Map<String, Object>) schema.get("properties");
  }

  private static AiDoubtView view() throws IOException {
    JsonNode team = JSON.readTree("""
        {"clarity": {"a": {"level": "L3", "score": 80, "quote": "usé una lista"},
                     "b": {"level": "L2", "score": 60, "quote": "pedí el código"},
                     "arbiter": {"decision": "A", "rule": "R2", "reason": "la cita de A es del alumno"}}}
        """);
    return new AiDoubtView(
        EvaluationDoubtState.UNDER_REVIEW,
        List.of(new AiDoubtView.Repetition(40, Map.of("clarity", 30)),
            new AiDoubtView.Repetition(80, Map.of("clarity", 85))),
        List.of("clarity"), Instant.parse("2026-11-19T06:00:00Z"), team);
  }

  @Test
  void theWireNamesOfAiDoubtAreExactlyTheOnesTheFrontReads() throws IOException {
    JsonNode wire = JSON.valueToTree(AiDoubtResponse.from(view()));

    assertThat(fieldNames(wire)).containsExactlyInAnyOrder(
        "state", "repetitions", "disagreeing_dimensions", "review_due_at", "team");
    assertThat(wire.get("state").asText()).isEqualTo("UNDER_REVIEW");
    assertThat(fieldNames(wire.get("repetitions").get(0))).containsExactlyInAnyOrder("score", "dimensions");
    assertThat(wire.get("review_due_at").asText()).isEqualTo("2026-11-19T06:00:00Z");
    JsonNode clarity = wire.get("team").get("clarity");
    assertThat(fieldNames(clarity)).containsExactlyInAnyOrder("a", "b", "arbiter");
    assertThat(fieldNames(clarity.get("a"))).containsExactlyInAnyOrder("level", "score", "quote");
    assertThat(fieldNames(clarity.get("arbiter"))).containsExactlyInAnyOrder("decision", "rule", "reason");
  }

  @Test
  void theOpenApiSchemaDeclaresTheSameFieldsTheServiceWrites() throws IOException {
    var doc = load(OPENAPI);
    JsonNode wire = JSON.valueToTree(AiDoubtResponse.from(view()));

    var aiDoubt = properties(schema(doc, "AiDoubt"));
    assertThat(aiDoubt.keySet()).containsExactlyInAnyOrderElementsOf(fieldNames(wire));
    var member = properties(schema(doc, "AiTeamMemberVerdict"));
    assertThat(member.keySet()).containsExactlyInAnyOrderElementsOf(fieldNames(wire.get("team").get("clarity").get("a")));
    @SuppressWarnings("unchecked")
    var team = (Map<String, Object>) ((Map<String, Object>) aiDoubt.get("team")).get("additionalProperties");
    assertThat(properties(team).keySet()).containsExactlyInAnyOrder("a", "b", "arbiter");
    // B7: el árbitro se publica como el lado elegido o duda, nunca como CHOSEN.
    @SuppressWarnings("unchecked")
    var decision = (Map<String, Object>) properties((Map<String, Object>) properties(team).get("arbiter")).get("decision");
    assertThat(decision.get("enum")).isEqualTo(List.of("A", "B", "DOUBT"));
    assertThat(schema(doc, "AiDoubtState").get("enum"))
        .isEqualTo(List.of("UNDER_REVIEW", "CONFIRMED", "CORRECTED", "AUTO_RELEASED", "NOT_HELD"));
    assertThat(java.util.Arrays.stream(EvaluationDoubtState.values()).map(Enum::name).toList())
        .isEqualTo(schema(doc, "AiDoubtState").get("enum"));
  }

  @Test
  void bothTeacherResponsesCarryAiDoubtAsAnOptionalField() throws IOException {
    var doc = load(OPENAPI);
    for (String name : List.of("TeacherEvaluationSummaryResponse", "TeacherAttemptEvaluationResponse")) {
      var schema = schema(doc, name);
      assertThat(properties(schema)).containsKey("ai_doubt");
      @SuppressWarnings("unchecked")
      var required = (List<String>) schema.get("required");
      assertThat(required).doesNotContain("ai_doubt");
    }
    var summary = TeacherEvaluationSummaryResponse.from(new TeacherEvaluationSummary(
        UUID.randomUUID(), UUID.randomUUID(), TeacherEvaluationState.PUBLISHED, Instant.now(),
        new TeacherEvaluationSummary.Outcome(70, null, List.of()),
        new TeacherEvaluationSummary.Deferral(null, null)));
    assertThat(JSON.valueToTree(summary).has("ai_doubt")).as("sin duda el campo se omite").isFalse();
  }

  @Test
  void theDoubtFilterIsAnOptionalQueryParameterOfTheEvaluationsList() throws IOException {
    var doc = load(OPENAPI);
    @SuppressWarnings("unchecked")
    var paths = (Map<String, Object>) doc.get("paths");
    @SuppressWarnings("unchecked")
    var list = (Map<String, Object>) ((Map<String, Object>) paths.get("/courses/{courseId}/evaluations")).get("get");
    @SuppressWarnings("unchecked")
    var parameters = (List<Map<String, Object>>) list.get("parameters");

    var doubt = parameters.stream().filter(p -> "doubt".equals(p.get("name"))).findFirst().orElseThrow();
    assertThat(doubt.get("in")).isEqualTo("query");
    assertThat(doubt.get("required")).isEqualTo(false);
  }

  @Test
  void aHeldGradeReachesTheLearnerWithNoGradeFieldAtAll() throws IOException {
    JsonNode wire = JSON.valueToTree(AttemptEvaluationResponse.from(
        LearnerEvaluation.underReview(UUID.randomUUID(), UUID.randomUUID())));

    assertThat(fieldNames(wire)).containsExactlyInAnyOrder("attempt_id", "course_cohort_id", "review_state");
    assertThat(wire.get("review_state").asText()).isEqualTo("UNDER_REVIEW");
    var doc = load(OPENAPI);
    var learner = schema(doc, "LearnerEvaluation");
    assertThat(properties(learner)).containsKey("review_state");
    @SuppressWarnings("unchecked")
    var required = (List<String>) learner.get("required");
    assertThat(required).containsExactlyInAnyOrder("attempt_id", "course_cohort_id");
  }

  @Test
  void theNewConflictCodesAreInTheErrorCatalog() {
    assertThat(LlmErrorCode.from("LLM_GRADE_UNDER_REVIEW")).contains(LlmErrorCode.LLM_GRADE_UNDER_REVIEW);
    assertThat(LlmErrorCode.from("LLM_DOUBT_ALREADY_RELEASED")).contains(LlmErrorCode.LLM_DOUBT_ALREADY_RELEASED);
  }

  @Test
  void scoreUnderReviewIsDeclaredWithoutAnyGradeAndScoreCalculatedDoesNotChange() throws IOException {
    var doc = load(ASYNCAPI);
    var event = schema(doc, "ScoreUnderReviewEvent");
    @SuppressWarnings("unchecked")
    var all = (List<Map<String, Object>>) event.get("allOf");
    @SuppressWarnings("unchecked")
    var payload = (Map<String, Object>) ((Map<String, Object>) all.get(1).get("properties")).get("payload");

    assertThat(properties(payload).keySet()).containsExactlyInAnyOrder(
        "attempt_id", "course_cohort_id", "learner_id", "challenge_id", "review_due_at");
    assertThat(payload.get("required")).isEqualTo(
        List.of("attempt_id", "course_cohort_id", "learner_id", "challenge_id", "review_due_at"));
    assertThat(payload.get("additionalProperties")).isEqualTo(false);
    @SuppressWarnings("unchecked")
    var calculated = (List<Map<String, Object>>) schema(doc, "ScoreCalculatedEvent").get("allOf");
    @SuppressWarnings("unchecked")
    var calculatedPayload = (Map<String, Object>) ((Map<String, Object>) calculated.get(1).get("properties")).get("payload");
    assertThat(calculatedPayload.get("required")).isEqualTo(List.of(
        "attempt_id", "course_cohort_id", "learner_id", "rubric_version_id", "rubric_kind", "score", "dimensions", "evaluator"));
  }

  private static List<String> fieldNames(JsonNode node) {
    List<String> names = new ArrayList<>();
    node.fieldNames().forEachRemaining(names::add);
    return new ArrayList<>(new TreeSet<>(names));
  }
}
