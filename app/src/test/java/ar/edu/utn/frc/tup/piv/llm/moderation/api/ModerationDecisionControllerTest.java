package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationCandidateDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationCategory;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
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
 * MockMvc tests of {@code POST /api/llm/moderation/v1/decisions} with the 3.0.0 contract: candidate + context +
 * course_cohort_id + sender_id in; verdict + severity (LOW/MEDIUM/HIGH) + category + decision_id out; validation
 * errors as Problem Details. The {@code decide} path uses the candidate use case; {@code retire} uses the legacy one.
 */
class ModerationDecisionControllerTest {

    private static final String DECISIONS = "/api/llm/moderation/v1/decisions";
    /** The sender is mandatory in every request of the 3.0.0 contract. */
    private static final String SENDER = "\"sender_id\": \"alumno-1\"";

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

    private static ModerationDecision allowDecision(String key) {
        return ModerationDecision.allow(key, new ModerationDecision.ClassifierRun(ModerationReasonCode.CLEAN, "omni", 50L), "h", "BAJA");
    }

    @Test
    void test200OkCandidateWithContextReturnsContractFields() throws Exception {
        when(candidateUseCase.decideCandidate(any())).thenReturn(allowDecision("msg-001"));

        postAsChat("""
            {
              "idempotency_key": "msg-001",
              "course_cohort_id": "cohorte-7",
              %s,
              "candidate": "che boludo, aprobé!",
              "context": [
                { "position": -2, "sender_id": "alumno-2", "text": "¿cómo te fue?" },
                { "position": -1, "sender_id": "alumno-1", "text": "recién salgo" }
              ]
            }
        """.formatted(SENDER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision", is("ALLOW")))
                .andExpect(jsonPath("$.severity", is("LOW")))
                .andExpect(jsonPath("$.category", nullValue()))
                .andExpect(jsonPath("$.classifier_used", is("omni")))
                .andExpect(jsonPath("$.message_id").doesNotExist())
                .andExpect(jsonPath("$.reason_code").doesNotExist())
                .andExpect(jsonPath("$.incident_id").doesNotExist());

        verify(candidateUseCase).decideCandidate(any(ModerationDecisionCommand.class));
    }

    /** The stored Spanish severity never reaches the wire: chat gets MEDIUM and the public category. */
    @Test
    void test200BlockMediumReturnsSeverityCategoryAndDecisionId() throws Exception {
        when(candidateUseCase.decideCandidate(any())).thenReturn(ModerationDecision.verdict(
                "msg-b", "omni", 60L, "h", new ModerationDecision.Outcome(ModerationSeverity.MEDIA, ModerationCategory.OFFENSIVE)));

        postAsChat("{ \"idempotency_key\": \"msg-b\", " + SENDER + ", \"candidate\": \"sos un pelotudo\" }")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision", is("BLOCK")))
                .andExpect(jsonPath("$.severity", is("MEDIUM")))
                .andExpect(jsonPath("$.category", is("OFFENSIVE")))
                .andExpect(jsonPath("$.classifier_used", is("omni")))
                .andExpect(jsonPath("$.decision_id").exists());
    }

    @Test
    void test200BlockHighReturnsThreat() throws Exception {
        when(candidateUseCase.decideCandidate(any())).thenReturn(ModerationDecision.verdict(
                "msg-h", "omni", 60L, "h", new ModerationDecision.Outcome(ModerationSeverity.ALTA, ModerationCategory.THREAT)));

        postAsChat("{ \"idempotency_key\": \"msg-h\", " + SENDER + ", \"candidate\": \"se donde vivis\" }")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.severity", is("HIGH")))
                .andExpect(jsonPath("$.category", is("THREAT")));
    }

    /** A BLOCK stored before V74 has no category: it is reported as OTHER, never null (contract section 3.3). */
    @Test
    void test200ABlockStoredWithoutCategoryIsReportedAsOther() throws Exception {
        UUID decisionId = UUID.randomUUID();
        when(candidateUseCase.decideCandidate(any())).thenReturn(ModerationDecision.block(
                "msg-old", new ModerationDecision.ClassifierRun(ModerationReasonCode.CONTEXTUAL_BLOCK, "omni", 60L),
                "h", decisionId, "MEDIA"));

        postAsChat("{ \"idempotency_key\": \"msg-old\", " + SENDER + ", \"candidate\": \"x\" }")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision", is("BLOCK")))
                .andExpect(jsonPath("$.category", is("OTHER")));
    }

    @Test
    void test200OkWithGatewayIdentityHeaders() throws Exception {
        when(candidateUseCase.decideCandidate(any())).thenReturn(allowDecision("msg-gw-1"));

        mvc.perform(post(DECISIONS)
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                        .header(IdentityHeaders.SERVICE_ID, "chat-service")
                        .header(IdentityHeaders.SERVICE_SCOPES, "moderation:decide")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"idempotency_key\": \"msg-gw-1\", " + SENDER + ", \"candidate\": \"Mensaje ruteado desde gateway\" }"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision", is("ALLOW")));
    }

    @Test
    void test401UnauthorizedWithoutToken() throws Exception {
        mvc.perform(post(DECISIONS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"idempotency_key\": \"x\", " + SENDER + ", \"candidate\": \"y\" }"))
                .andExpect(status().isUnauthorized());
        verify(candidateUseCase, never()).decideCandidate(any());
    }

    @Test
    void test401UnauthorizedTokenMissingScope() throws Exception {
        mvc.perform(post(DECISIONS)
                        .header("Authorization", "Bearer " + createJwt("chat-service", "other:scope"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"idempotency_key\": \"x\", " + SENDER + ", \"candidate\": \"y\" }"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void test400MissingIdempotencyKey() throws Exception {
        expectValidationError("{ " + SENDER + ", \"candidate\": \"hola\" }");
    }

    @Test
    void test400BlankIdempotencyKey() throws Exception {
        expectValidationError("{ \"idempotency_key\": \"  \", " + SENDER + ", \"candidate\": \"hola\" }");
    }

    @Test
    void test400MissingCandidate() throws Exception {
        expectValidationError("{ \"idempotency_key\": \"x\", " + SENDER + " }");
    }

    @Test
    void test400CandidateExceedsMaxLength() throws Exception {
        expectValidationError("{ \"idempotency_key\": \"x\", " + SENDER + ", \"candidate\": \"" + "a".repeat(5000) + "\" }");
    }

    /** sender_id is mandatory in 3.0.0: without it the request is rejected before reaching the use case. */
    @Test
    void test400MissingSenderId() throws Exception {
        expectValidationError("{ \"idempotency_key\": \"x\", \"candidate\": \"hola\" }");
    }

    @Test
    void test400BlankSenderId() throws Exception {
        expectValidationError("{ \"idempotency_key\": \"x\", \"sender_id\": \" \", \"candidate\": \"hola\" }");
    }

    @Test
    void test200ContextWithoutPlusOneIsValid() throws Exception {
        when(candidateUseCase.decideCandidate(any())).thenReturn(allowDecision("msg-1"));
        postAsChat("""
            { "idempotency_key": "msg-1", %s, "candidate": "hola",
              "context": [ { "position": -1, "sender_id": "a", "text": "que onda" } ] }
        """.formatted(SENDER)).andExpect(status().isOk());
    }

    @Test
    void test200ContextWithOptionalPlusOneIsValid() throws Exception {
        when(candidateUseCase.decideCandidate(any())).thenReturn(allowDecision("msg-1"));
        postAsChat("""
            { "idempotency_key": "msg-1", %s, "candidate": "hola",
              "context": [
                { "position": -1, "sender_id": "a", "text": "que onda" },
                { "position": 1, "sender_id": "b", "text": "respuesta" }
              ] }
        """.formatted(SENDER)).andExpect(status().isOk());
    }

    @Test
    void test400ContextWithUnknownPosition() throws Exception {
        expectValidationError("""
            { "idempotency_key": "msg-1", %s, "candidate": "hola",
              "context": [ { "position": 5, "sender_id": "a", "text": "x" } ] }
        """.formatted(SENDER));
    }

    @Test
    void test400ContextWithMoreThanThreeMessages() throws Exception {
        expectValidationError("""
            { "idempotency_key": "msg-1", %s, "candidate": "hola",
              "context": [
                { "position": -2, "sender_id": "a", "text": "1" },
                { "position": -1, "sender_id": "b", "text": "2" },
                { "position": -1, "sender_id": "c", "text": "3" },
                { "position": 1, "sender_id": "d", "text": "4" }
              ] }
        """.formatted(SENDER));
    }

    @Test
    void test400ContextMessageTooLongOrIncomplete() throws Exception {
        expectValidationError("""
            { "idempotency_key": "msg-1", %s, "candidate": "hola",
              "context": [ { "position": -1, "sender_id": "a", "text": "" } ] }
        """.formatted(SENDER));
    }

    @Test
    void test200ClientSentSeverityIsIgnoredAndLogged() throws Exception {
        ListAppender<ILoggingEvent> logs = captureLogs();
        when(candidateUseCase.decideCandidate(any())).thenReturn(allowDecision("msg-sev"));

        postAsChat("""
            { "idempotency_key": "msg-sev", %s, "candidate": "hola profe", "severity": "HIGH" }
        """.formatted(SENDER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.severity", is("LOW")));

        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("msg-sev").doesNotContain("HIGH");
        });
    }

    @Test
    void test200WithoutClientSeverityLogsNothing() throws Exception {
        ListAppender<ILoggingEvent> logs = captureLogs();
        when(candidateUseCase.decideCandidate(any())).thenReturn(allowDecision("msg-nosev"));

        postAsChat("""
            { "idempotency_key": "msg-nosev", %s, "candidate": "hola profe" }
        """.formatted(SENDER)).andExpect(status().isOk());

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

    /** PENDING reports no severity, no category and no classifier: it is a "wait", not a verdict. */
    @Test
    void testPendingDecisionReportsNullSeverityCategoryAndClassifier() throws Exception {
        when(candidateUseCase.decideCandidate(any()))
                .thenReturn(ModerationDecision.pending("msg-p", new ModerationDecision.ClassifierRun(ModerationReasonCode.ENGINE_UNAVAILABLE, "none", 800L), "h", ModerationReasonCode.CONTEXTUAL_UNAVAILABLE));

        postAsChat("{ \"idempotency_key\": \"msg-p\", " + SENDER + ", \"candidate\": \"sos un pelotudo\" }")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision", is("PENDING")))
                .andExpect(jsonPath("$.severity", nullValue()))
                .andExpect(jsonPath("$.category", nullValue()))
                .andExpect(jsonPath("$.classifier_used", nullValue()));
    }

    @Test
    void testDecisionEnumMapping() {
        // Sanity: the response DTO maps decision directly.
        assertThat(ModerationDecisionEnum.ALLOW.name()).isEqualTo("ALLOW");
    }

    @Test
    void test400ContextWithNullMessage() throws Exception {
        expectValidationError("{\"idempotency_key\":\"k1\",\"sender_id\":\"alumno-1\",\"candidate\":\"hola\",\"context\":[null]}");
    }

    @Test
    void test400ContextWithRepeatedPosition() throws Exception {
        expectValidationError("{\"idempotency_key\":\"k1\",\"sender_id\":\"alumno-1\",\"candidate\":\"hola\",\"context\":["
                + "{\"position\":-1,\"sender_id\":\"a\",\"text\":\"x\"},"
                + "{\"position\":-1,\"sender_id\":\"b\",\"text\":\"y\"}]}");
    }

    @Test
    void test200OriginFieldsReachTheCommandAndTheRoleIsNotPartOfTheContract() throws Exception {
        when(candidateUseCase.decideCandidate(any())).thenReturn(allowDecision("k1"));

        // sender_role left the contract in 3.0.0: an old client that still sends it is not rejected, it is ignored.
        postAsChat("{\"idempotency_key\":\"k1\",\"candidate\":\"hola\",\"course_cohort_id\":\"cohorte-7\","
                + "\"sender_id\":\"alumno-1\",\"sender_role\":\"student\"}")
                .andExpect(status().isOk());

        var captor = org.mockito.ArgumentCaptor.forClass(ModerationDecisionCommand.class);
        verify(candidateUseCase).decideCandidate(captor.capture());
        assertThat(captor.getValue().courseId()).isEqualTo("cohorte-7");
        assertThat(captor.getValue().senderId()).isEqualTo("alumno-1");
        assertThat(captor.getValue().senderRole()).isNull();
    }

    /** A 1:1 staff chat has no course: the cohort may be missing, the sender may not. */
    @Test
    void test200TheCohortMayBeMissingForAStaffDirectChat() throws Exception {
        when(candidateUseCase.decideCandidate(any())).thenReturn(allowDecision("k1"));

        postAsChat("{\"idempotency_key\":\"k1\",\"candidate\":\"hola\",\"sender_id\":\"docente-1\"}")
                .andExpect(status().isOk());

        var captor = org.mockito.ArgumentCaptor.forClass(ModerationDecisionCommand.class);
        verify(candidateUseCase).decideCandidate(captor.capture());
        assertThat(captor.getValue().courseId()).isNull();
        assertThat(captor.getValue().senderId()).isEqualTo("docente-1");
    }

    @Test
    void test400OriginFieldTooLong() throws Exception {
        expectValidationError("{\"idempotency_key\":\"k1\",\"sender_id\":\"alumno-1\",\"candidate\":\"hola\",\"course_cohort_id\":\"" + "x".repeat(256) + "\"}");
    }

    /** The old name course_id is gone: a client that still sends it does not reach the cohort. */
    @Test
    void testTheOldCourseIdNameIsNotTheCohort() throws Exception {
        when(candidateUseCase.decideCandidate(any())).thenReturn(allowDecision("k1"));

        postAsChat("{\"idempotency_key\":\"k1\",\"candidate\":\"hola\",\"sender_id\":\"a\",\"course_id\":\"curso-42\"}")
                .andExpect(status().isOk());

        var captor = org.mockito.ArgumentCaptor.forClass(ModerationDecisionCommand.class);
        verify(candidateUseCase).decideCandidate(captor.capture());
        assertThat(captor.getValue().courseId()).isNull();
    }

    @Test
    void test422WhenTheKeyIsReusedWithADifferentCandidate() throws Exception {
        when(candidateUseCase.decideCandidate(any()))
                .thenThrow(new ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException());

        postAsChat("{\"idempotency_key\":\"k1\",\"sender_id\":\"alumno-1\",\"candidate\":\"otro texto\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error", is("idempotency_key_reused")));
    }
}
