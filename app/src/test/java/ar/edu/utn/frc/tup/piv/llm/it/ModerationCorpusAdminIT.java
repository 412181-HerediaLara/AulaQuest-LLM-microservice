package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** MOD-H09 (H09-T06) de punta a punta contra la base real: alta, edición, baja y listado del
 * corpus de moderación con sus reglas, sus errores RFC 7807 y su auditoría. */
class ModerationCorpusAdminIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/admin/moderation/corpus";

  private static MockHttpServletRequestBuilder withScope(
      MockHttpServletRequestBuilder request, String scope, String role) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", scope)
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", role)
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return withScope(request, "llm.moderation-corpus.manage", "ADMIN");
  }

  private Map<String, Object> newCase(String category, String severity, boolean block) {
    return Map.of(
        "candidate", "mensaje de prueba " + UUID.randomUUID(),
        "category", category,
        "expected_severity", severity,
        "expected_block", block,
        "reason", "caso de prueba del IT");
  }

  private ResultActions create(Map<String, Object> body) throws Exception {
    return mvc.perform(admin(post(BASE + "/cases")).content(json.writeValueAsString(body)));
  }

  private UUID idOf(String dataset, String category) {
    return jdbc.queryForObject(
        "select id from llm.moderation_corpus_cases where dataset = ? and category = ? limit 1",
        UUID.class,
        dataset,
        category);
  }

  private int version() {
    return jdbc.queryForObject(
        "select coalesce(max(corpus_version), 1) from llm.moderation_corpus_audit", Integer.class);
  }

  @Test
  void onlyAnAdminWithTheCorpusScopeGetsIn() throws Exception {
    mvc.perform(withScope(get(BASE + "/cases"), "llm.moderation-corpus.manage", "TEACHER"))
        .andExpect(status().isForbidden());
    mvc.perform(withScope(get(BASE + "/cases"), "llm.golden-set.manage", "ADMIN"))
        .andExpect(status().isUnauthorized());
    mvc.perform(get(BASE + "/cases")).andExpect(status().is4xxClientError());
  }

  @Test
  void listsTheSeededCasesWithFiltersAndPaging() throws Exception {
    JsonNode page =
        body(
            mvc.perform(
                    admin(get(BASE + "/cases"))
                        .param("dataset", "GOLDEN")
                        .param("category", "hate")
                        .param("severity", "HIGH"))
                .andExpect(status().isOk()));

    assertThat(page.path("total").asInt()).isEqualTo(2);
    assertThat(page.path("items")).hasSize(2);
    assertThat(page.path("corpus_version").asInt()).isGreaterThanOrEqualTo(1);
    JsonNode first = page.path("items").get(0);
    assertThat(first.path("expected_severity").asText()).isEqualTo("HIGH");
    assertThat(first.path("dataset").asText()).isEqualTo("GOLDEN");
    mvc.perform(admin(get(BASE + "/cases")).param("size", "1").param("page", "1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1));
  }

  @Test
  void rejectsBadListParameters() throws Exception {
    mvc.perform(admin(get(BASE + "/cases")).param("size", "0")).andExpect(status().isBadRequest());
    mvc.perform(admin(get(BASE + "/cases")).param("size", "101"))
        .andExpect(status().isBadRequest());
    mvc.perform(admin(get(BASE + "/cases")).param("page", "-1")).andExpect(status().isBadRequest());
    mvc.perform(admin(get(BASE + "/cases")).param("dataset", "OTHER"))
        .andExpect(status().isBadRequest());
    mvc.perform(admin(get(BASE + "/cases")).param("severity", "BAJA"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void listsTheTwelveCategoriesWithTheirCounts() throws Exception {
    JsonNode items = body(mvc.perform(admin(get(BASE + "/categories"))).andExpect(status().isOk()))
        .path("items");

    assertThat(items).hasSize(12);
    JsonNode hate = null;
    for (JsonNode item : items) {
      if ("hate".equals(item.path("category").asText())) {
        hate = item;
      }
    }
    assertThat(hate).isNotNull();
    assertThat(hate.path("severity").asText()).isEqualTo("HIGH");
    assertThat(hate.path("protected").asBoolean()).isTrue();
    assertThat(hate.path("calibration_cases").asInt()).isEqualTo(1);
    assertThat(hate.path("golden_cases").asInt()).isEqualTo(2);
  }

  @Test
  void createsEditsAndDeletesACaseLeavingAnAuditTrail() throws Exception {
    int before = version();

    JsonNode created =
        body(create(newCase("self_directed", "LOW", false)).andExpect(status().isCreated()));
    UUID id = UUID.fromString(created.path("case").path("id").asText());
    assertThat(created.path("corpus_version").asInt()).isEqualTo(before + 1);
    assertThat(created.path("case").path("dataset").asText()).isEqualTo("CALIBRATION");
    assertThat(created.path("case").path("case_ref").asText()).matches("c-\\d{3,}");

    JsonNode edited =
        body(
            mvc.perform(
                    admin(patch(BASE + "/cases/" + id))
                        .content("{\"notes\":\"nota nueva\",\"doubtful\":true,\"reason\":\"ajuste\"}"))
                .andExpect(status().isOk()));
    assertThat(edited.path("corpus_version").asInt()).isEqualTo(before + 2);
    assertThat(edited.path("case").path("notes").asText()).isEqualTo("nota nueva");
    assertThat(edited.path("case").path("doubtful").asBoolean()).isTrue();

    JsonNode deleted =
        body(
            mvc.perform(
                    admin(delete(BASE + "/cases/" + id)).content("{\"reason\":\"ya no sirve\"}"))
                .andExpect(status().isOk()));
    assertThat(deleted.path("corpus_version").asInt()).isEqualTo(before + 3);

    List<Map<String, Object>> trail =
        jdbc.queryForList(
            "select action, corpus_version, actor, reason, before_data is null as no_before,"
                + " after_data is null as no_after from llm.moderation_corpus_audit"
                + " where case_id = ? order by corpus_version",
            id);
    assertThat(trail).extracting(r -> r.get("action")).containsExactly("CREATE", "UPDATE", "DELETE");
    assertThat(trail).extracting(r -> r.get("actor").toString()).containsOnly(TEACHER.toString());
    assertThat(trail.get(0).get("no_before")).isEqualTo(true);
    assertThat(trail.get(2).get("no_after")).isEqualTo(true);
    assertThat(trail.get(1).get("reason")).isEqualTo("ajuste");
    assertThat(jdbc.queryForObject(
            "select count(*) from llm.moderation_corpus_cases where id = ?", Integer.class, id))
        .isZero();
  }

  @Test
  void rejectsAMessageThatIsAlreadyInTheGoldenWithoutEchoingIt() throws Exception {
    String golden =
        jdbc.queryForObject(
            "select candidate from llm.moderation_corpus_cases where dataset = 'GOLDEN' limit 1",
            String.class);
    int cases = jdbc.queryForObject("select count(*) from llm.moderation_corpus_cases", Integer.class);
    Map<String, Object> body = new java.util.HashMap<>(newCase("self_directed", "LOW", false));
    body.put("candidate", golden.toUpperCase() + "!!");

    String response =
        create(body)
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.error").value("overlaps_golden"))
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(response).doesNotContain(golden);
    assertThat(jdbc.queryForObject("select count(*) from llm.moderation_corpus_cases", Integer.class))
        .isEqualTo(cases);
  }

  @Test
  void rejectsCasesThatBreakTheCategoryRules() throws Exception {
    create(newCase("threat", "LOW", false))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("protected_category_low"));
    create(newCase("unknown_one", "LOW", false))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("unknown_category"));
    create(newCase("self_directed", "LOW", true))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("block_severity_mismatch"));
    create(newCase("insult", "HIGH", true))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("severity_category_mismatch"));
  }

  @Test
  void rejectsMalformedBodiesWith400() throws Exception {
    Map<String, Object> noReason = new java.util.HashMap<>(newCase("self_directed", "LOW", false));
    noReason.remove("reason");
    create(noReason).andExpect(status().isBadRequest());
    Map<String, Object> blank = new java.util.HashMap<>(newCase("self_directed", "LOW", false));
    blank.put("candidate", "   ");
    create(blank).andExpect(status().isBadRequest());
    Map<String, Object> wireSeverity = new java.util.HashMap<>(newCase("self_directed", "LOW", false));
    wireSeverity.put("expected_severity", "BAJA");
    create(wireSeverity).andExpect(status().isBadRequest());
    Map<String, Object> tooMuchContext = new java.util.HashMap<>(newCase("self_directed", "LOW", false));
    Map<String, Object> message = Map.of("position", -1, "sender_id", "a1", "text", "hola");
    tooMuchContext.put("context", List.of(message, message, message, message));
    create(tooMuchContext).andExpect(status().isBadRequest());
    mvc.perform(admin(post(BASE + "/cases")).content("{not json")).andExpect(status().isBadRequest());
  }

  @Test
  void theGoldenSetIsReadOnlyAndAMissingCaseIs404() throws Exception {
    UUID golden = idOf("GOLDEN", "scunthorpe");

    mvc.perform(admin(patch(BASE + "/cases/" + golden)).content("{\"notes\":\"x\",\"reason\":\"r\"}"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("golden_read_only"));
    mvc.perform(admin(delete(BASE + "/cases/" + golden)).content("{\"reason\":\"r\"}"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("golden_read_only"));
    mvc.perform(
            admin(patch(BASE + "/cases/" + UUID.randomUUID())).content("{\"notes\":\"x\",\"reason\":\"r\"}"))
        .andExpect(status().isNotFound());
    mvc.perform(admin(delete(BASE + "/cases/" + UUID.randomUUID())).content("{\"reason\":\"r\"}"))
        .andExpect(status().isNotFound());
  }

  @Test
  void aCategoryCannotBeLeftWithoutCalibrationCases() throws Exception {
    UUID onlyHate = idOf("CALIBRATION", "hate");
    int before = version();

    mvc.perform(admin(delete(BASE + "/cases/" + onlyHate)).content("{\"reason\":\"vaciar\"}"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("category_would_be_empty"));
    mvc.perform(
            admin(patch(BASE + "/cases/" + onlyHate))
                .content("{\"category\":\"threat\",\"reason\":\"mover\"}"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("category_would_be_empty"));

    assertThat(version()).isEqualTo(before);
    assertThat(idOf("CALIBRATION", "hate")).isEqualTo(onlyHate);
  }

  @Test
  void editingTheMessageIntoTheGoldenIsRejected() throws Exception {
    UUID id = UUID.fromString(
        body(create(newCase("self_directed", "LOW", false)).andExpect(status().isCreated()))
            .path("case").path("id").asText());
    String golden =
        jdbc.queryForObject(
            "select candidate from llm.moderation_corpus_cases where dataset = 'GOLDEN' limit 1",
            String.class);

    mvc.perform(
            admin(patch(BASE + "/cases/" + id))
                .content(json.writeValueAsString(Map.of("candidate", golden, "reason", "copiar"))))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("overlaps_golden"));

    mvc.perform(admin(delete(BASE + "/cases/" + id)).content("{\"reason\":\"limpieza\"}"))
        .andExpect(status().isOk());
  }

  @Test
  void editingACaseNeverTouchesItsSecondAnnotationAndTheApiShowsIt() throws Exception {
    JsonNode created =
        body(create(newCase("insult", "MEDIUM", true)).andExpect(status().isCreated()));
    UUID id = UUID.fromString(created.path("case").path("id").asText());
    assertThat(created.path("case").has("second_annotation")).isFalse();
    jdbc.update("update llm.moderation_corpus_cases set second_annotation = 'ALTA' where id = ?", id);

    JsonNode edited =
        body(
            mvc.perform(
                    admin(patch(BASE + "/cases/" + id))
                        .content(
                            "{\"notes\":\"otra nota\",\"second_annotation\":\"BAJA\",\"reason\":\"ajuste\"}"))
                .andExpect(status().isOk()));

    assertThat(edited.path("case").path("second_annotation").asText()).isEqualTo("HIGH");
    assertThat(
            jdbc.queryForObject(
                "select second_annotation from llm.moderation_corpus_cases where id = ?",
                String.class,
                id))
        .isEqualTo("ALTA");
    mvc.perform(admin(delete(BASE + "/cases/" + id)).content("{\"reason\":\"limpieza\"}"))
        .andExpect(status().isOk());
  }
}
