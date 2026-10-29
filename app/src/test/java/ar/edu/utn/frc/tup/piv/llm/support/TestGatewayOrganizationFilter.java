package ar.edu.utn.frc.tup.piv.llm.support;

import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Acts as the lab Gateway for integration and end-to-end tests: a user request
 * always carries {@code X-Organization-Id} and a service request always states
 * {@code organization_id}. Real Gateways inject those values in production, so
 * the fixtures do not need to repeat the same header in every request.
 *
 * <p>An explicit value is never overwritten: tests that exercise another
 * organization keep sending their own.</p>
 */
@Component
@Profile("test")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TestGatewayOrganizationFilter extends OncePerRequestFilter {

  /** Organization the fake Gateway asserts when the request omits one. */
  public static final UUID ORGANIZATION = TestOrganization.ID;

  /** Gateway principal type for a service-to-service caller. */
  private static final String SERVICE_PRINCIPAL = "service";

  @Override
  protected void doFilterInternal(
      @NonNull HttpServletRequest request,
      @NonNull HttpServletResponse response,
      @NonNull FilterChain chain)
      throws ServletException, IOException {
    chain.doFilter(new GatewayOrganizationRequest(request), response);
  }

  /** Adds the organization only when the request does not already state one. */
  private static final class GatewayOrganizationRequest extends HttpServletRequestWrapper {

    private GatewayOrganizationRequest(HttpServletRequest request) {
      super(request);
    }

    @Override
    public String getHeader(String name) {
      String value = super.getHeader(name);
      if (value == null
          && IdentityHeaders.ORGANIZATION_ID.equalsIgnoreCase(name)
          && !isService()) {
        return ORGANIZATION.toString();
      }
      return value;
    }

    @Override
    public String getParameter(String name) {
      String value = super.getParameter(name);
      if (value == null && "organization_id".equals(name) && isService()) {
        return ORGANIZATION.toString();
      }
      return value;
    }

    private boolean isService() {
      return SERVICE_PRINCIPAL.equalsIgnoreCase(
          super.getHeader(IdentityHeaders.PRINCIPAL_TYPE));
    }
  }
}
