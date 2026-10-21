package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class GatewayIdentityOrganizationContextTest {

  private static final String USER_ID = "00000000-0000-4000-8000-000000000101";
  private static final String ORGANIZATION_ID = "00000000-0000-4000-8000-000000000001";

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
    RequestContextHolder.resetRequestAttributes();
  }

  @Test
  void hidesMissingOrganizationContextWithTheNotFoundProblem() throws ServletException, IOException {
    var filter = new GatewayIdentityFilter();
    filter.setMultiOrgMode("on");
    var request = userRequest("/api/llm/courses");
    request.addHeader("X-Request-Id", "request-101");
    var response = new MockHttpServletResponse();

    filter.doFilter(request, response, new MockFilterChain());

    var problem = new ObjectMapper().readTree(response.getContentAsString());
    assertThat(response.getStatus()).isEqualTo(404);
    assertThat(response.getContentType()).isEqualTo("application/problem+json");
    assertThat(problem.path("error").asText()).isEqualTo("not_found");
    assertThat(problem.path("request_id").asText()).isEqualTo("request-101");
    assertThat(problem.path("detail").asText())
        .isEqualTo("El recurso solicitado no está disponible");
  }

  @Test
  void permitsAValidOrganizationAndLeavesPublicRoutesOutsideTheRequirement()
      throws ServletException, IOException {
    var filter = new GatewayIdentityFilter();
    filter.setMultiOrgMode("on");
    var privateRequest = userRequest("/api/llm/courses");
    privateRequest.addHeader(IdentityHeaders.ORGANIZATION_ID, ORGANIZATION_ID);
    var privateChain = new MockFilterChain();

    filter.doFilter(privateRequest, new MockHttpServletResponse(), privateChain);

    assertThat(privateChain.getRequest()).isSameAs(privateRequest);

    var publicRequest = userRequest("/api/llm/public/status");
    var publicChain = new MockFilterChain();
    filter.doFilter(publicRequest, new MockHttpServletResponse(), publicChain);

    assertThat(publicChain.getRequest()).isSameAs(publicRequest);
  }

  @Test
  void resolvesOrganizationFromGatewayHeadersInTheServletRequestContext() {
    var organizationScope = new OrganizationScopeContext("on");
    var request = userRequest("/api/llm/courses");
    request.addHeader(IdentityHeaders.ORGANIZATION_ID, ORGANIZATION_ID);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

    assertThat(organizationScope.requireOrganizationId())
        .isEqualTo(UUID.fromString(ORGANIZATION_ID));
  }

  @Test
  void keepsTupOrganizationWhenMultiOrgModeIsOff() {
    var organizationScope = new OrganizationScopeContext("off");
    var request = userRequest("/api/llm/courses");
    request.addHeader(IdentityHeaders.ORGANIZATION_ID, UUID.randomUUID().toString());
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

    assertThat(organizationScope.requireOrganizationId())
        .isEqualTo(OrganizationScopeContext.TUP_ORGANIZATION_ID);
  }

  @Test
  void serviceCallerCanDeriveOrganizationFromItsPersistedResource() {
    var organizationScope = new OrganizationScopeContext("on");
    try (var binding = organizationScope.bindRequest("service", null)) {
      assertThat(organizationScope.organizationId()).isEmpty();
      organizationScope.bindResourceOrganization(UUID.fromString(ORGANIZATION_ID));
      assertThat(organizationScope.requireOrganizationId())
          .isEqualTo(UUID.fromString(ORGANIZATION_ID));
    }
    assertThat(organizationScope.organizationId()).isEmpty();
  }

  @Test
  void serviceCallerWithoutAResourceCannotStartATenantWrite() {
    var organizationScope = new OrganizationScopeContext("on");
    try (var binding = organizationScope.bindRequest("service", null)) {
      assertThatThrownBy(organizationScope::requireOrganizationId)
          .isInstanceOf(
              OrganizationScopeContext.OrganizationScopeUnavailableException.class);
    }
  }

  private MockHttpServletRequest userRequest(String path) {
    var request = new MockHttpServletRequest("GET", path);
    request.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "user");
    request.addHeader(IdentityHeaders.USER_ID, USER_ID);
    return request;
  }
}
