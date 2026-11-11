package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpChatCaller;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpChatResult;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpChatService;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceForbiddenException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class HelpChatControllerTest {

  private HelpChatService chatService;
  private HelpAudienceResolver audienceResolver;
  private OrganizationScopeContext organizationScope;
  private HelpChatController controller;
  private HttpServletRequest request;

  private final UUID organizationId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();

  // El contexto de seguridad y los atributos de request viven en el hilo: sin limpiarlos, el
  // siguiente test del mismo JVM los hereda (y con ellos una organización ajena).
  @AfterEach
  void clearThreadContext() {
    RequestContextHolder.resetRequestAttributes();
    SecurityContextHolder.clearContext();
  }

  @BeforeEach
  void setUp() {
    chatService = mock(HelpChatService.class);
    audienceResolver = mock(HelpAudienceResolver.class);
    organizationScope = mock(OrganizationScopeContext.class);
    controller = new HelpChatController(chatService, audienceResolver, organizationScope);
    request = mock(HttpServletRequest.class);

    when(organizationScope.assertedOrganization(request)).thenReturn(Optional.of(organizationId));
    when(request.getHeader(IdentityHeaders.USER_ID)).thenReturn(userId.toString());
    when(audienceResolver.resolveAudience()).thenReturn(HelpAudience.STUDENT);

    // Principal humano autenticado (requerido por GatewayUserSupport.requireHumanAccount)
    var token = UsernamePasswordAuthenticationToken.authenticated(
        userId.toString(), null, java.util.List.of());
    token.setDetails(new ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails(
        userId.toString(), "req-1", null, java.util.Set.of(), java.util.Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
    var mockRequest = new MockHttpServletRequest();
    mockRequest.addHeader("X-User-Id", userId.toString());
    mockRequest.addHeader("X-Request-Id", "req-1");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(mockRequest));
  }

  @Test
  void chatReturnsOkWithSessionAndReply() {
    UUID sessionId = UUID.randomUUID();
    var chatRequest = new HelpChatRequest(sessionId, "¿Cómo creo un curso?");
    when(chatService.chat(eq(sessionId), eq("¿Cómo creo un curso?"), eq(new HelpChatCaller(organizationId, userId, HelpAudience.STUDENT))))
        .thenReturn(new HelpChatResult(sessionId, "Para crear un curso..."));

    ResponseEntity<HelpChatResponse> response = controller.chat(chatRequest, request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().sessionId()).isEqualTo(sessionId);
    assertThat(response.getBody().reply()).isEqualTo("Para crear un curso...");
  }

  @Test
  void chatThrowsOrganizationUnavailableWhenOrgHeaderMissing() {
    when(organizationScope.assertedOrganization(request)).thenReturn(Optional.empty());
    when(organizationScope.organizationId()).thenReturn(Optional.empty());

    var chatRequest = new HelpChatRequest(null, "¿Cómo creo un curso?");

    assertThatThrownBy(() -> controller.chat(chatRequest, request))
        .isInstanceOf(OrganizationScopeUnavailableException.class);
  }

  @Test
  void chatIsRejectedWhenThereIsNoDelegatedIdentity() {
    SecurityContextHolder.getContext().setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated("anonimo", null, java.util.List.of()));
    var chatRequest = new HelpChatRequest(null, "¿Cómo creo un curso?");

    assertThatThrownBy(() -> controller.chat(chatRequest, request))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class);
    assertThatThrownBy(() -> controller.closeSession(UUID.randomUUID(), request))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class);
  }

  @Test
  void closeSessionReturnsNoContent() {
    UUID sessionId = UUID.randomUUID();

    ResponseEntity<Void> response = controller.closeSession(sessionId, request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    verify(chatService).closeSession(sessionId, organizationId, userId);
  }

  @Test
  void withoutPermissionTheAnswerIs403BeforeAnyOrganizationError() {
    when(audienceResolver.resolveAudience())
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceForbiddenException("sin permiso"));
    when(organizationScope.assertedOrganization(request)).thenReturn(Optional.empty());
    when(organizationScope.organizationId()).thenReturn(Optional.empty());
    var chatRequest = new HelpChatRequest(null, "¿Cómo creo un curso?");
    UUID sessionId = UUID.randomUUID();

    assertThatThrownBy(() -> controller.chat(chatRequest, request))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceForbiddenException.class);
    assertThatThrownBy(() -> controller.closeSession(sessionId, request))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceForbiddenException.class);
  }
}
