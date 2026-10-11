package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** MOD-H09 (H09-T09): lo que la historia promete de punta a punta contra la base real. Completa a
 * los otros ITs del corpus con el formato RFC 7807, los límites de validación, los caminos
 * exitosos de edición (mensaje, categoría, contexto) y la concurrencia. */
class ModerationCorpusStoryIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/admin/moderation/corpus";

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", "llm.moderation-corpus.manage")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", "ADMIN")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static Map<String, Object> input(String category, String severity, boolean block) {
    Map<String, Object> body = new HashMap<>();
    body.put("candidate", "caso de la historia " + UUID.randomUUID());
    body.put("category", category);
    body.put("expected_severity", severity);
    body.put("expected_block", block);
    body.put("reason", "prueba de la historia");
    return body;
  }

  private ResultActions create(Map<String, Object> body) throws Exception {
    return mvc.perform(admin(post(BASE + "/cases")).content(json.writeValueAsString(body)));
  }

  private UUID created(Map<String, Object> body) throws Exception {
    return UUID.fromString(
        body(create(body).andExpect(status().isCreated())).path("case").path("id").asText());
  }

  private void remove(UUID id) throws Exception {
    mvc.perform(admin(delete(BASE + "/cases/" + id)).content("{\"reason\":\"limpieza\"}"))
        .andExpect(status().isOk());
  }

  private static Map<String, Object> message(int position, String text) {
    return Map.of("position", position, "sender_id", "a" + position, "text", text);
  }

  // ---- RFC 7807 -------------------------------------------------------------------------

  @Test
  void everyErrorIsAProblemDetailThatEchoesTheRequestIdAndNeverTheMessageText() throws Exception {
    String golden =
        jdbc.queryForObject(
            "select candidate from llm.moderation_corpus_cases where dataset = 'GOLDEN' limit 1",
            String.class);
    Map<String, Object> overlap = input("self_directed", "LOW", false);
    overlap.put("candidate", golden);

    String unprocessable =
        mvc.perform(
                admin(post(BASE + "/cases"))
                    .header("X-Request-Id", "req-422")
                    .content(json.writeValueAsString(overlap)))
            .andExpect(status().isUnprocessableEntity())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.status").value(422))
            .andExpect(jsonPath("$.error").value("overlaps_golden"))
            .andExpect(jsonPath("$.request_id").value("req-422"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(unprocessable).doesNotContain(golden);

    mvc.perform(
            admin(patch(BASE + "/cases/" + UUID.randomUUID()))
                .header("X-Request-Id", "req-404")
                .content("{\"notes\":\"x\",\"reason\":\"r\"}"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.error").value("not_found"))
        .andExpect(jsonPath("$.request_id").value("req-404"));

    mvc.perform(admin(post(BASE + "/cases")).header("X-Request-Id", "req-400").content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.error").value("validation_error"))
        .andExpect(jsonPath("$.request_id").value("req-400"));

    mvc.perform(
            get(BASE + "/cases")
                .header("X-Request-Id", "req-403")
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", "backoffice-service")
                .header("X-Service-Scopes", "llm.moderation-corpus.manage")
                .header("X-Delegated-User", TEACHER.toString())
                .header("X-User-Roles", "TEACHER"))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.error").value("forbidden"))
        .andExpect(jsonPath("$.request_id").value("req-403"));

    mvc.perform(
            get(BASE + "/cases")
                .header("X-Request-Id", "req-401")
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", "backoffice-service")
                .header("X-Service-Scopes", "llm.golden-set.manage")
                .header("X-Delegated-User", TEACHER.toString())
                .header("X-User-Roles", "ADMIN"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.request_id").value("req-401"));
  }

  @Test
  void withoutAnyIdentityNothingIsServed() throws Exception {
    mvc.perform(get(BASE + "/cases")).andExpect(status().is4xxClientError());
    mvc.perform(get(BASE + "/export").param("dataset", "GOLDEN"))
        .andExpect(status().is4xxClientError());
    mvc.perform(post(BASE + "/cases").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().is4xxClientError());
  }

  // ---- límites de validación (400) -------------------------------------------------------

  @Test
  void validationLimitsAreEnforcedWith400() throws Exception {
    Map<String, Object> longCandidate = input("self_directed", "LOW", false);
    longCandidate.put("candidate", "a".repeat(4097));
    create(longCandidate).andExpect(status().isBadRequest());

    Map<String, Object> longReason = input("self_directed", "LOW", false);
    longReason.put("reason", "r".repeat(501));
    create(longReason).andExpect(status().isBadRequest());

    Map<String, Object> badPosition = input("self_directed", "LOW", false);
    badPosition.put("context", List.of(message(2, "hola")));
    create(badPosition).andExpect(status().isBadRequest());

    Map<String, Object> longContext = input("self_directed", "LOW", false);
    longContext.put("context", List.of(message(-1, "t".repeat(513))));
    create(longContext).andExpect(status().isBadRequest());

    Map<String, Object> noSender = input("self_directed", "LOW", false);
    noSender.put("context", List.of(Map.of("position", -1, "text", "hola")));
    create(noSender).andExpect(status().isBadRequest());

    Map<String, Object> noCategory = input("self_directed", "LOW", false);
    noCategory.remove("category");
    create(noCategory).andExpect(status().isBadRequest());

    UUID id = created(input("self_directed", "LOW", false));
    mvc.perform(admin(patch(BASE + "/cases/" + id)).content("{\"notes\":\"x\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(admin(patch(BASE + "/cases/" + id)).content("{\"candidate\":\"  \",\"reason\":\"r\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(admin(delete(BASE + "/cases/" + id)).content("{}"))
        .andExpect(status().isBadRequest());
    remove(id);
  }

  @Test
  void aCandidateOfExactlyTheMaximumLengthIsAccepted() throws Exception {
    Map<String, Object> body = input("self_directed", "LOW", false);
    body.put("candidate", "k".repeat(4096));

    UUID id = created(body);

    remove(id);
  }

  // ---- caminos exitosos de edición -------------------------------------------------------

  @Test
  void aCaseKeepsItsContextAndEditingTheMessageUpdatesWhatTheSearchFinds() throws Exception {
    Map<String, Object> body = input("insult", "MEDIUM", true);
    body.put("context", List.of(message(-2, "primero"), message(-1, "segundo"), message(1, "tercero")));
    JsonNode written = body(create(body).andExpect(status().isCreated()));
    UUID id = UUID.fromString(written.path("case").path("id").asText());
    assertThat(written.path("case").path("context")).hasSize(3);
    assertThat(written.path("case").path("context").get(0).path("sender_id").asText()).isEqualTo("a-2");

    String newText = "texto editado " + UUID.randomUUID();
    JsonNode edited =
        body(
            mvc.perform(
                    admin(patch(BASE + "/cases/" + id))
                        .content(
                            json.writeValueAsString(
                                Map.of(
                                    "candidate", newText,
                                    "context", List.of(message(-1, "unico")),
                                    "reason", "cambio de mensaje"))))
                .andExpect(status().isOk()));

    assertThat(edited.path("case").path("candidate").asText()).isEqualTo(newText);
    assertThat(edited.path("case").path("context")).hasSize(1);
    assertThat(
            jdbc.queryForObject(
                "select candidate_normalized from llm.moderation_corpus_cases where id = ?",
                String.class,
                id))
        .isEqualTo(newText.toLowerCase().replace("-", " "));
    JsonNode found =
        body(mvc.perform(admin(get(BASE + "/suggestions")).param("q", "texto editado"))
            .andExpect(status().isOk()));
    assertThat(found.path("cases").findValuesAsText("id")).contains(id.toString());
    remove(id);
  }

  @Test
  void aCaseCanMoveToAnotherCategoryOfTheSameSeverity() throws Exception {
    UUID id = created(input("insult", "MEDIUM", true));
    long before = count("insult");

    JsonNode moved =
        body(
            mvc.perform(
                    admin(patch(BASE + "/cases/" + id))
                        .content(
                            "{\"category\":\"insult_context\",\"expected_severity\":\"MEDIUM\","
                                + "\"expected_block\":true,\"doubtful\":true,\"reason\":\"mover\"}"))
                .andExpect(status().isOk()));

    assertThat(moved.path("case").path("category").asText()).isEqualTo("insult_context");
    assertThat(moved.path("case").path("doubtful").asBoolean()).isTrue();
    assertThat(count("insult")).isEqualTo(before - 1);
    remove(id);
  }

  @Test
  void aPatchWithoutLabelFieldsOnlyChangesTheMessage() throws Exception {
    UUID id = created(input("self_directed", "LOW", false));

    mvc.perform(
            admin(patch(BASE + "/cases/" + id))
                .content("{\"candidate\":\"solo el mensaje " + UUID.randomUUID() + "\",\"reason\":\"r\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.case.category").value("self_directed"))
        .andExpect(jsonPath("$.case.expected_severity").value("LOW"));
    remove(id);
  }

  private long count(String category) {
    return jdbc.queryForObject(
        "select count(*) from llm.moderation_corpus_cases where dataset = 'CALIBRATION'"
            + " and category = ?",
        Long.class,
        category);
  }

  // ---- concurrencia ----------------------------------------------------------------------

  @Test
  void simultaneousWritesGetDistinctVersionsAndReferences() throws Exception {
    int writers = 8;
    ExecutorService pool = Executors.newFixedThreadPool(writers);
    try {
      List<Future<JsonNode>> results = new ArrayList<>();
      for (int i = 0; i < writers; i++) {
        Callable<JsonNode> call =
            () -> body(create(input("self_directed", "LOW", false)).andExpect(status().isCreated()));
        results.add(pool.submit(call));
      }
      Set<Integer> versions = new HashSet<>();
      Set<String> refs = new HashSet<>();
      List<UUID> ids = new ArrayList<>();
      for (Future<JsonNode> result : results) {
        JsonNode written = result.get();
        versions.add(written.path("corpus_version").asInt());
        refs.add(written.path("case").path("case_ref").asText());
        ids.add(UUID.fromString(written.path("case").path("id").asText()));
      }

      assertThat(versions).as("cada escritura recibe su propia versión").hasSize(writers);
      assertThat(refs).as("cada caso recibe su propia referencia").hasSize(writers);
      int min = versions.stream().min(Integer::compare).orElseThrow();
      int max = versions.stream().max(Integer::compare).orElseThrow();
      assertThat(max - min).as("las versiones son consecutivas").isEqualTo(writers - 1);
      for (UUID id : ids) {
        remove(id);
      }
    } finally {
      pool.shutdownNow();
    }
  }
}
