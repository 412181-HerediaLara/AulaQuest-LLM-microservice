package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.SampleCourseMaterial;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ModelUsage;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Aprobación del conjunto y versiones contra PostgreSQL real (EP-11·H03): completitud, al menos una
 * aprobada, fuentes retiradas con confirmación, inmutabilidad de la aprobada y el mismo 404 de la
 * autorización de T6. Los borradores se siembran con el almacén real; el productor simulado del IT
 * no crea contenido.
 */
@Import(TestCourseOwnershipConfiguration.class)
class GenerationDraftApprovalIT extends AbstractGenerationIT {

  @Autowired private GenerationDraftStore draftStore;

  private String base(String requestId) {
    return BASE + "/" + requestId + "/draft";
  }

  private String readyRequest() throws Exception {
    String id = accept(UUID.randomUUID());
    assertThat(runner.runNext()).isTrue();
    return id;
  }

  private static SourceFragment fragmentOf(MaterialDocument document) {
    return SampleCourseMaterial.fragmentsOf(document).get(0);
  }

  private static ReviewedQuestion question(
      int position, ReviewStatus status, SourceFragment source) {
    return new ReviewedQuestion(
        UUID.randomUUID(),
        position,
        QuestionType.MULTIPLE_CHOICE,
        Difficulty.MEDIUM,
        "Enunciado suficientemente largo de la pregunta " + position,
        new QuestionAnswer.Choice(List.of("Opción A", "Opción B", "Opción C"), 0),
        status,
        false,
        0,
        List.of(),
        source);
  }

  private ReviewDraft seedDraft(String requestId, ReviewedQuestion... questions) {
    ReviewDraft draft =
        ReviewDraft.initial(
            UUID.randomUUID(),
            UUID.fromString(requestId),
            COHORT,
            TEACHER,
            ModelUsage.none("v1"),
            List.of(questions),
            Instant.parse("2026-10-03T12:00:00Z"));
    return draftStore.saveInitialDraftIfAbsent(draft);
  }

  @Test
  void approvingTheSetStoresTheTeacherTheCountsAndTheStatus() throws Exception {
    String requestId = readyRequest();
    seedDraft(
        requestId,
        question(1, ReviewStatus.APPROVED, fragmentOf(SampleCourseMaterial.NOTES)),
        question(2, ReviewStatus.DISCARDED, fragmentOf(SampleCourseMaterial.NOTES)));

    mvc.perform(asTeacher(post(base(requestId) + "/approval"), COHORT).content("{}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("APPROVED"))
        .andExpect(jsonPath("$.approved_by").value(TEACHER.toString()))
        .andExpect(jsonPath("$.approved_at").exists())
        .andExpect(jsonPath("$.counts.approved").value(1))
        .andExpect(jsonPath("$.counts.discarded").value(1));

    Map<String, Object> row =
        jdbc.queryForMap(
            "select status, approved_by, approved_count, discarded_count from llm.generation_drafts"
                + " where generation_request_id = ?::uuid",
            requestId);
    assertThat(row.get("status")).isEqualTo("APPROVED");
    assertThat(row.get("approved_by")).isEqualTo(TEACHER);
    assertThat(((Number) row.get("approved_count")).intValue()).isEqualTo(1);
    assertThat(((Number) row.get("discarded_count")).intValue()).isEqualTo(1);
  }

  @Test
  void approvingWithPendingQuestionsIs409AndChangesNothing() throws Exception {
    String requestId = readyRequest();
    seedDraft(requestId, question(1, ReviewStatus.PENDING, fragmentOf(SampleCourseMaterial.NOTES)));

    mvc.perform(asTeacher(post(base(requestId) + "/approval"), COHORT).content("{}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("pending_questions"))
        .andExpect(jsonPath("$.pending_question_ids").isNotEmpty());

    assertThat(draftStatus(requestId)).isEqualTo("IN_REVIEW");
  }

  @Test
  void approvingWithEverythingDiscardedIs409() throws Exception {
    String requestId = readyRequest();
    seedDraft(
        requestId, question(1, ReviewStatus.DISCARDED, fragmentOf(SampleCourseMaterial.NOTES)));

    mvc.perform(asTeacher(post(base(requestId) + "/approval"), COHORT).content("{}"))
        .andExpect(status().isConflict());

    assertThat(draftStatus(requestId)).isEqualTo("IN_REVIEW");
  }

  @Test
  void aRetiredSourceIs409UnlessAcknowledged() throws Exception {
    String requestId = readyRequest();
    seedDraft(
        requestId,
        question(1, ReviewStatus.APPROVED, fragmentOf(SampleCourseMaterial.RETIRED)));

    mvc.perform(asTeacher(post(base(requestId) + "/approval"), COHORT).content("{}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("retired_sources"))
        .andExpect(jsonPath("$.affected_question_ids").isNotEmpty());

    mvc.perform(
            asTeacher(post(base(requestId) + "/approval"), COHORT)
                .content("{\"acknowledge_retired_sources\":true}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("APPROVED"));
  }

  @Test
  void aNewVersionCopiesTheQuestionsAndKeepsTheApprovedOneIntact() throws Exception {
    String requestId = readyRequest();
    seedDraft(
        requestId,
        question(1, ReviewStatus.APPROVED, fragmentOf(SampleCourseMaterial.NOTES)),
        question(2, ReviewStatus.DISCARDED, fragmentOf(SampleCourseMaterial.NOTES)));
    mvc.perform(asTeacher(post(base(requestId) + "/approval"), COHORT).content("{}"))
        .andExpect(status().isOk());

    mvc.perform(asTeacher(post(base(requestId) + "/versions"), COHORT))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", org.hamcrest.Matchers.containsString("version=2")))
        .andExpect(jsonPath("$.version").value(2))
        .andExpect(jsonPath("$.status").value("IN_REVIEW"))
        .andExpect(jsonPath("$.questions.length()").value(2))
        .andExpect(jsonPath("$.questions[0].review_status").value("APPROVED"))
        .andExpect(jsonPath("$.questions[1].review_status").value("DISCARDED"));

    mvc.perform(asTeacher(get(base(requestId) + "?version=1"), COHORT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("APPROVED"));

    mvc.perform(asTeacher(post(base(requestId) + "/versions"), COHORT))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("version_in_review_exists"));
  }

  @Test
  void anotherCourseGetsTheSame404AsAMissingDraft() throws Exception {
    String requestId = readyRequest();
    seedDraft(requestId, question(1, ReviewStatus.APPROVED, fragmentOf(SampleCourseMaterial.NOTES)));

    MvcResult foreign =
        mvc.perform(
                asTeacher(post(base(requestId) + "/approval"), UUID.randomUUID())
                    .content("{}")
                    .header("X-Request-Id", "req-404"))
            .andExpect(status().isNotFound())
            .andReturn();
    MvcResult missing =
        mvc.perform(
                asTeacher(
                        post("/api/llm/v1/courses/" + COHORT + "/generation-requests/"
                                + UUID.randomUUID() + "/draft/approval"),
                        COHORT)
                    .content("{}")
                    .header("X-Request-Id", "req-404"))
            .andExpect(status().isNotFound())
            .andReturn();

    // El `instance` es la ruta pedida y difiere por definición; el timestamp puede diferir si cruza el segundo.
    var foreignBody = (com.fasterxml.jackson.databind.node.ObjectNode)
        json.readTree(foreign.getResponse().getContentAsString());
    var missingBody = (com.fasterxml.jackson.databind.node.ObjectNode)
        json.readTree(missing.getResponse().getContentAsString());
    foreignBody.remove("instance");
    missingBody.remove("instance");
    foreignBody.remove("timestamp");
    missingBody.remove("timestamp");
    assertThat(foreignBody).isEqualTo(missingBody);
  }

  @Test
  void everyActionLeavesAnAuditEventWithActorTraceAndState() throws Exception {
    String requestId = readyRequest();
    ReviewDraft draft =
        seedDraft(requestId, question(1, ReviewStatus.PENDING, fragmentOf(SampleCourseMaterial.NOTES)));
    UUID questionId = draft.questions().get(0).id();
    String trace = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

    mvc.perform(
            asTeacher(patch(base(requestId) + "/questions/" + questionId), COHORT)
                .header("X-Request-Id", "req-edit")
                .header("traceparent", trace)
                .content(
                    "{\"statement\":\"¿Cuál es la función primordial de la clave primaria?\","
                        + "\"options\":[\"a\",\"b\",\"c\",\"d\"],\"correct_option_index\":0}"))
        .andExpect(status().isOk());
    mvc.perform(
            asTeacher(put(base(requestId) + "/questions/" + questionId + "/review"), COHORT)
                .header("X-Request-Id", "req-approved")
                .header("traceparent", trace)
                .content("{\"review_status\":\"APPROVED\"}"))
        .andExpect(status().isOk());
    mvc.perform(
            asTeacher(post(base(requestId) + "/approval"), COHORT)
                .header("X-Request-Id", "req-set")
                .header("traceparent", trace)
                .content("{}"))
        .andExpect(status().isOk());
    mvc.perform(
            asTeacher(post(base(requestId) + "/versions"), COHORT)
                .header("X-Request-Id", "req-version")
                .header("traceparent", trace))
        .andExpect(status().isCreated());

    Map<String, Object> edited = eventOf("EDITED");
    assertThat(edited.get("actor_id")).isEqualTo(TEACHER);
    assertThat(edited.get("request_id")).isEqualTo("req-edit");
    assertThat(edited.get("traceparent")).isEqualTo(trace);
    assertThat((String) edited.get("before_state")).contains("PENDING");
    assertThat((String) edited.get("after_state"))
        .doesNotContain("indicaciones")
        .doesNotContain("<fragmento>");
    assertThat(eventOf("APPROVED").get("question_id")).isEqualTo(questionId);
    assertThat(eventOf("SET_APPROVED")).isNotNull();
    assertThat(eventOf("VERSION_CREATED")).isNotNull();
  }

  private Map<String, Object> eventOf(String action) {
    return jdbc.queryForMap(
        "select actor_id, question_id, request_id, traceparent, action,"
            + " before_state::text as before_state, after_state::text as after_state"
            + " from llm.generation_review_events where course_cohort_id = ? and action = ?",
        COHORT,
        action);
  }

  private String draftStatus(String requestId) {
    return jdbc.queryForObject(
        "select status from llm.generation_drafts where generation_request_id = ?::uuid",
        String.class,
        requestId);
  }
}
