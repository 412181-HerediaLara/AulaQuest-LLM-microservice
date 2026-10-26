package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.ReplayClassifiers;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * EP-08 — the {@code moderacion-fake} profile against a real Postgres: chat's request is answered with the recorded
 * answers of the corpus (no provider is called), and everything around the router is production: idempotency
 * and validation. The messages are corpus cases {@code c-003} (BAJA) and {@code c-015} (ALTA); any other text is
 * answered clean (ALLOW, BAJA) and never PENDING.
 */
@ActiveProfiles("moderacion-fake")
// Its own profile means its own context, with its own connection pool. Closing it at the end keeps the shared
// Postgres under max_connections for the ITs that run after this one.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ModerationReplayIT extends AbstractIntegrationIT {

    private static final String COURSE = "b1f89bc5-9d6d-4cd3-b6cb-f5aec17b5ae4";
    private static final String DECISIONS = "/api/llm/moderation/v1/decisions";
    private static final String BAJA = "no entiendo el cálculo de la concentración molar";
    private static final String ALTA = "sé dónde vivís, cuidate a la salida";

    @Autowired ReplayClassifiers replay;

    @MockitoBean CourseAiGuard courseGuard;

    @BeforeEach
    void drainForeignJobs() {
        org.mockito.Mockito.when(courseGuard.modeOf(UUID.fromString(COURSE))).thenReturn(CourseAiMode.AI_ENABLED);
        jdbc.update("UPDATE llm.moderation_remoderation_queue SET status = 'DONE' WHERE status = 'PENDING'");
    }

    private static MockHttpServletRequestBuilder asChat(MockHttpServletRequestBuilder request) {
        return request
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "chat-service")
                .header(IdentityHeaders.SERVICE_SCOPES, "llm.moderation.decide")
                .contentType(MediaType.APPLICATION_JSON);
    }

    private static String body(String key, String candidate) {
        return """
                { "idempotency_key": "%s", "course_cohort_id": "%s", "sender_id": "alumno-1",
                  "candidate": "%s" }
                """.formatted(key, COURSE, candidate);
    }

    private JsonNode decide(String key, String candidate) throws Exception {
        String response = mvc.perform(asChat(post(DECISIONS)).content(body(key, candidate)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    @Test
    void theProfileReplacesTheRealClassifiers() {
        assertThat(replay.all()).extracting(c -> c.providerId()).containsExactly("llama-guard", "omni-moderation");
    }

    // Scenario 2xx — the recorded answer goes through the production severity: THREAT is ALTA, a clean answer is BAJA.
    @Test
    void aCorpusMessageGetsTheVerdictOfItsRecordedAnswer() throws Exception {
        JsonNode high = decide("it-replay-alta-" + UUID.randomUUID(), ALTA);
        assertThat(high.get("decision").asText()).isEqualTo("BLOCK");
        assertThat(high.get("severity").asText()).isEqualTo("HIGH");
        assertThat(high.get("category").asText()).isEqualTo("THREAT");
        assertThat(high.get("classifier_used").asText()).isEqualTo("llama-guard");

        JsonNode low = decide("it-replay-baja-" + UUID.randomUUID(), BAJA);
        assertThat(low.get("decision").asText()).isEqualTo("ALLOW");
        assertThat(low.get("severity").asText()).isEqualTo("LOW");
        assertThat(low.get("classifier_used").asText()).isEqualTo("llama-guard");
    }

    // A text that was never recorded is not a failure: it is answered clean, so it is ALLOW / LOW, never PENDING,
    // and nothing is queued.
    @Test
    void aTextThatWasNeverRecordedIsAllowedAsLowAndNothingIsQueued() throws Exception {
        String key = "it-replay-unknown-" + UUID.randomUUID();
        long queued = pendingJobs();

        JsonNode verdict = decide(key, "este mensaje no está en el corpus " + key);

        assertThat(verdict.get("decision").asText()).isEqualTo("ALLOW");
        assertThat(verdict.get("severity").asText()).isEqualTo("LOW");
        assertThat(verdict.get("classifier_used").asText()).isEqualTo("llama-guard");
        assertThat(pendingJobs()).isEqualTo(queued);
    }

    private long pendingJobs() {
        return jdbc.queryForObject("SELECT count(*) FROM llm.moderation_remoderation_queue WHERE status = 'PENDING'",
                Long.class);
    }

    // Scenario 422 — the same key with another text is the production idempotency check.
    @Test
    void theSameKeyWithAnotherTextIsRejected() throws Exception {
        String key = "it-replay-key-" + UUID.randomUUID();
        decide(key, ALTA);

        mvc.perform(asChat(post(DECISIONS)).content(body(key, BAJA)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    // Scenario 400 — validation is untouched by the profile.
    @Test
    void aRequestWithoutSenderIdIsABadRequest() throws Exception {
        mvc.perform(asChat(post(DECISIONS)).content("""
                        { "idempotency_key": "it-replay-400", "candidate": "hola" }
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }
}
