package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** MOD-H09 (H09-T07) contra la base real: el buscador del corpus sugiere casos y categorías desde
 * 2 caracteres, sin distinguir tildes ni mayúsculas, con tope de 10 y sin comodines. */
class ModerationCorpusSuggestionsIT extends AbstractIntegrationIT {
  private static final String URL = "/api/llm/admin/moderation/corpus/suggestions";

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

  private JsonNode suggest(String q) throws Exception {
    return body(mvc.perform(admin(get(URL)).param("q", q)).andExpect(status().isOk()));
  }

  @Test
  void findsAccentedMessagesTypingWithoutAccentsInAnyCase() throws Exception {
    JsonNode result = suggest("CALCULO");

    assertThat(result.path("cases")).isNotEmpty();
    for (JsonNode found : result.path("cases")) {
      assertThat(found.path("snippet").asText().toLowerCase()).contains("cálculo");
      assertThat(found.path("case_ref").asText()).matches("[cg]-\\d+");
    }
    assertThat(result.path("cases").findValuesAsText("dataset")).contains("CALIBRATION", "GOLDEN");
  }

  @Test
  void returnsAtMostTenCasesAndTenCategories() throws Exception {
    int matching =
        jdbc.queryForObject(
            "select count(*) from llm.moderation_corpus_cases where candidate_normalized ilike '%de%'",
            Integer.class);
    assertThat(matching).as("el corpus sembrado tiene al menos 10 casos con 'de'").isGreaterThan(10);

    JsonNode result = suggest("de");

    assertThat(result.path("cases")).hasSize(10);
    assertThat(result.path("categories").size()).isLessThanOrEqualTo(10);
  }

  @Test
  void suggestsCategoriesThatContainWhatWasTyped() throws Exception {
    JsonNode result = suggest("insult");

    java.util.List<String> names = new java.util.ArrayList<>();
    result.path("categories").forEach(c -> names.add(c.asText()));
    assertThat(names).contains("insult", "insult_context", "obfuscated_insult", "threat_insult");
    assertThat(suggest("insult context").path("categories").get(0).asText())
        .isEqualTo("insult_context");
  }

  @Test
  void aTextWithoutMatchesGivesEmptyLists() throws Exception {
    JsonNode result = suggest("zzqxjwv");

    assertThat(result.path("cases")).isEmpty();
    assertThat(result.path("categories")).isEmpty();
  }

  @Test
  void cutsEachSnippetAt120Characters() throws Exception {
    for (JsonNode found : suggest("de").path("cases")) {
      assertThat(found.path("snippet").asText().length()).isLessThanOrEqualTo(120);
    }
  }

  @Test
  void rejectsQueriesWithFewerThanTwoUsefulCharactersAndNeverUsesWildcards() throws Exception {
    mvc.perform(admin(get(URL)).param("q", "a")).andExpect(status().isBadRequest());
    mvc.perform(admin(get(URL)).param("q", " a ")).andExpect(status().isBadRequest());
    mvc.perform(admin(get(URL)).param("q", "")).andExpect(status().isBadRequest());
    mvc.perform(admin(get(URL))).andExpect(status().isBadRequest());
    mvc.perform(admin(get(URL)).param("q", "%_")).andExpect(status().isBadRequest());
    mvc.perform(admin(get(URL)).param("q", "'; drop table llm.moderation_corpus_cases; --"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.cases.length()").value(0));
    assertThat(jdbc.queryForObject("select count(*) from llm.moderation_corpus_cases", Integer.class))
        .isGreaterThanOrEqualTo(160);
  }

  @Test
  void needsTheAdminRoleAndTheCorpusScope() throws Exception {
    mvc.perform(
            get(URL)
                .param("q", "hola")
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", "backoffice-service")
                .header("X-Service-Scopes", "llm.moderation-corpus.manage")
                .header("X-Delegated-User", TEACHER.toString())
                .header("X-User-Roles", "TEACHER"))
        .andExpect(status().isForbidden());
    mvc.perform(
            get(URL)
                .param("q", "hola")
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", "backoffice-service")
                .header("X-Service-Scopes", "llm.golden-set.manage")
                .header("X-Delegated-User", TEACHER.toString())
                .header("X-User-Roles", "ADMIN"))
        .andExpect(status().isUnauthorized());
  }
}
