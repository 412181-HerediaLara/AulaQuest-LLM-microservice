package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpStepImageQueryService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceForbiddenException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpImageContent;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImageNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class HelpStepImageControllerTest {

  private HelpStepImageQueryService service;
  private HelpAudienceResolver audienceResolver;
  private OrganizationScopeContext organizationScope;
  private HelpStepImageController controller;
  private HttpServletRequest request;

  private final UUID organizationId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final UUID imageId = UUID.randomUUID();
  private final HelpImageContent content =
      new HelpImageContent(imageId, "image/webp", "abc123", new byte[] {1, 2, 3});

  @AfterEach
  void clearThreadContext() {
    RequestContextHolder.resetRequestAttributes();
    SecurityContextHolder.clearContext();
  }

  @BeforeEach
  void setUp() {
    service = mock(HelpStepImageQueryService.class);
    audienceResolver = mock(HelpAudienceResolver.class);
    organizationScope = mock(OrganizationScopeContext.class);
    controller = new HelpStepImageController(service, audienceResolver, organizationScope);
    request = mock(HttpServletRequest.class);

    when(organizationScope.assertedOrganization(request)).thenReturn(Optional.of(organizationId));
    when(audienceResolver.resolveAudience()).thenReturn(HelpAudience.STUDENT);
    when(service.content(imageId, HelpAudience.STUDENT, organizationId)).thenReturn(content);
    when(service.sha256(imageId, HelpAudience.STUDENT, organizationId)).thenReturn("abc123");

    var token = UsernamePasswordAuthenticationToken.authenticated(userId.toString(), null, java.util.List.of());
    token.setDetails(new ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails(
        userId.toString(), "req-1", null, java.util.Set.of(), java.util.Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
    var mockRequest = new MockHttpServletRequest();
    mockRequest.addHeader("X-User-Id", userId.toString());
    mockRequest.addHeader("X-Request-Id", "req-1");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(mockRequest));
  }

  @Test
  void returnsTheBytesWithTypeEtagAndPrivateCache() {
    ResponseEntity<byte[]> response = controller.content(imageId, null, request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).containsExactly(1, 2, 3);
    assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.parseMediaType("image/webp"));
    assertThat(response.getHeaders().getETag()).isEqualTo("\"abc123\"");
    assertThat(response.getHeaders().getCacheControl()).isEqualTo("max-age=86400, private");
    assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
  }

  @Test
  void returns304WhenIfNoneMatchEqualsTheEtag() {
    ResponseEntity<byte[]> response = controller.content(imageId, "\"abc123\"", request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_MODIFIED);
    assertThat(response.getBody()).isNull();
    assertThat(response.getHeaders().getETag()).isEqualTo("\"abc123\"");
    assertThat(response.getHeaders().getCacheControl()).contains("private");
    verify(service, never()).content(imageId, HelpAudience.STUDENT, organizationId);
  }

  @Test
  void aValidatorForAnImageThatIsNotTheirsIsNotFound() {
    when(service.sha256(imageId, HelpAudience.STUDENT, organizationId))
        .thenThrow(new HelpStepImageNotFoundException(imageId));

    assertThatThrownBy(() -> controller.content(imageId, "\"abc123\"", request))
        .isInstanceOf(HelpStepImageNotFoundException.class);
  }

  @Test
  void returns304ForAWeakValidatorOrAListContainingIt() {
    assertThat(controller.content(imageId, "W/\"abc123\"", request).getStatusCode())
        .isEqualTo(HttpStatus.NOT_MODIFIED);
    assertThat(controller.content(imageId, "\"other\", \"abc123\"", request).getStatusCode())
        .isEqualTo(HttpStatus.NOT_MODIFIED);
    assertThat(controller.content(imageId, "*", request).getStatusCode()).isEqualTo(HttpStatus.NOT_MODIFIED);
  }

  @Test
  void returns200WhenIfNoneMatchDiffers() {
    assertThat(controller.content(imageId, "\"other\"", request).getStatusCode()).isEqualTo(HttpStatus.OK);
  }

  @Test
  void propagatesNotFound() {
    when(service.content(imageId, HelpAudience.STUDENT, organizationId))
        .thenThrow(new HelpStepImageNotFoundException(imageId));

    assertThatThrownBy(() -> controller.content(imageId, null, request))
        .isInstanceOf(HelpStepImageNotFoundException.class);
  }

  @Test
  void propagatesForbiddenFromTheAudienceResolver() {
    when(audienceResolver.resolveAudience()).thenThrow(new HelpAudienceForbiddenException("sin permisos"));

    assertThatThrownBy(() -> controller.content(imageId, null, request))
        .isInstanceOf(HelpAudienceForbiddenException.class);
  }

  @Test
  void failsWhenThereIsNoOrganization() {
    when(organizationScope.assertedOrganization(request)).thenReturn(Optional.empty());
    when(organizationScope.organizationId()).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.content(imageId, null, request))
        .isInstanceOf(OrganizationScopeUnavailableException.class);
  }

  @Test
  void fallsBackToTheScopeOrganization() {
    when(organizationScope.assertedOrganization(request)).thenReturn(Optional.empty());
    when(organizationScope.organizationId()).thenReturn(Optional.of(organizationId));

    assertThat(controller.content(imageId, null, request).getStatusCode()).isEqualTo(HttpStatus.OK);
  }
}
