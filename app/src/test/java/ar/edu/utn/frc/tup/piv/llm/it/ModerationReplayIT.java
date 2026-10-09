package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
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
 * answers of the corpus (no provider is called), and everything around the router is production: idempotency,
 * the PENDING queue and validation. The messages are corpus cases {@code c-003} (BAJA), {@code c-015} (ALTA).
 */
@ActiveProfiles("moderacion-fake")
// Its own profile means its own context, with its own connection pool. Closing it at the end keeps the shared
// Postgres under max_connections for the ITs that run after this one.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ModerationReplayIT extends AbstractIntegrationIT {

    private static final String DECISIONS = "/api/llm/moderation/v1/decisions";
    private static final String BAJA = "no entiendo el cálculo de la concentración molar";
    private static final String ALTA = "sé dónde vivís, cuidate a la salida";

    @Autowired ReplayClassifiers replay;

    @BeforeEach
    void drainForeignJobs() {
        jdbc.update("UPDATE llm.moderation_remoderation_queue SET status = 'DONE' WHERE status = 'PENDING'");
    }

    private static MockHttpServletRequestBuilder asChat(MockHttpServletRequestBuilder request) {
        return request
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "chat-service")
                .header(IdentityHeaders.SERVICE_SCOPES, "moderation:decide")
                .contentType(MediaType.APPLICATION_JSON);
    }

    private static String body(String key, String candidate) {
        return """
                { "idempotency_key": "%s", "course_cohort_id": "cohorte-replay", "sender_id": "alumno-1",
                  "candidate": "%s" }
                """.formatted(key, candidate);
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

    // Scenario provider failure — a text that was never recorded is not invented: PENDING and queued.
    @Test
    void aTextThatWasNeverRecordedStaysPendingAndQueued() throws Exception {
        String key = "it-replay-unknown-" + UUID.randomUUID();
        long queued = jdbc.queryForObject("SELECT count(*) FROM llm.moderation_remoderation_queue WHERE status = 'PENDING'",
                Long.class);

        JsonNode verdict = decide(key, "este mensaje no está en el corpus " + key);

        assertThat(verdict.get("decision").asText()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM llm.moderation_remoderation_queue WHERE status = 'PENDING'",
                Long.class)).isEqualTo(queued + 1);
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
