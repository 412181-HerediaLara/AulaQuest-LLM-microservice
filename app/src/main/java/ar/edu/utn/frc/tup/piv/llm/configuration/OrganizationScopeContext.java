package ar.edu.utn.frc.tup.piv.llm.configuration;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Organization scope resolved from Gateway identity or a persisted resource. */
@Component
public class OrganizationScopeContext {

  /** Organization used by existing data and by the single-organization default mode. */
  public static final UUID TUP_ORGANIZATION_ID =
      UUID.fromString("00000000-0000-4000-8000-000000000001");

  /** Gateway principal type for a person-bound request. */
  private static final String USER_PRINCIPAL = "user";
  /** Gateway principal type for a service-to-service caller. */
  private static final String SERVICE_PRINCIPAL = "service";
  /** Query parameter a service principal uses to assert its organization. */
  public static final String ORGANIZATION_PARAM = "organization_id";
  /** Request attribute used to retain the organization derived from a resource row. */
  private static final String ORGANIZATION_ATTRIBUTE =
      OrganizationScopeContext.class.getName() + ".organizationId";

  /** Organization scope bound to the current synchronous request thread. */
  private final ThreadLocal<ScopeState> currentScope = new ThreadLocal<>();
  /** Whether private requests require an explicit or row-derived organization. */
  private volatile boolean multiOrgEnabled;
  /**
   * Organization assumed for a service caller that states none and owns no
   * course; null = none.
   */
  private final UUID serviceDefaultOrganization;

  /** Creates the scope using the configured mode and no service default.
   * @param mode configured multi-organization mode */
  public OrganizationScopeContext(String mode) {
    this(mode, "");
  }

  /**
   * Creates the scope using the configured mode and service default.
   * @param mode configured multi-organization mode
   * @param serviceDefault organization UUID assumed for service callers that
   *     neither send
   * {@code organization_id} nor target a course owned by an organization; blank
   * disables it
   */
  @Autowired
  public OrganizationScopeContext(
      @Value("${multi-org.mode:off}") String mode,
      @Value("${multi-org.service-default-organization:}") String serviceDefault) {
    multiOrgEnabled = "on".equalsIgnoreCase(mode);
    serviceDefaultOrganization = parseUuid(serviceDefault);
  }

  /** Tells whether organization scoping is enforced.
   * @return true when the multi-organization mode is on */
  public boolean isMultiOrgEnabled() {
    return multiOrgEnabled;
  }

  /**
   * Returns the organization the caller asserted: the Gateway header for a
   * person, the {@code organization_id} query parameter for a service
   * principal. Never falls back.
   * @param request current request
   * @return the asserted organization, or empty when none or malformed
   */
  public Optional<UUID> assertedOrganization(HttpServletRequest request) {
    String type = request.getHeader(IdentityHeaders.PRINCIPAL_TYPE);
    if (SERVICE_PRINCIPAL.equals(type)) {
      return Optional.ofNullable(parseUuid(request.getParameter(ORGANIZATION_PARAM)));
    }
    return Optional.ofNullable(
        organizationFromGateway(type, request.getHeader(IdentityHeaders.ORGANIZATION_ID)));
  }

  /**
   * Pins the organization derived by the course gate on the current request.
   *
   * @param organizationId organization owning the targeted course
   */
  public void bindRequestOrganization(UUID organizationId) {
    RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
    if (attributes != null) {
      attributes.setAttribute(
          ORGANIZATION_ATTRIBUTE, organizationId, RequestAttributes.SCOPE_REQUEST);
    }
  }

  /** Binds the Gateway identity to the current thread for one request.
   * @param principalType Gateway principal type
   * @param organizationHeader Gateway organization header
   * @return binding that restores the prior thread scope */
  public Binding bindRequest(String principalType, String organizationHeader) {
    ScopeState previous = currentScope.get();
    UUID organizationId = resolveRequestOrganization(principalType, organizationHeader);
    currentScope.set(new ScopeState(organizationId));
    return new Binding(previous);
  }

  /**
   * Returns the organization selected for this request, if resolved.
   *
   * @return the selected organization, or empty when lookup is needed
   */
  public Optional<UUID> organizationId() {
    if (!multiOrgEnabled) {
      return Optional.of(TUP_ORGANIZATION_ID);
    }
    Optional<UUID> explicit = explicitOrganizationId();
    if (explicit.isPresent()) {
      return explicit;
    }
    if (serviceDefaultOrganization != null && isServiceRequest()) {
      return Optional.of(serviceDefaultOrganization);
    }
    return Optional.empty();
  }

  private boolean isServiceRequest() {
    return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs
        && SERVICE_PRINCIPAL.equals(attrs.getRequest().getHeader(IdentityHeaders.PRINCIPAL_TYPE));
  }

  private Optional<UUID> explicitOrganizationId() {
    ScopeState scope = currentScope.get();
    if (scope != null) {
      return Optional.ofNullable(scope.organizationId());
    }
    RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
    if (attributes != null) {
      Object requestOrganization =
          attributes.getAttribute(ORGANIZATION_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
      if (requestOrganization instanceof UUID organizationId) {
        return Optional.of(organizationId);
      }
      if (attributes instanceof ServletRequestAttributes servletAttributes) {
        Optional<UUID> asserted = assertedOrganization(servletAttributes.getRequest());
        if (asserted.isPresent()) {
          return asserted;
        }
      }
    }
    return Optional.empty();
  }

  /**
   * Requires organization context for a tenant-owned write or list operation.
   *
   * @return the current organization
   * @throws OrganizationScopeUnavailableException if no safe organization exists
   */
  public UUID requireOrganizationId() {
    return organizationId().orElseThrow(OrganizationScopeUnavailableException::new);
  }

  /**
   * Binds an organization read from a persisted row.
   *
   * @param organizationId organization stored on that row
   * @throws OrganizationScopeUnavailableException if
   *     the row conflicts with request scope
   */
  public void bindResourceOrganization(UUID organizationId) {
    if (organizationId == null) {
      throw new OrganizationScopeUnavailableException();
    }
    if (!multiOrgEnabled) {
      // Off: every query already filters by TUP; the Gateway header must not
      // reject the row.
      return;
    }
    Optional<UUID> requestOrganization = explicitOrganizationId();
    if (requestOrganization.isPresent() && !requestOrganization.get().equals(organizationId)) {
      throw new OrganizationScopeUnavailableException();
    }
    RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
    if (attributes != null) {
      attributes.setAttribute(
          ORGANIZATION_ATTRIBUTE, organizationId, RequestAttributes.SCOPE_REQUEST);
    } else if (currentScope.get() != null) {
      currentScope.set(new ScopeState(organizationId));
    }
  }

  /** Updates the mode in focused tests.
   * @param mode configured value of {@code multi-org.mode} */
  public void setMultiOrgMode(String mode) {
    this.multiOrgEnabled = "on".equalsIgnoreCase(mode);
  }

  private UUID resolveRequestOrganization(String principalType, String organizationHeader) {
    return multiOrgEnabled
        ? organizationFromGateway(principalType, organizationHeader)
        : TUP_ORGANIZATION_ID;
  }

  private UUID organizationFromGateway(String principalType, String organizationHeader) {
    return USER_PRINCIPAL.equals(principalType) ? parseUuid(organizationHeader) : null;
  }

  private static UUID parseUuid(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(value.trim());
    } catch (IllegalArgumentException exception) {
      return null;
    }
  }

  /** Restores the prior thread scope after the request completes. */
  public final class Binding implements AutoCloseable {
    /** Scope that was active before this binding was opened. */
    private final ScopeState previous;
    /** Guards against restoring the same prior scope more than once. */
    private boolean closed;

    private Binding(ScopeState previousScope) {
      this.previous = previousScope;
    }

    /** Restores the prior scope; repeated calls are harmless. */
    @Override
    public void close() {
      if (closed) {
        return;
      }
      closed = true;
      if (previous == null) {
        currentScope.remove();
      } else {
        currentScope.set(previous);
      }
    }
  }

  private record ScopeState(UUID organizationId) { }

  /** Generic 404 raised when a tenant operation has no resolvable organization. */
  public static final class OrganizationScopeUnavailableException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** Creates the generic exception without exposing resource identifiers. */
    public OrganizationScopeUnavailableException() {
      super("Organization context is unavailable");
    }
  }
}
