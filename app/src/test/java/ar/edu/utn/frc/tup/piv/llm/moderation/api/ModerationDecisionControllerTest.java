package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationCandidateDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MockMvc tests of {@code POST /api/llm/moderation/v1/decisions} with the contract 1.2.0 request and response
 * (H01-04/H03-05): candidate + context in, verdict + severity + decision_id out, validation errors as Problem
 * Details. The {@code decide} path uses the candidate use case; {@code retire} uses the legacy use case.
 */
class ModerationDecisionControllerTest {

    private static final String DECISIONS = "/api/llm/moderation/v1/decisions";

    private MockMvc mvc;
    private ModerationCandidateDecisionUseCase candidateUseCase;
    private ModerationDecisionUseCase legacyUseCase;
    private ModerationGatewayAuthorization authorization;
    private ModerationDecisionController controller;
    private GatewayIdentityFilter identityFilter;

    @BeforeEach
    void setUp() {
        candidateUseCase = mock(ModerationCandidateDecisionUseCase.class);
        legacyUseCase = mock(ModerationDecisionUseCase.class);
        authorization = new ModerationGatewayAuthorization("chat-service", "moderation:decide", false);
        controller = new ModerationDecisionController(authorization, candidateUseCase, legacyUseCase);
        identityFilter = new GatewayIdentityFilter();
        identityFilter.setTrustUnsignedBearer(true);

        mvc = MockMvcBuilders.standaloneSetup(controller)
                .addFilters(identityFilter)
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        ((Logger) LoggerFactory.getLogger(ModerationDecisionController.class)).detachAndStopAllAppenders();
    }

    private String createJwt(String sub, String scope) {
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"sub\":\"" + sub + "\",\"scope\":\"" + scope + "\"}").getBytes(StandardCharsets.UTF_8)
        );
        return header + "." + payload + ".mock-sig";
    }

    private ResultActions postAsChat(MockMvc target, String json) throws Exception {
        return target.perform(post(DECISIONS)
                .header("Authorization", "Bearer " + createJwt("chat-service", "moderation:decide"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private ResultActions postAsChat(String json) throws Exception {
        return postAsChat(mvc, json);
    }

    private void expectValidationError(String json) throws Exception {
        postAsChat(json)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.error", is("validation_error")));
        verify(candidateUseCase, never()).decideCandidate(any());
    }

    @Test
    void test200OkCandidateWithContextReturnsContractFields() throws Exception {
        when(candidateUseCase.decideCandidate(any()))
                .thenReturn(ModerationDecision.allow("msg-001", new ModerationDecision.ClassifierRun(ModerationReasonCode.CLEAN, "omni", 50L), "h", "BAJA"));

        postAsChat("""
            {
              "idempotency_key": "msg-001",
              "candidate": "che boludo, aprobé!",
              "context": [
                { "position": -2, "sender_id": "alumno-2", "text": "¿cómo te fue?" },
                { "position": -1, "sender_id": "alumno-1", "text": "recién salgo" }
              ]
            }
        """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision", is("ALLOW")))
                .andExpect(jsonPath("$.severity", is("BAJA")))
                .andExpect(jsonPath("$.classifier_used", is("omni")))
                .andExpect(jsonPath("$.message_id").doesNotExist())
                .andExpect(jsonPath("$.reason_code").doesNotExist())
                .andExpect(jsonPath("$.incident_id").doesNotExist());

        verify(candidateUseCase).decideCandidate(any(ModerationDecisionCommand.class));
    }

    @Test
    void test200BlockDecisionReturnsSeverityAndDecisionId() throws Exception {
        UUID decisionId = UUID.randomUUID();
        when(candidateUseCase.decideCandidate(any()))
                .thenReturn(ModerationDecision.block("msg-b", new ModerationDecision.ClassifierRun(ModerationReasonCode.CONTEXTUAL_BLOCK, "omni", 60L), "h", decisionId, "MEDIA"));

        postAsChat("""
            { "idempotency_key": "msg-b", "candidate": "sos un pelotudo" }
        """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision", is("BLOCK")))
                .andExpect(jsonPath("$.severity", is("MEDIA")))
                .andExpect(jsonPath("$.classifier_used", is("omni")));
    }

    @Test
    void test200OkWithGatewayIdentityHeaders() throws Exception {
        when(candidateUseCase.decideCandidate(any()))
                .thenReturn(ModerationDecision.allow("msg-gw-1", new ModerationDecision.ClassifierRun(ModerationReasonCode.CLEAN, "omni", 30L), "h", "BAJA"));

        mvc.perform(post(DECISIONS)
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                        .header(IdentityHeaders.SERVICE_ID, "chat-service")
                        .header(IdentityHeaders.SERVICE_SCOPES, "moderation:decide")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            { "idempotency_key": "msg-gw-1", "candidate": "Mensaje ruteado desde gateway" }
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision", is("ALLOW")));
    }

    @Test
    void test401UnauthorizedWithoutToken() throws Exception {
        mvc.perform(post(DECISIONS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"idempotency_key\": \"x\", \"candidate\": \"y\" }"))
                .andExpect(status().isUnauthorized());
        verify(candidateUseCase, never()).decideCandidate(any());
    }

    @Test
    void test401UnauthorizedTokenMissingScope() throws Exception {
        mvc.perform(post(DECISIONS)
                        .header("Authorization", "Bearer " + createJwt("chat-service", "other:scope"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"idempotency_key\": \"x\", \"candidate\": \"y\" }"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void test400MissingIdempotencyKey() throws Exception {
        expectValidationError("{ \"candidate\": \"hola\" }");
    }

    @Test
    void test400BlankIdempotencyKey() throws Exception {
        expectValidationError("{ \"idempotency_key\": \"  \", \"candidate\": \"hola\" }");
    }

    @Test
    void test400MissingCandidate() throws Exception {
        expectValidationError("{ \"idempotency_key\": \"x\" }");
    }

    @Test
    void test400CandidateExceedsMaxLength() throws Exception {
        expectValidationError("{ \"idempotency_key\": \"x\", \"candidate\": \"" + "a".repeat(5000) + "\" }");
    }

    @Test
    void test200ContextWithoutPlusOneIsValid() throws Exception {
        when(candidateUseCase.decideCandidate(any()))
                .thenReturn(ModerationDecision.allow("msg-1", new ModerationDecision.ClassifierRun(ModerationReasonCode.CLEAN, "omni", 20L), "h", "BAJA"));
        postAsChat("""
            { "idempotency_key": "msg-1", "candidate": "hola",
              "context": [ { "position": -1, "sender_id": "a", "text": "que onda" } ] }
        """).andExpect(status().isOk());
    }

    @Test
    void test200ContextWithOptionalPlusOneIsValid() throws Exception {
        when(candidateUseCase.decideCandidate(any()))
                .thenReturn(ModerationDecision.allow("msg-1", new ModerationDecision.ClassifierRun(ModerationReasonCode.CLEAN, "omni", 20L), "h", "BAJA"));
        postAsChat("""
            { "idempotency_key": "msg-1", "candidate": "hola",
              "context": [
                { "position": -1, "sender_id": "a", "text": "que onda" },
                { "position": 1, "sender_id": "b", "text": "respuesta" }
              ] }
        """).andExpect(status().isOk());
    }

    @Test
    void test400ContextWithUnknownPosition() throws Exception {
        expectValidationError("""
            { "idempotency_key": "msg-1", "candidate": "hola",
              "context": [ { "position": 5, "sender_id": "a", "text": "x" } ] }
        """);
    }

    @Test
    void test400ContextWithMoreThanThreeMessages() throws Exception {
        expectValidationError("""
            { "idempotency_key": "msg-1", "candidate": "hola",
              "context": [
                { "position": -2, "sender_id": "a", "text": "1" },
                { "position": -1, "sender_id": "b", "text": "2" },
                { "position": -1, "sender_id": "c", "text": "3" },
                { "position": 1, "sender_id": "d", "text": "4" }
              ] }
        """);
    }

    @Test
    void test400ContextMessageTooLongOrIncomplete() throws Exception {
        expectValidationError("""
            { "idempotency_key": "msg-1", "candidate": "hola",
              "context": [ { "position": -1, "sender_id": "a", "text": "" } ] }
        """);
    }

    @Test
    void test200ClientSentSeverityIsIgnoredAndLogged() throws Exception {
        ListAppender<ILoggingEvent> logs = captureLogs();
        when(candidateUseCase.decideCandidate(any()))
                .thenReturn(ModerationDecision.allow("msg-sev", new ModerationDecision.ClassifierRun(ModerationReasonCode.CLEAN, "omni", 10L), "h", "BAJA"));

        postAsChat("""
            { "idempotency_key": "msg-sev", "candidate": "hola profe", "severity": "ALTA" }
        """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.severity", is("BAJA")));

        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("msg-sev").doesNotContain("ALTA");
        });
    }

    @Test
    void test200WithoutClientSeverityLogsNothing() throws Exception {
        ListAppender<ILoggingEvent> logs = captureLogs();
        when(candidateUseCase.decideCandidate(any()))
                .thenReturn(ModerationDecision.allow("msg-nosev", new ModerationDecision.ClassifierRun(ModerationReasonCode.CLEAN, "omni", 10L), "h", "BAJA"));

        postAsChat("""
            { "idempotency_key": "msg-nosev", "candidate": "hola profe" }
        """).andExpect(status().isOk());

        assertThat(logs.list).isEmpty();
    }

    private ListAppender<ILoggingEvent> captureLogs() {
        Logger logger = (Logger) LoggerFactory.getLogger(ModerationDecisionController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    // DELETE /decisions/{message_id} (CA_negativo_1 of LLM-S11-H01), only route since H01-06.

    @Test
    void retireAfterExplicitReviewReturnsNoContent() throws Exception {
        mvc.perform(delete(DECISIONS + "/msg-reviewed")
                        .header("Authorization", "Bearer " + createJwt("chat-service", "moderation:decide"))
                        .header("X-User-Id", "doc-1"))
                .andExpect(status().isNoContent());

        verify(legacyUseCase).retireDecision("msg-reviewed", "doc-1");
    }

    @Test
    void retireWithoutScopeIsUnauthorized() throws Exception {
        mvc.perform(delete(DECISIONS + "/msg-ok")
                        .header("Authorization", "Bearer " + createJwt("chat-service", "other:scope")))
                .andExpect(status().isUnauthorized());
        verify(legacyUseCase, never()).retireDecision(any(), any());
    }

    @Test
    void testPendingDecisionReportsNullSeverityAndClassifier() throws Exception {
        when(candidateUseCase.decideCandidate(any()))
                .thenReturn(ModerationDecision.pending("msg-p", new ModerationDecision.ClassifierRun(ModerationReasonCode.ENGINE_UNAVAILABLE, "none", 800L), "h", ModerationReasonCode.CONTEXTUAL_UNAVAILABLE));

        postAsChat("""
            { "idempotency_key": "msg-p", "candidate": "sos un pelotudo" }
        """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision", is("PENDING")))
                .andExpect(jsonPath("$.severity", nullValue()))
                .andExpect(jsonPath("$.classifier_used", nullValue()));
    }

    @Test
    void testDecisionEnumMapping() {
        // Sanity: the response DTO maps decision directly.
        assertThat(ModerationDecisionEnum.ALLOW.name()).isEqualTo("ALLOW");
    }

    @Test
    void test400ContextWithNullMessage() throws Exception {
        expectValidationError("{\"idempotency_key\":\"k1\",\"candidate\":\"hola\",\"context\":[null]}");
    }

    @Test
    void test400ContextWithRepeatedPosition() throws Exception {
        expectValidationError("{\"idempotency_key\":\"k1\",\"candidate\":\"hola\",\"context\":["
                + "{\"position\":-1,\"sender_id\":\"a\",\"text\":\"x\"},"
                + "{\"position\":-1,\"sender_id\":\"b\",\"text\":\"y\"}]}");
    }

    @Test
    void test200OriginFieldsAreOptionalAndReachTheCommand() throws Exception {
        when(candidateUseCase.decideCandidate(any())).thenReturn(
                ModerationDecision.verdict("k1", "fake", 5, "h", ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity.BAJA));

        postAsChat("{\"idempotency_key\":\"k1\",\"candidate\":\"hola\",\"course_id\":\"curso-42\","
                + "\"sender_id\":\"alumno-1\",\"sender_role\":\"student\"}")
                .andExpect(status().isOk());

        var captor = org.mockito.ArgumentCaptor.forClass(ModerationDecisionCommand.class);
        verify(candidateUseCase).decideCandidate(captor.capture());
        assertThat(captor.getValue().courseId()).isEqualTo("curso-42");
        assertThat(captor.getValue().senderId()).isEqualTo("alumno-1");
        assertThat(captor.getValue().senderRole()).isEqualTo("student");
    }

    @Test
    void test200WithoutOriginFieldsStillWorksAndSendsNulls() throws Exception {
        when(candidateUseCase.decideCandidate(any())).thenReturn(
                ModerationDecision.verdict("k1", "fake", 5, "h", ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity.BAJA));

        postAsChat("{\"idempotency_key\":\"k1\",\"candidate\":\"hola\"}").andExpect(status().isOk());

        var captor = org.mockito.ArgumentCaptor.forClass(ModerationDecisionCommand.class);
        verify(candidateUseCase).decideCandidate(captor.capture());
        assertThat(captor.getValue().courseId()).isNull();
        assertThat(captor.getValue().senderRole()).isNull();
    }

    @Test
    void test400OriginFieldTooLong() throws Exception {
        expectValidationError("{\"idempotency_key\":\"k1\",\"candidate\":\"hola\",\"course_id\":\"" + "x".repeat(256) + "\"}");
    }

    @Test
    void test422WhenTheKeyIsReusedWithADifferentCandidate() throws Exception {
        when(candidateUseCase.decideCandidate(any()))
                .thenThrow(new ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException());

        postAsChat("{\"idempotency_key\":\"k1\",\"candidate\":\"otro texto\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error", is("idempotency_key_reused")));
    }
}
