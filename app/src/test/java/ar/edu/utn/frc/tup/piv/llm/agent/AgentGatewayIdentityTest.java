package ar.edu.utn.frc.tup.piv.llm.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.MentionAdmission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.validation.MentionSenderValidator;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AgentGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AgentGatewayAuthorization.Decision;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.MentionLoopCircuitBreaker;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

@DisplayName("LLM-S18-H02 #4060 — El rol declarado se contrasta con la identidad del Gateway")
class AgentGatewayIdentityTest {

  private static final String SCOPE = "llm.agent.mention";
  private static final String USER = UUID.randomUUID().toString();

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void economicAdmissionNeverUsesTheLegacyObservationOnlyAuthorization() {
    var authorization = new AgentGatewayAuthorization("chat-service", SCOPE, false);
    assertThatThrownBy(() -> authorization.requireBudgetActor(UUID.fromString(USER)))
        .satisfies(e -> assertCoded(e, "UNAUTHENTICATED", HttpStatus.UNAUTHORIZED));
    authenticate("other-service", List.of(SCOPE), USER, Set.of("STUDENT"));
    assertThatThrownBy(() -> authorization.requireBudgetActor(UUID.fromString(USER)))
        .satisfies(e -> assertCoded(e, "UNAUTHENTICATED", HttpStatus.UNAUTHORIZED));
    authenticate("chat-service", List.of("unrelated.scope"), USER, Set.of("STUDENT"));
    assertThatThrownBy(() -> authorization.requireBudgetActor(UUID.fromString(USER)))
        .satisfies(e -> assertCoded(e, "UNAUTHENTICATED", HttpStatus.UNAUTHORIZED));
  }

  @Test
  void economicFunctionalStudentMustMatchDelegationWhenPresent() {
    var authorization = new AgentGatewayAuthorization("chat-service", SCOPE, false);
    authenticate("chat-service", List.of(SCOPE), USER, Set.of("STUDENT"));
    assertThat(authorization.requireBudgetActor(UUID.fromString(USER)).delegatedUserId()).isEqualTo(UUID.fromString(USER));
    assertThatThrownBy(() -> authorization.requireBudgetActor(UUID.randomUUID()))
        .satisfies(e -> assertCoded(e, "LLM_DELEGATED_IDENTITY_INVALID", HttpStatus.FORBIDDEN));
    authenticate("chat-service", List.of(SCOPE), null, Set.of());
    assertThat(authorization.requireBudgetActor(UUID.fromString(USER)).delegatedUserId()).isEqualTo(UUID.fromString(USER));
  }

  private static void authenticate(
      String serviceId, List<String> scopes, String delegatedUser, Set<String> roles) {
    var token =
        new UsernamePasswordAuthenticationToken(
            serviceId, null, scopes.stream().map(SimpleGrantedAuthority::new).toList());
    token.setDetails(new GatewayCallerDetails(delegatedUser, "req-1", null, Set.of(), roles));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @Nested
  @DisplayName("Modo estricto (llm.agent.enforce-gateway-identity=true)")
  class Enforced {
    private final AgentGatewayAuthorization authorization =
        new AgentGatewayAuthorization("chat-service", SCOPE, true);

    @Test
    @DisplayName("Alumno real que declara student: se permite")
    void consistentStudentIsAllowed() {
      authenticate("chat-service", List.of(SCOPE), USER, Set.of("STUDENT"));
      assertThat(authorization.check("student")).isEqualTo(Decision.ALLOW);
      assertThat(authorization.callerServiceId()).isEqualTo("chat-service");
      assertThat(authorization.delegatedUser()).isEqualTo(USER);
    }

    @Test
    @DisplayName("Docente real que declara teacher: se permite")
    void consistentTeacherIsAllowed() {
      authenticate("chat-service", List.of(SCOPE), USER, Set.of("DOCENTE"));
      assertThat(authorization.check("Teacher")).isEqualTo(Decision.ALLOW);
    }

    @Test
    @DisplayName("Declara student pero el usuario real no lo es: se descarta")
    void mismatchedRoleIsDropped() {
      authenticate("chat-service", List.of(SCOPE), USER, Set.of("BOT"));
      assertThat(authorization.check("student")).isEqualTo(Decision.DROP);
      authenticate("chat-service", List.of(SCOPE), USER, Set.of("STUDENT"));
      assertThat(authorization.check("teacher")).isEqualTo(Decision.DROP);
      assertThat(authorization.check("bot")).isEqualTo(Decision.DROP);
      assertThat(authorization.check(null)).isEqualTo(Decision.DROP);
    }

    @Test
    @DisplayName("Sin usuario real en X-Delegated-User: se descarta")
    void missingDelegatedUserIsDropped() {
      authenticate("chat-service", List.of(SCOPE), "  ", Set.of("STUDENT"));
      assertThat(authorization.check("student")).isEqualTo(Decision.DROP);
      assertThat(authorization.delegatedUser()).isNull();
    }

    @Test
    @DisplayName("Servicio no confiable, sin scope o sin autenticación: 401")
    void untrustedCallerGets401() {
      authenticate("otro-servicio", List.of(SCOPE), USER, Set.of("STUDENT"));
      assertThatThrownBy(() -> authorization.check("student"))
          .isInstanceOfSatisfying(
              CodedException.class,
              e -> assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(401));
      authenticate("chat-service", List.of("llm.moderation.decide"), USER, Set.of("STUDENT"));
      assertThatThrownBy(() -> authorization.check("student"))
          .isInstanceOf(CodedException.class);
      SecurityContextHolder.clearContext();
      assertThatThrownBy(() -> authorization.check("student"))
          .isInstanceOf(CodedException.class);
      assertThat(authorization.callerServiceId()).isNull();
    }

    @Test
    @DisplayName("El bypass local de workbench se respeta")
    void workbenchIsAllowed() {
      authenticate("workbench", List.of("ROLE_WORKBENCH"), null, Set.of());
      assertThat(authorization.check("student")).isEqualTo(Decision.ALLOW);
      assertThat(authorization.callerServiceId()).isNull();
    }
  }

  @Nested
  @DisplayName("Modo observación (por defecto, hasta la adenda #4048)")
  class Observing {
    private final AgentGatewayAuthorization authorization =
        new AgentGatewayAuthorization("chat-service", SCOPE, false);

    @Test
    @DisplayName("Una identidad inconsistente o ausente no corta: solo se loguea")
    void inconsistentIdentityIsOnlyLogged() {
      authenticate("otro-servicio", List.of(), null, Set.of());
      assertThat(authorization.check("student")).isEqualTo(Decision.ALLOW);
      SecurityContextHolder.clearContext();
      assertThat(authorization.check("teacher")).isEqualTo(Decision.ALLOW);
      authenticate("chat-service", List.of(SCOPE), USER, Set.of("STUDENT"));
      assertThat(authorization.check("student")).isEqualTo(Decision.ALLOW);
    }
  }

  @Nested
  @DisplayName("Por HTTP con GatewayIdentityFilter, en modo estricto")
  class OverHttp {

    private final MockMvc mvc =
        MockMvcBuilders.standaloneSetup(
                new AgentMentionController(
                    null,
                    new MentionSenderValidator(),
                    new MentionLoopCircuitBreaker(),
                    new AgentSelfMentionSanitizer(),
                    new MentionAdmission(
                        new AgentGatewayAuthorization("chat-service", SCOPE, true), null, null)))
            .addFilters(new GatewayIdentityFilter())
            .setControllerAdvice(new ApiExceptionHandler())
            .build();

    private MockHttpServletRequestBuilder mention(String threadId, String senderRole) {
      return post("/api/llm/v1/agent/mentions")
          .contentType(MediaType.APPLICATION_JSON)
          .content(
              """
              {"message_id":"m-1","cohort_id":"c-1","thread_id":"%s","sender_role":"%s",
               "student_id":"st-1","text":"@agente hola"}"""
                  .formatted(threadId, senderRole));
    }

    @Test
    @DisplayName("chat-service con scope, usuario real alumno: 200")
    void consistentIdentityIsAnswered() throws Exception {
      mvc.perform(
              mention("th-ok", "student")
                  .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                  .header(IdentityHeaders.SERVICE_ID, "chat-service")
                  .header(IdentityHeaders.SERVICE_SCOPES, SCOPE)
                  .header(IdentityHeaders.DELEGATED_USER, USER)
                  .header(IdentityHeaders.USER_ROLES, "STUDENT"))
          .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Un bot que declara student: 204 sin procesar")
    void botDeclaringStudentIsDropped() throws Exception {
      mvc.perform(
              mention("th-spoof", "student")
                  .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                  .header(IdentityHeaders.SERVICE_ID, "chat-service")
                  .header(IdentityHeaders.SERVICE_SCOPES, SCOPE)
                  .header(IdentityHeaders.DELEGATED_USER, USER)
                  .header(IdentityHeaders.USER_ROLES, "BOT"))
          .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("Otro servicio de la plataforma: 401")
    void otherServiceIsRejected() throws Exception {
      mvc.perform(
              mention("th-other", "student")
                  .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                  .header(IdentityHeaders.SERVICE_ID, "practice-service")
                  .header(IdentityHeaders.SERVICE_SCOPES, "llm.tutor.interact")
                  .header(IdentityHeaders.DELEGATED_USER, USER)
                  .header(IdentityHeaders.USER_ROLES, "STUDENT"))
          .andExpect(status().isUnauthorized());
    }
  }
}
