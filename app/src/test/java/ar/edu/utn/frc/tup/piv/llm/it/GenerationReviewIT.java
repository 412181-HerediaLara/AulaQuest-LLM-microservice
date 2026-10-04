package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.SampleCourseMaterial;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;

/**
 * T7: los 5 escenarios y los 9 criterios de la revisión de la H03 con PostgreSQL real y el productor
 * real. Cada escenario compara las preguntas no tocadas antes y después (CA2) y lee el registro.
 */
class GenerationReviewIT extends AbstractGenerationReviewIT {

  private static final String APPROVE = "{\"review_status\":\"APPROVED\"}";
  private static final String DISCARD = "{\"review_status\":\"DISCARDED\"}";
  private static final String EDIT =
      "{\"statement\":\"¿Enunciado editado con longitud suficiente?\","
          + "\"options\":[\"Uno\",\"Dos\",\"Tres\",\"Cuatro\"],\"correct_option_index\":0}";
  private static final String TRACE =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

  private JsonNode questionById(JsonNode draft, String id) {
    for (JsonNode question : draft.get("questions")) {
      if (id.equals(question.get("id").asText())) {
        return question;
      }
    }
    throw new AssertionError("No está la pregunta " + id);
  }

  private void assertOthersIdentical(JsonNode before, JsonNode after, String... changed) {
    List<String> changedIds = List.of(changed);
    for (JsonNode question : before.get("questions")) {
      String id = question.get("id").asText();
      if (!changedIds.contains(id)) {
        assertThat(questionById(after, id)).as("la pregunta %s no debía cambiar", id).isEqualTo(question);
      }
    }
  }

  private void review(String requestId, String questionId, String body) throws Exception {
    mvc.perform(
            asTeacher(put(draftBase(requestId) + "/questions/" + questionId + "/review"), COHORT)
                .content(body))
        .andExpect(status().isOk());
  }

  private void edit(String requestId, String questionId, String body) throws Exception {
    mvc.perform(
            asTeacher(patch(draftBase(requestId) + "/questions/" + questionId), COHORT)
                .content(body))
        .andExpect(status().isOk());
  }

  private void approvePending(String requestId) throws Exception {
    for (JsonNode question : draftOf(requestId).get("questions")) {
      if ("PENDING".equals(question.get("review_status").asText())) {
        review(requestId, question.get("id").asText(), APPROVE);
      }
    }
  }

  private void approveSet(String requestId, String body) throws Exception {
    mvc.perform(asTeacher(post(draftBase(requestId) + "/approval"), COHORT).content(body))
        .andExpect(status().isOk());
  }

  private long draftCount(String requestId) {
    Long count =
        jdbc.queryForObject(
            "select count(*) from llm.generation_drafts where generation_request_id = ?::uuid",
            Long.class,
            requestId);
    return count == null ? 0 : count;
  }

  private String failedQuestionId(JsonNode draft) {
    for (JsonNode question : draft.get("questions")) {
      if (question.get("generation_failed").asBoolean()) {
        return question.get("id").asText();
      }
    }
    throw new AssertionError("No hay ninguna pregunta fallida");
  }

  @Test
  void escenario1_editarDescartarYAprobarDejaLasDemasIgualesYLoRegistra() throws Exception {
    String requestId = readyWithDraft(BODY_15);
    JsonNode before = draftOf(requestId);
    assertThat(before.get("questions")).hasSize(15);
    for (JsonNode question : before.get("questions")) {
      assertThat(question.get("statement").asText()).isNotBlank();
      assertThat(question.get("source").get("text").asText()).isNotBlank();
      assertThat(question.get("source").get("page_number").asInt()).isGreaterThanOrEqualTo(1);
    }
    String edited = before.get("questions").get(0).get("id").asText();
    String discarded = before.get("questions").get(1).get("id").asText();

    edit(requestId, edited, EDIT);
    assertOthersIdentical(before, draftOf(requestId), edited);

    review(requestId, discarded, DISCARD);
    assertOthersIdentical(before, draftOf(requestId), edited, discarded);

    approvePending(requestId);
    mvc.perform(
            asTeacher(post(draftBase(requestId) + "/approval"), COHORT)
                .header("X-Request-Id", "req-set")
                .header("traceparent", TRACE)
                .content("{}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("APPROVED"))
        .andExpect(jsonPath("$.approved_by").value(TEACHER.toString()))
        .andExpect(jsonPath("$.counts.approved").value(14))
        .andExpect(jsonPath("$.counts.discarded").value(1));

    Map<String, Object> event =
        jdbc.queryForMap(
            "select actor_id, request_id, traceparent, after_state::text as after_state"
                + " from llm.generation_review_events where course_cohort_id = ? and action = 'SET_APPROVED'",
            COHORT);
    assertThat(event.get("actor_id")).isEqualTo(TEACHER);
    assertThat(event.get("request_id")).isEqualTo("req-set");
    assertThat(event.get("traceparent")).isEqualTo(TRACE);
    assertThat((String) event.get("after_state")).contains("approved").contains("retired_sources_acknowledged");
  }

  @Test
  void escenario2_aprobarConPendientesEsRechazadoConSusIdentificadores() throws Exception {
    String requestId = readyWithDraft(BODY_15);
    JsonNode before = draftOf(requestId);

    mvc.perform(asTeacher(post(draftBase(requestId) + "/approval"), COHORT).content("{}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("pending_questions"))
        .andExpect(jsonPath("$.pending_question_ids.length()").value(15));

    assertThat(draftOf(requestId)).isEqualTo(before);
  }

  @Test
  void escenario4_laVersionNuevaConservaLaAprobadaIntacta() throws Exception {
    String requestId = readyWithDraft(BODY_15);
    approvePending(requestId);
    approveSet(requestId, "{}");
    JsonNode approved = draftOf(requestId);

    mvc.perform(asTeacher(post(draftBase(requestId) + "/versions"), COHORT))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", Matchers.containsString("version=2")))
        .andExpect(jsonPath("$.version").value(2))
        .andExpect(jsonPath("$.status").value("IN_REVIEW"));

    assertThat(draftVersion(requestId, 1)).isEqualTo(approved);

    JsonNode version2 = draftOf(requestId);
    assertThat(version2.get("version").asInt()).isEqualTo(2);
    assertThat(version2.get("questions").findValuesAsText("review_status"))
        .allMatch("APPROVED"::equals);

    mvc.perform(asTeacher(post(draftBase(requestId) + "/versions"), COHORT))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("version_in_review_exists"));
  }

  @Test
  void escenario5_elCuartoPedidoDeRegeneracionEsRechazadoYLaPreguntaQuedaIgual() throws Exception {
    String requestId = readyWithDraft(BODY_15);
    JsonNode before = draftOf(requestId);
    String questionId = before.get("questions").get(0).get("id").asText();

    for (int used = 1; used <= 3; used++) {
      mvc.perform(
              asTeacher(
                  post(draftBase(requestId) + "/questions/" + questionId + "/regeneration"), COHORT))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.regenerations_used").value(used))
          .andExpect(jsonPath("$.review_status").value("PENDING"));
    }
    JsonNode afterThree = questionById(draftOf(requestId), questionId);

    mvc.perform(
            asTeacher(
                post(draftBase(requestId) + "/questions/" + questionId + "/regeneration"), COHORT))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("regeneration_limit_reached"))
        .andExpect(jsonPath("$.limit").value(3));
    assertThat(questionById(draftOf(requestId), questionId)).isEqualTo(afterThree);

    edit(requestId, questionId, EDIT);
    review(requestId, questionId, DISCARD);
    assertOthersIdentical(before, draftOf(requestId), questionId);
  }

  @Test
  void ca9_unaFuenteRetiradaInformaLasPreguntasAfectadas() throws Exception {
    String requestId = readyWithDraft(BODY_15);
    approvePending(requestId);
    material.retire(SampleCourseMaterial.NOTES.id());
    material.retire(SampleCourseMaterial.GUIDE.id());
    material.retire(EXTRA_DOC);
    try {
      mvc.perform(asTeacher(post(draftBase(requestId) + "/approval"), COHORT).content("{}"))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.error").value("retired_sources"))
          .andExpect(jsonPath("$.affected_question_ids.length()").value(15));

      approveSet(requestId, "{\"acknowledge_retired_sources\":true}");
      assertThat(draftOf(requestId).get("status").asText()).isEqualTo("APPROVED");
    } finally {
      material.addDocument(COHORT, SampleCourseMaterial.NOTES);
      material.addDocument(COHORT, SampleCourseMaterial.GUIDE);
      material.addDocument(
          COHORT,
          new ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument(
              EXTRA_DOC, "Ampliacion.pdf", 3));
    }
  }

  @Test
  void lasValidacionesDeEdicionYDictamenResponden400() throws Exception {
    String requestId = readyWithDraft(BODY_15);
    String mc = draftOf(requestId).get("questions").get(0).get("id").asText();

    List<String> invalidEdits =
        List.of(
            "{\"statement\":\"corto\",\"options\":[\"Uno\",\"Dos\",\"Tres\",\"Cuatro\"],\"correct_option_index\":0}",
            "{\"statement\":\"¿Enunciado editado con longitud suficiente?\",\"options\":[\"Uno\",\"Uno\",\"Tres\",\"Cuatro\"],\"correct_option_index\":0}",
            "{\"statement\":\"¿Enunciado editado con longitud suficiente?\",\"options\":[\"Uno\",\"Dos\",\"Tres\",\"Cuatro\"],\"correct_option_index\":9}",
            "{\"statement\":");
    for (String body : invalidEdits) {
      mvc.perform(asTeacher(patch(draftBase(requestId) + "/questions/" + mc), COHORT).content(body))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.error").value("validation_error"));
    }

    mvc.perform(
            asTeacher(put(draftBase(requestId) + "/questions/" + mc + "/review"), COHORT)
                .content("{\"review_status\":\"NOPE\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));

    mvc.perform(
            asTeacher(put(draftBase(requestId) + "/questions/" + mc + "/review"), COHORT)
                .content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"))
        .andExpect(jsonPath("$.violations[0]").value("review_status es obligatorio"));
  }

  @Test
  void unaPreguntaFallidaNoSePuedeAprobar() throws Exception {
    model.always(prompt -> prompt.contains("Tipo: TRUE_FALSE") ? "{}" : validFor(prompt));
    String requestId = readyWithDraft(BODY_15);
    String failed = failedQuestionId(draftOf(requestId));

    mvc.perform(
            asTeacher(put(draftBase(requestId) + "/questions/" + failed + "/review"), COHORT)
                .content(APPROVE))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"))
        .andExpect(jsonPath("$.violations").isNotEmpty());
  }

  @Test
  void preguntasORutasInexistentesResponden404() throws Exception {
    String requestId = readyWithDraft(BODY_15);
    String missingQuestion = UUID.randomUUID().toString();
    mvc.perform(
            asTeacher(patch(draftBase(requestId) + "/questions/" + missingQuestion), COHORT).content(EDIT))
        .andExpect(status().isNotFound());
    mvc.perform(
            asTeacher(
                    put(draftBase(requestId) + "/questions/" + missingQuestion + "/review"), COHORT)
                .content(APPROVE))
        .andExpect(status().isNotFound());
    mvc.perform(
            asTeacher(
                    post(draftBase(requestId) + "/questions/" + missingQuestion + "/regeneration"),
                    COHORT))
        .andExpect(status().isNotFound());

    String missingRequest = UUID.randomUUID().toString();
    mvc.perform(asTeacher(post(draftBase(missingRequest) + "/approval"), COHORT).content("{}"))
        .andExpect(status().isNotFound());
    mvc.perform(asTeacher(post(draftBase(missingRequest) + "/versions"), COHORT))
        .andExpect(status().isNotFound());
  }

  @Test
  void unaVersionAprobadaRechazaTodaEscritura() throws Exception {
    String requestId = readyWithDraft(BODY_15);
    approvePending(requestId);
    approveSet(requestId, "{}");
    String questionId = draftOf(requestId).get("questions").get(0).get("id").asText();

    mvc.perform(
            asTeacher(patch(draftBase(requestId) + "/questions/" + questionId), COHORT).content(EDIT))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("draft_not_editable"));
    mvc.perform(
            asTeacher(put(draftBase(requestId) + "/questions/" + questionId + "/review"), COHORT)
                .content(APPROVE))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("draft_not_editable"));
    mvc.perform(
            asTeacher(
                post(draftBase(requestId) + "/questions/" + questionId + "/regeneration"), COHORT))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("draft_not_editable"));
  }

  @Test
  void unProveedorCaidoAlRegenerarEs503YLaPreguntaNoCambia() throws Exception {
    String requestId = readyWithDraft(BODY_15);
    JsonNode before = draftOf(requestId);
    String questionId = before.get("questions").get(0).get("id").asText();
    model.failWith(new ProviderUnavailableException("Proveedor caído"));

    mvc.perform(
            asTeacher(
                post(draftBase(requestId) + "/questions/" + questionId + "/regeneration"), COHORT))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error").value("provider_unavailable"));

    assertThat(questionById(draftOf(requestId), questionId)).isEqualTo(questionById(before, questionId));
  }

  @Test
  void unReintentoDelTrabajoNoDuplicaElBorrador() throws Exception {
    String requestId = readyRequest(BODY_15);
    generate(requestId);
    int callsAfterFirst = model.calls();
    assertThat(draftCount(requestId)).isEqualTo(1);

    generate(requestId);

    assertThat(draftCount(requestId)).isEqualTo(1);
    assertThat(model.calls()).isEqualTo(callsAfterFirst);
  }

  @Test
  void lasTresRegeneracionesExitosasDejanElRegistroYLasDemasIntactas() throws Exception {
    String requestId = readyWithDraft(BODY_15);
    JsonNode before = draftOf(requestId);
    String questionId = before.get("questions").get(0).get("id").asText();

    List<String> statements = new ArrayList<>();
    for (int attempt = 0; attempt < 3; attempt++) {
      mvc.perform(
              asTeacher(
                  post(draftBase(requestId) + "/questions/" + questionId + "/regeneration"), COHORT))
          .andExpect(status().isOk());
      statements.add(questionById(draftOf(requestId), questionId).get("statement").asText());
    }
    assertThat(statements).doesNotContainNull();
    assertOthersIdentical(before, draftOf(requestId), questionId);
    Long events =
        jdbc.queryForObject(
            "select count(*) from llm.generation_review_events"
                + " where course_cohort_id = ? and question_id = ?::uuid and action = 'REGENERATED'",
            Long.class,
            COHORT,
            questionId);
    assertThat(events).isEqualTo(3L);
  }
}
