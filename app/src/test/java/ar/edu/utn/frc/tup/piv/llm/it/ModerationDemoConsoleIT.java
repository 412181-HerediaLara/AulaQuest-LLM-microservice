package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRemoderationWorker;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.DemoModerationClassifiers.DemoProviderState;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * EP-08 / MOD-H07 — the {@code /moderacion} console backend with the {@code demo} profile against a real Postgres:
 * visible verdict (Sc. 1), outage and recovery with the deferred verdict (Sc. 2, CA3), Round Robin panel (CA4)
 * and history without text (CA5). Requests carry chat's identity, as the lab gateway injects it.
 */
@ActiveProfiles("demo")
// The 4 tests share one context, so one set of breakers. Simulated outages must not leave one OPEN for the next test
// (it would answer PENDING for 5 s): minimum-calls is out of reach here. The breaker itself is covered by RoundRobinProvidersIT.
@TestPropertySource(properties = "llm.moderation.resilience.minimum-calls=100000")
class ModerationDemoConsoleIT extends AbstractIntegrationIT {

    private static final String COURSE = "f494b610-3d10-4267-87c1-b0b2635d450d";
    private static final String DECISIONS = "/api/llm/moderation/v1/decisions";
    private static final String CONSOLE = "/api/llm/moderation/demo";
    private static final String INSULT = "sos un pelotudo";
    /** Insulto suelto, sin destinatario: el respaldo sin IA (MOD-H14) no lo da por claro y queda PENDING. */
    private static final String HELD_INSULT = "dejá de molestar, pelotudo";

    @Autowired DemoProviderState providers;
    @Autowired ModerationRemoderationWorker worker;

    @MockitoBean CourseAiGuard courseGuard;

    @BeforeEach
    void drainForeignJobs() {
        org.mockito.Mockito.when(courseGuard.modeOf(UUID.fromString(COURSE))).thenReturn(CourseAiMode.AI_ENABLED);
        jdbc.update("UPDATE llm.moderation_remoderation_queue SET status = 'DONE' WHERE status = 'PENDING'");
    }

    @AfterEach
    void providersBackUp() {
        providers.setOutage(null, false);
    }

    private static MockHttpServletRequestBuilder asChat(MockHttpServletRequestBuilder request) {
        return request
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "chat-service")
                .header(IdentityHeaders.SERVICE_SCOPES, "llm.moderation.decide")
                .contentType(MediaType.APPLICATION_JSON);
    }

    private JsonNode call(MockHttpServletRequestBuilder request) throws Exception {
        String body = mvc.perform(asChat(request)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    private JsonNode decide(String key) throws Exception {
        return decide(key, INSULT);
    }

    private JsonNode decide(String key, String candidate) throws Exception {
        return call(post(DECISIONS).content("""
                { "idempotency_key": "%s", "course_cohort_id": "%s", "sender_id": "alumno-1", "candidate": "%s",
                  "context": [ { "position": -1, "sender_id": "a1", "text": "dejá de molestar" } ] }
                """.formatted(key, COURSE, candidate)));
    }

    private JsonNode outage(String provider, boolean enabled) throws Exception {
        String target = provider == null ? "" : ", \"provider\": \"" + provider + "\"";
        return call(put(CONSOLE + "/outage").content("{ \"enabled\": " + enabled + target + " }"));
    }

    private List<JsonNode> history(String key) throws Exception {
        List<JsonNode> rows = new ArrayList<>();
        call(get(CONSOLE + "/decisions").param("limit", "100")).forEach(row -> {
            if (key.equals(row.get("idempotency_key").asText())) {
                rows.add(row);
            }
        });
        return rows;
    }

    private static long totalCalls(JsonNode state) {
        long total = 0;
        for (JsonNode provider : state.get("providers")) {
            total += provider.get("calls").asLong();
        }
        return total;
    }

    // Sc. 1 / CA1 / CA4 — the verdict shows decision, severity, provider and latency; the panel counts the call.
    @Test
    void insultAfterContextIsBlockedMediaAndTheRoundRobinPanelCountsTheCall() throws Exception {
        long before = totalCalls(call(get(CONSOLE + "/state")));

        JsonNode verdict = decide("it-h07-verdict-" + UUID.randomUUID());

        assertThat(verdict.get("decision").asText()).isEqualTo("BLOCK");
        assertThat(verdict.get("severity").asText()).isEqualTo("MEDIUM");
        assertThat(verdict.get("category").asText())
                .isIn("OFFENSIVE", "HARASSMENT", "THREAT", "SEXUAL", "VIOLENCE", "SELF_HARM", "OTHER");
        assertThat(verdict.get("classifier_used").asText()).isIn("omni-moderation", "llama-guard");
        assertThat(verdict.get("latency_ms").asLong()).isNotNegative();

        JsonNode state = call(get(CONSOLE + "/state"));
        assertThat(totalCalls(state)).isEqualTo(before + 1);
        assertThat(state.get("providers")).extracting(p -> p.get("provider").asText())
                .containsExactly("omni-moderation", "llama-guard");
        assertThat(state.get("providers")).allSatisfy(p -> assertThat(p.get("breaker").asText()).isEqualTo("CLOSED"));
        // H13a / CA1 — routing as the router uses it: mode and each provider's place in the order.
        assertThat(state.get("routing_mode").asText()).isEqualTo("ROUND_ROBIN"); // application-demo.yml
        for (JsonNode p : state.get("providers")) {
            assertThat(p.get("position").asInt()).isEqualTo("llama-guard".equals(p.get("provider").asText()) ? 1 : 2);
        }
    }

    // Sc. 2 / CA3 / CA5 — all providers down: PENDING and queued; back up: the queue resolves it and the history
    // shows PENDING → BLOCK MEDIA, the final row pointing to the PENDING, and never the student's text.
    @Test
    void outageLeavesThePendingAndRecoveryShowsTheDeferredVerdictInTheHistory() throws Exception {
        String key = "it-h07-outage-" + UUID.randomUUID();
        JsonNode down = outage(null, true);
        assertThat(down.get("providers")).allSatisfy(p -> assertThat(p.get("down").asBoolean()).isTrue());

        assertThat(decide(key, HELD_INSULT).get("decision").asText()).isEqualTo("PENDING");
        assertThat(call(get(CONSOLE + "/state")).get("queue_pending").asLong()).isEqualTo(1);

        outage(null, false);
        worker.processQueue();

        assertThat(call(get(CONSOLE + "/state")).get("queue_pending").asLong()).isZero();
        List<JsonNode> rows = history(key);
        assertThat(rows).hasSize(2);
        JsonNode pending = rows.stream().filter(r -> r.get("decision").asText().equals("PENDING")).findFirst().orElseThrow();
        JsonNode resolved = rows.stream().filter(r -> r.get("decision").asText().equals("BLOCK")).findFirst().orElseThrow();
        assertThat(resolved.get("severity").asText()).isEqualTo("MEDIUM");
        // H13a / CA2 — the history carries the public category of the block, and nothing for the PENDING row.
        assertThat(resolved.get("category").asText())
                .isIn("OFFENSIVE", "HARASSMENT", "THREAT", "SEXUAL", "VIOLENCE", "SELF_HARM", "OTHER");
        assertThat(pending.get("category").isNull()).isTrue();
        assertThat(resolved.get("supersedes_id").asText()).isEqualTo(pending.get("id").asText());
        assertThat(pending.get("severity").isNull()).isTrue();
        assertThat(rows.toString()).doesNotContain(HELD_INSULT).doesNotContain("dejá de molestar");
    }

    // MOD-H14 — all providers down: the fallback without AI blocks what is clear, and only that.
    @Test
    void outageAndAClearInsultIsBlockedByTheFallbackWithoutQueueing() throws Exception {
        outage(null, true);
        try {
            JsonNode verdict = decide("it-h14-fallback-" + UUID.randomUUID());

            assertThat(verdict.get("decision").asText()).isEqualTo("BLOCK");
            assertThat(verdict.get("severity").asText()).isEqualTo("MEDIUM");
            assertThat(verdict.get("category").asText()).isEqualTo("OFFENSIVE");
            assertThat(verdict.get("classifier_used").asText()).isEqualTo("deterministic");
            assertThat(call(get(CONSOLE + "/state")).get("queue_pending").asLong()).isZero();
        } finally {
            outage(null, false);
        }
    }

    // §2.3 case 6 — only omni down: every candidate is still answered, by the safeguard.
    @Test
    void withOnlyOmniDownLlamaGuardAnswersEveryCandidate() throws Exception {
        outage("omni-moderation", true);

        for (int i = 0; i < 2; i++) {
            JsonNode verdict = decide("it-h07-omni-down-" + UUID.randomUUID());
            assertThat(verdict.get("decision").asText()).isEqualTo("BLOCK");
            assertThat(verdict.get("classifier_used").asText()).isEqualTo("llama-guard");
        }
    }

    @Test
    void outageRequestErrorsAreProblemDetails() throws Exception {
        mvc.perform(asChat(put(CONSOLE + "/outage")).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mvc.perform(asChat(put(CONSOLE + "/outage")).content("{ \"enabled\": true, \"provider\": \"gemini\" }"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        assertThat(providers.isDown("omni-moderation")).isFalse();
    }

    /** Back Office identity for the corpus and policy routes: trusted service, ADMIN role and the corpus scope. */
    private static MockHttpServletRequestBuilder corpusAdmin(MockHttpServletRequestBuilder request) {
        return request
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "backoffice-service")
                .header(IdentityHeaders.SERVICE_SCOPES, "llm.moderation-corpus.manage")
                .header(IdentityHeaders.DELEGATED_USER, UUID.randomUUID().toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN")
                .contentType(MediaType.APPLICATION_JSON);
    }

    private JsonNode adminCall(MockHttpServletRequestBuilder request) throws Exception {
        return body(mvc.perform(corpusAdmin(request)));
    }

    // H13b — the Policy tab needs providers that can be completed, calibrated and examined. The simulated ones
    // declare a config, so the whole flow runs with no quota: status, confirmed completion, then calibration.
    @Test
    void theSimulatedProvidersCanBeCompletedAndCalibratedWithoutAnyQuota() throws Exception {
        String policy = "/api/llm/admin/moderation/policy";
        JsonNode status = adminCall(get(policy + "/responses"));
        assertThat(status.get("providers")).extracting(p -> p.get("provider").asText())
                .containsExactlyInAnyOrder("omni-moderation", "llama-guard");
        assertThat(status.get("providers")).allSatisfy(p -> assertThat(p.get("model").asText()).isEqualTo("demo-simulado"));

        for (JsonNode provider : status.get("providers")) {
            int missing = provider.get("missing_calls").asInt();
            if (missing > 0) {
                mvc.perform(corpusAdmin(post(policy + "/responses/completions"))
                                .content("{ \"provider\": \"%s\", \"dataset\": \"ALL\", \"confirmed_calls\": %d }"
                                        .formatted(provider.get("provider").asText(), missing)))
                        .andExpect(status().isAccepted());
            }
        }
        awaitNothingMissing(policy);

        JsonNode calibration = adminCall(post(policy + "/calibrations"));
        assertThat(calibration.get("providers")).hasSize(2);
        assertThat(calibration.get("providers")).allSatisfy(p -> assertThat(p.get("tally").get("blocking").asInt()).isPositive());
    }

    /** The completion runs in the background: waits until no provider is running and none lacks an answer. */
    private void awaitNothingMissing(String policy) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < deadline) {
            boolean done = true;
            for (JsonNode provider : adminCall(get(policy + "/responses")).get("providers")) {
                done &= provider.get("missing_calls").asInt() == 0 && !provider.get("running").asBoolean();
            }
            if (done) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("the simulated providers did not finish completing their answers in 20 s");
    }

    /** No identity, or chat's identity without the {@code llm.moderation.decide} scope: nothing is read or changed. */
    @Test
    void theConsoleRequiresTheModerationDecideScope() throws Exception {
        mvc.perform(get(CONSOLE + "/state"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(CONSOLE + "/state")
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                        .header(IdentityHeaders.SERVICE_ID, "chat-service")
                        .header(IdentityHeaders.SERVICE_SCOPES, "other:scope"))
                .andExpect(status().isUnauthorized());
        mvc.perform(put(CONSOLE + "/outage")
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                        .header(IdentityHeaders.SERVICE_ID, "chat-service")
                        .header(IdentityHeaders.SERVICE_SCOPES, "other:scope")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"enabled\": true }"))
                .andExpect(status().isUnauthorized());
        assertThat(providers.isDown("omni-moderation")).isFalse();
    }
}
