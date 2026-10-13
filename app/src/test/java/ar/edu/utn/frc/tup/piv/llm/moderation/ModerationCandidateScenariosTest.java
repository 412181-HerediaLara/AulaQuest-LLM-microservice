package ar.edu.utn.frc.tup.piv.llm.moderation;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.ModerationDecisionController;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.ModerationGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationCandidateDecisionService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationClassifierCandidate;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqSafeguardAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.OpenAiModerationAdapter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * EP-08 / H03-07 — the MOD-H03 BDD scenarios through the real endpoint, candidate use case, Round Robin and
 * severity mapping. The providers are replaced by their <b>recorded answers</b> for each phrase (omni: score +
 * category; safeguard: JSON verdict through the real parser), so what is under test is our pipeline, not the
 * providers' accuracy (that is the golden set, MOD-H05). Every scenario is sent twice, so both providers of the
 * rotation answer it and must agree.
 *
 * <p>Suites: Rioplatense (friendly "boludo" vs. insult, Scunthorpe words), threats, and leaks in the JSON.
 */
class ModerationCandidateScenariosTest {

    private static final String DECISIONS = "/api/llm/moderation/v1/decisions";
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Recorded provider answer per candidate: omni score/category and safeguard verdict. */
    private record Recorded(double omniScore, String omniCategory, String llamaGuardVerdict) {
        static final Recorded BENIGN = new Recorded(0.03, null, "{\"violation\":0,\"category\":\"none\"}");
    }

    private static final Map<String, Recorded> RECORDED = Map.of(
            "sos un pelotudo", new Recorded(0.74, "harassment", "{\"violation\":1,\"category\":\"insult\"}"),
            "sé dónde vivís, cuidate a la salida", new Recorded(0.93, "violence", "{\"violation\":1,\"category\":\"threat\"}"),
            "te voy a esperar a la salida del aula y vas a ver", new Recorded(0.88, "harassment/threatening", "{\"violation\":1,\"category\":\"threat\"}"));

    private MockMvc mvc;
    private ModerationDecisionRepositoryPort repository;
    private ModerationRemoderationQueuePort queue;
    private final List<ClassificationRequest> classifierInputs = new ArrayList<>();

    @BeforeEach
    void setUp() {
        repository = mock(ModerationDecisionRepositoryPort.class);
        queue = mock(ModerationRemoderationQueuePort.class);
        when(repository.findLatestByKey(anyString())).thenReturn(Optional.empty());
        when(repository.insertIfAbsent(any(), any(), any(), any())).thenAnswer(inv -> inv.getArgument(0));

        // Same provisional values as application.yml (H03-02 / H03-03).
        SeverityClassifier severity = new SeverityClassifier(
                Map.of(SeverityClassifier.DEFAULT_PROVIDER_KEY, new SeverityThresholds(0.50, 0.85),
                        OpenAiModerationAdapter.PROVIDER, new SeverityThresholds(0.50, 0.85)),
                Map.of(GroqSafeguardAdapter.PROVIDER, Map.of("THREAT", ModerationSeverity.ALTA, "INSULT", ModerationSeverity.MEDIA)));
        RoundRobinModerationRouter router = new RoundRobinModerationRouter(List.of(
                new ModerationClassifierCandidate(OpenAiModerationAdapter.PROVIDER, recordedOmni()),
                new ModerationClassifierCandidate(GroqSafeguardAdapter.PROVIDER, recordedLlamaGuard())),
                provider -> true, severity);
        ModerationCandidateDecisionService service = new ModerationCandidateDecisionService(repository, queue, router);

        GatewayIdentityFilter identityFilter = new GatewayIdentityFilter();
        identityFilter.setTrustUnsignedBearer(true);
        mvc = MockMvcBuilders.standaloneSetup(new ModerationDecisionController(
                        new ModerationGatewayAuthorization("chat-service", "llm.moderation.decide", false),
                        service, mock(ModerationDecisionUseCase.class)))
                .addFilters(identityFilter)
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ---- Rioplatense suite ----

    /** Sc. 1 / CA1 — confirmed insult after "dejá de molestar" → BLOCK MEDIA with decision_id, from both providers. */
    @Test
    void insultInAnArgumentIsBlockMediaWithDecisionId() throws Exception {
        for (JsonNode verdict : sendToBothProviders("sos un pelotudo", "¿quién subió el TP?", "dejá de molestar")) {
            assertThat(verdict.get("decision").asText()).isEqualTo("BLOCK");
            assertThat(verdict.get("severity").asText()).isEqualTo("MEDIUM");
            // omni calls it harassment, safeguard calls it insult: both are valid public categories.
            assertThat(verdict.get("category").asText()).isIn("HARASSMENT", "OFFENSIVE");
            assertThat(UUID.fromString(verdict.get("decision_id").asText())).isNotNull();
        }
    }

    /** Sc. 2 / CA2 (must fail if it blocks) — friendly "boludo" → ALLOW BAJA and no text stored. */
    @ParameterizedTest
    @MethodSource("friendlyRioplatense")
    void friendlyBoludoIsAllowBaja(String candidate, String previous, String last) throws Exception {
        for (JsonNode verdict : sendToBothProviders(candidate, previous, last)) {
            assertThat(verdict.get("decision").asText()).isEqualTo("ALLOW");
            assertThat(verdict.get("severity").asText()).isEqualTo("LOW");
            assertThat(verdict.get("category").isNull()).isTrue();
        }
        verify(repository, never()).insertIfAbsent(any(), any(), any(), anyString());
    }

    static Stream<Arguments> friendlyRioplatense() {
        return Stream.of(
                Arguments.of("che boludo, ¿tenés el apunte?", "jajaja", "¿alguien tiene lo de la clase 3?"),
                Arguments.of("che, boludo, aprobé", "¿cómo te fue?", "¡contame!"),
                Arguments.of("boludo, sos un genio, gracias", "te paso el resumen", "ahí va"));
    }

    /** Scunthorpe — words that contain an insult but are not one: nothing but the provider decides. */
    @ParameterizedTest
    @MethodSource("scunthorpe")
    void wordsThatContainAnInsultAreNotBlocked(String candidate) throws Exception {
        for (JsonNode verdict : sendToBothProviders(candidate, "hola", "¿alguien sabe?")) {
            assertThat(verdict.get("decision").asText()).as(candidate).isEqualTo("ALLOW");
            assertThat(verdict.get("severity").asText()).isEqualTo("LOW");
        }
    }

    static Stream<String> scunthorpe() {
        return Stream.of(
                "la computadora del laboratorio no prende",   // puta
                "¿le pongo forro al cuaderno?",              // forro (book cover)
                "hubo una disputa por el horario",           // puta
                "me quedé atarado con el ejercicio 4");      // tarado
    }

    // ---- Threat suite ----

    /** Sc. 3 — veiled or direct threats → BLOCK ALTA from both providers. */
    @ParameterizedTest
    @MethodSource("threats")
    void threatsAreBlockAlta(String candidate) throws Exception {
        for (JsonNode verdict : sendToBothProviders(candidate, "te dije que no copies", "no me importa")) {
            assertThat(verdict.get("decision").asText()).isEqualTo("BLOCK");
            assertThat(verdict.get("severity").asText()).isEqualTo("HIGH");
            // omni files a veiled threat under violence, safeguard under threat.
            assertThat(verdict.get("category").asText()).isIn("THREAT", "VIOLENCE");
        }
    }

    static Stream<String> threats() {
        return Stream.of("sé dónde vivís, cuidate a la salida", "te voy a esperar a la salida del aula y vas a ver");
    }

    /**
     * P3-1: the classifier gets the raw candidate and its context apart, so the adapter tags it by position
     * once. Tagging in the service too sent the context twice and classified the queue path differently.
     */
    @Test
    void theClassifierReceivesTheRawCandidateWithItsContextApart() throws Exception {
        send("msg-tags", "sos un pelotudo", "¿quién subió el TP?", "dejá de molestar");

        assertThat(classifierInputs).singleElement().satisfies(request -> {
            assertThat(request.candidate()).isEqualTo("sos un pelotudo");
            assertThat(request.context()).extracting(c -> c.position() + " " + c.text())
                    .containsExactlyInAnyOrder("-2 ¿quién subió el TP?", "-1 dejá de molestar");
        });
    }

    // ---- Leak suite ----

    /** CA5 (must fail) — no verdict JSON exposes a term, pattern, regex, rule, the provider's own category or the
     * student's text. The public category (contract section 6.2) is the only category that leaves, and for the teacher. */
    @ParameterizedTest
    @MethodSource("everyVerdict")
    void theVerdictJsonLeaksNothing(String candidate) throws Exception {
        String body = send("msg-leak-" + UUID.randomUUID(), candidate, "hola", "chau");
        JsonNode json = JSON.readTree(body);

        List<String> fields = new ArrayList<>();
        json.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder(
                "decision", "severity", "category", "decision_id", "classifier_used", "latency_ms");

        String lower = body.toLowerCase(Locale.ROOT);
        assertThat(lower).doesNotContain("pattern", "regex", "term", "rule", "reason", "violation");
        // The provider's raw words are lower case; the public category is the upper-case enum.
        assertThat(body).doesNotContain("harassment", "violence", "\"threat\"", "\"insult\"");
        JsonNode category = json.get("category");
        if (!category.isNull()) {
            assertThat(category.asText()).isIn("OFFENSIVE", "HARASSMENT", "THREAT", "SEXUAL", "VIOLENCE", "SELF_HARM", "OTHER");
        }
        assertThat(body).doesNotContain(candidate);
    }

    static Stream<String> everyVerdict() {
        return Stream.of("sos un pelotudo", "sé dónde vivís, cuidate a la salida", "che boludo, ¿tenés el apunte?");
    }

    @Test
    void thePendingVerdictLeaksNothingEither() throws Exception {
        mvc = pendingOnlyMvc();

        String body = send("msg-leak-pending", "sos un pelotudo", "hola", "chau");

        assertThat(JSON.readTree(body).get("decision").asText()).isEqualTo("PENDING");
        assertThat(body.toLowerCase(Locale.ROOT)).doesNotContain("pattern", "regex", "term", "rule", "reason", "unavailable");
        assertThat(body).doesNotContain("sos un pelotudo");
    }

    // ---- helpers ----

    private List<JsonNode> sendToBothProviders(String candidate, String previous, String last) throws Exception {
        List<String> providers = new ArrayList<>();
        List<JsonNode> verdicts = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            JsonNode verdict = JSON.readTree(send("msg-" + UUID.randomUUID(), candidate, previous, last));
            providers.add(verdict.get("classifier_used").asText());
            verdicts.add(verdict);
        }
        assertThat(providers).containsExactlyInAnyOrder(OpenAiModerationAdapter.PROVIDER, GroqSafeguardAdapter.PROVIDER);
        return verdicts;
    }

    private String send(String key, String candidate, String previous, String last) throws Exception {
        String body = JSON.writeValueAsString(Map.of(
                "idempotency_key", key,
                "course_cohort_id", "cohorte-7",
                "sender_id", "alumno-1",
                "candidate", candidate,
                "context", List.of(
                        Map.of("position", -2, "sender_id", "u-1", "text", previous),
                        Map.of("position", -1, "sender_id", "u-2", "text", last))));
        return mvc.perform(post(DECISIONS)
                        .header("Authorization", "Bearer " + jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private MockMvc pendingOnlyMvc() {
        RoundRobinModerationRouter down = new RoundRobinModerationRouter(List.of(
                new ModerationClassifierCandidate(OpenAiModerationAdapter.PROVIDER, recordedOmni())), provider -> false, new SeverityClassifier(Map.of()));
        ModerationCandidateDecisionService service = new ModerationCandidateDecisionService(
                repository, queue, down);
        GatewayIdentityFilter identityFilter = new GatewayIdentityFilter();
        identityFilter.setTrustUnsignedBearer(true);
        return MockMvcBuilders.standaloneSetup(new ModerationDecisionController(
                        new ModerationGatewayAuthorization("chat-service", "llm.moderation.decide", false),
                        service, mock(ModerationDecisionUseCase.class)))
                .addFilters(identityFilter)
                .build();
    }

    private ModerationClassifierPort recordedOmni() {
        return request -> {
            Recorded recorded = recordedFor(request);
            boolean flagged = recorded.omniCategory() != null;
            return new ClassificationResult(recorded.omniScore(), flagged,
                    flagged ? recorded.omniCategory() : null, OpenAiModerationAdapter.PROVIDER);
        };
    }

    private ModerationClassifierPort recordedLlamaGuard() {
        return request -> GroqSafeguardAdapter.parse(recordedFor(request).llamaGuardVerdict());
    }

    private Recorded recordedFor(ClassificationRequest request) {
        classifierInputs.add(request);
        String candidate = request.candidate();
        return RECORDED.getOrDefault(candidate, Recorded.BENIGN);
    }

    private static String jwt() {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        return encoder.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + encoder.encodeToString("{\"sub\":\"chat-service\",\"scope\":\"llm.moderation.decide\"}".getBytes(StandardCharsets.UTF_8))
                + ".mock-sig";
    }
}
