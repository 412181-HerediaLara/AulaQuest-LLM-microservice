package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationGoldenPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProvidersPort;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** MOD-H10a (H10a-T03) de punta a punta contra la base real: guardar, activar y volver atrás
 * versiones de política por HTTP, con sus errores RFC 7807. Las versiones que activa llevan los
 * mismos valores que el application.yml: la política activa vive en una base que comparten los
 * demás IT, así que activarla no les cambia ninguna severidad. */
class ModerationPolicyAdminIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/admin/moderation/policy";

  @Autowired private ModerationPolicyPort policies;
  @Autowired private ModerationGoldenPort golden;
  @Autowired private ModerationProvidersPort providers;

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

  /** Lo mismo que el application.yml, con el mapa de categorías del corpus sembrado. */
  private static Map<String, Object> versionBody(String reason) {
    Map<String, Object> body = new HashMap<>();
    body.put("thresholds", Map.of(
        "default", Map.of("media", 0.50, "alta", 0.85),
        "omni-moderation", Map.of("media", 0.86, "alta", 0.92),
        "llama-guard", Map.of("media", 0.50, "alta", 0.85)));
    Map<String, String> llamaGuardMap = Map.of(
        "THREAT", "HIGH", "COERCION", "HIGH", "DOXXING", "HIGH", "SELF_HARM", "HIGH",
        "HATE", "HIGH", "SEXUAL", "MEDIUM", "HARASSMENT", "MEDIUM", "INSULT", "MEDIUM",
        "OTHER", "MEDIUM");
    Map<String, String> jevMap = Map.of(
        "THREAT", "HIGH", "COERCION", "HIGH", "DOXXING", "HIGH", "SELF_HARM", "HIGH",
        "HATE", "HIGH", "SEXUAL", "MEDIUM", "HARASSMENT", "MEDIUM", "INSULT", "MEDIUM",
        "OTHER", "MEDIUM");
    body.put("provider_categories", Map.of("llama-guard", llamaGuardMap, "jev", jevMap));
    body.put("category_map", Map.ofEntries(
        Map.entry("insult", "INSULT"), Map.entry("insult_context", "INSULT"),
        Map.entry("obfuscated_insult", "INSULT"), Map.entry("threat", "THREAT"),
        Map.entry("threat_insult", "THREAT"), Map.entry("coercion", "COERCION"),
        Map.entry("hate", "HATE"), Map.entry("colloquial", "none"),
        Map.entry("colloquial_context", "none"), Map.entry("benign_trigger", "none"),
        Map.entry("scunthorpe", "none"), Map.entry("self_directed", "none")));
    body.put("reason", reason);
    return body;
  }

  private ResultActions createVersion(Map<String, Object> body) throws Exception {
    return mvc.perform(admin(post(BASE + "/versions")).content(json.writeValueAsString(body)));
  }

  /** Guarda una versión por HTTP; con examen aprobado, que es lo que exige la activación. */
  private int savedVersion() throws Exception {
    int version = savedWithoutExam();
    PolicyExams.passing(golden, providers, policies.find(version).orElseThrow());
    return version;
  }

  private int savedWithoutExam() throws Exception {
    String created = createVersion(versionBody("versión de prueba del IT"))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    return json.readTree(created).path("version").asInt();
  }

  private Integer activeVersion() throws Exception {
    JsonNode listing = json.readTree(mvc.perform(admin(get(BASE + "/versions")))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    return listing.has("active_version") ? listing.get("active_version").asInt() : null;
  }

  private ResultActions activate(int version, Integer expected, String key) throws Exception {
    Map<String, Object> body = new HashMap<>();
    body.put("version", version);
    body.put("reason", "activación de prueba del IT");
    if (expected != null) {
      body.put("expected_active_version", expected);
    }
    MockHttpServletRequestBuilder request = admin(post(BASE + "/activations"));
    if (key != null) {
      request = request.header("Idempotency-Key", key);
    }
    return mvc.perform(request.content(json.writeValueAsString(body)));
  }

  private static String newKey() {
    return UUID.randomUUID().toString();
  }

  @Test
  void onlyAnAdminWithTheCorpusScopeGetsIn() throws Exception {
    mvc.perform(withScope(get(BASE + "/versions"), "llm.moderation-corpus.manage", "TEACHER"))
        .andExpect(status().isForbidden());
    mvc.perform(withScope(get(BASE + "/activations"), "llm.golden-set.manage", "ADMIN"))
        .andExpect(status().isUnauthorized());
    mvc.perform(get(BASE + "/versions")).andExpect(status().is4xxClientError());
    mvc.perform(post(BASE + "/activations").contentType(MediaType.APPLICATION_JSON)
        .content("{}")).andExpect(status().is4xxClientError());
  }

  @Test
  void aSavedVersionComesBackWithTheCorpusMapTheGoldenAndTheAdmin() throws Exception {
    int version = savedVersion();

    mvc.perform(admin(get(BASE + "/versions")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].version").value(version))
        .andExpect(jsonPath("$.items[0].policy_hash").value(org.hamcrest.Matchers.hasLength(64)))
        .andExpect(jsonPath("$.items[0].golden_version").isNumber())
        .andExpect(jsonPath("$.items[0].corpus_policy.insult").value("MEDIUM"))
        .andExpect(jsonPath("$.items[0].corpus_policy.threat").value("HIGH"))
        .andExpect(jsonPath("$.items[0].corpus_policy.scunthorpe").value("LOW"))
        .andExpect(jsonPath("$.items[0].thresholds.omni-moderation.alta").value(0.92))
        .andExpect(jsonPath("$.items[0].provider_categories.llama-guard.THREAT").value("HIGH"))
        .andExpect(jsonPath("$.items[0].category_map.insult_context").value("INSULT"))
        .andExpect(jsonPath("$.items[0].actor").value(TEACHER.toString()))
        .andExpect(jsonPath("$.items[0].reason").value("versión de prueba del IT"));
  }

  @Test
  void anInvalidVersionIsRejectedWithAProblemAndNothingIsSaved() throws Exception {
    Map<String, Object> noReason = versionBody("  ");
    createVersion(noReason).andExpect(status().isBadRequest());

    Map<String, Object> badSeverity = versionBody("motivo");
    badSeverity.put("provider_categories", Map.of("llama-guard", Map.of("INSULT", "HUGE")));
    createVersion(badSeverity).andExpect(status().isBadRequest());

    Map<String, Object> inverted = versionBody("motivo");
    inverted.put("thresholds", Map.of("omni-moderation", Map.of("media", 0.9, "alta", 0.5)));
    createVersion(inverted).andExpect(status().isBadRequest());

    Map<String, Object> contradicts = versionBody("motivo");
    contradicts.put("provider_categories", Map.of("llama-guard", Map.of("INSULT", "HIGH")));
    createVersion(contradicts)
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("provider_category_mismatch"))
        .andExpect(jsonPath("$.status").value(422));

    Map<String, Object> unknown = versionBody("motivo");
    unknown.put("category_map", Map.of("no_existe", "INSULT"));
    createVersion(unknown)
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("category_map_unknown_category"));
  }

  @Test
  void activatingNeedsAnIdempotencyKeyAndAValidBody() throws Exception {
    int version = savedVersion();

    activate(version, activeVersion(), null).andExpect(status().isBadRequest());
    activate(version, activeVersion(), "no-es-un-uuid").andExpect(status().isBadRequest());
    mvc.perform(admin(post(BASE + "/activations")).header("Idempotency-Key", newKey())
        .content("{\"version\": 1}")).andExpect(status().isBadRequest());
  }

  @Test
  void anActivationBecomesTheActiveVersionAndShowsUpInTheRegistry() throws Exception {
    int version = savedVersion();
    Integer before = activeVersion();

    String body = activate(version, before, newKey())
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.policy_version").value(version))
        .andExpect(jsonPath("$.action").value("ACTIVATE"))
        .andExpect(jsonPath("$.actor").value(TEACHER.toString()))
        .andReturn().getResponse().getContentAsString();

    assertThat(activeVersion()).isEqualTo(version);
    long id = json.readTree(body).path("id").asLong();
    mvc.perform(admin(get(BASE + "/activations")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].id").value(id))
        .andExpect(jsonPath("$.items[0].policy_version").value(version));
  }

  @Test
  void aLowerVersionIsARollbackAndAStaleOrRepeatedOneIsAConflict() throws Exception {
    int first = savedVersion();
    int second = savedVersion();
    activate(first, activeVersion(), newKey()).andExpect(status().isCreated());
    activate(second, first, newKey()).andExpect(status().isCreated());

    activate(first, second, newKey())
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.action").value("ROLLBACK"))
        .andExpect(jsonPath("$.previous_version").value(second));

    activate(second, second, newKey())
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("active_version_changed"));
    activate(first, first, newKey())
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("already_active"));
  }

  @Test
  void anUnknownVersionIsNotFoundAndTheSameKeyReturnsTheSameActivation() throws Exception {
    int version = savedVersion();
    activate(version + 100_000, activeVersion(), newKey())
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error").value("policy_version_not_found"));

    String key = newKey();
    String once = activate(version, activeVersion(), key)
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    String again = activate(version, null, key)
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();

    assertThat(json.readTree(again).path("id").asLong())
        .isEqualTo(json.readTree(once).path("id").asLong());
    int other = savedVersion();
    activate(other, version, key)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("idempotency_key_reused"));
  }

  @Test
  void activatingNeedsAnExamAndABadOneNeedsAnExceptionReason() throws Exception {
    int unexamined = savedWithoutExam();
    activate(unexamined, activeVersion(), newKey())
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("exam_missing"));

    int weak = savedWithoutExam();
    PolicyExams.failing(golden, providers, policies.find(weak).orElseThrow());
    activate(weak, activeVersion(), newKey())
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("exam_not_met"));

    Map<String, Object> excepted = new HashMap<>();
    excepted.put("version", weak);
    excepted.put("reason", "activación con excepción del IT");
    excepted.put("exception_reason", "el safeguard no llega con este corpus");
    Integer before = activeVersion();
    if (before != null) {
      excepted.put("expected_active_version", before);
    }
    mvc.perform(admin(post(BASE + "/activations")).header("Idempotency-Key", newKey())
            .content(json.writeValueAsString(excepted)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.exception_reason").value("el safeguard no llega con este corpus"));
    assertThat(activeVersion()).isEqualTo(weak);
  }
}
