package ar.edu.utn.frc.tup.piv.llm.configuration;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Organization scope resolved from Gateway identity or a persisted resource. */
@Component
public class OrganizationScopeContext {

  /** Diagnostic log; never includes identifiers. */
  private static final Logger LOG = LoggerFactory.getLogger(OrganizationScopeContext.class);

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
  /** Whether a conflicting row organization is rejected (on) or only logged. */
  private volatile boolean multiOrgEnabled;

  /**
   * Creates the scope using the configured mode. The mode never supplies an
   * organization: it only decides whether the row guard is enforced or logged.
   * @param mode configured multi-organization mode
   */
  @Autowired
  public OrganizationScopeContext(@Value("${multi-org.mode:off}") String mode) {
    multiOrgEnabled = "on".equalsIgnoreCase(mode);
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

  /** Binds a validated organization to the current worker or listener thread.
   * The caller closes the binding when the processing ends.
   * @param organizationId organization validated for the event or job
   * @return binding that restores the prior thread scope
   * @throws OrganizationScopeUnavailableException if multi-org is on and no
   *     organization was given */
  public Binding bindOrganization(UUID organizationId) {
    if (organizationId == null && multiOrgEnabled) {
      throw new OrganizationScopeUnavailableException();
    }
    ScopeState previous = currentScope.get();
    currentScope.set(new ScopeState(organizationId));
    return new Binding(previous);
  }

  /**
   * Returns the organization selected for this request, if resolved.
   *
   * @return the selected organization, or empty when lookup is needed
   */
  public Optional<UUID> organizationId() {
    return explicitOrganizationId();
  }

  private Optional<UUID> explicitOrganizationId() {
    ScopeState scope = currentScope.get();
    // Un scope sin organización (p. ej. un principal de servicio) no tapa la
    // que el gate del curso o la fila dejaron en el request.
    if (scope != null && scope.organizationId() != null) {
      return Optional.of(scope.organizationId());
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

  /** Organization a row is written with: required with multi-org on, the known
   * one (or none) with it off, so an unowned course can still be written.
   * @return the organization to store, or {@code null} with multi-org off */
  public UUID organizationForWrite() {
    return multiOrgEnabled ? requireOrganizationId() : organizationId().orElse(null);
  }

  // Se compara con "organization_id is not distinct from
  // coalesce(?::uuid, organization_id)": null no filtra, porque con
  // multi-org apagado una fila puede no tener organización.
  /** Organization a read filters by: required with multi-org on, none off.
   * @return the organization to filter by, or {@code null} with multi-org off */
  public UUID organizationFilter() {
    return multiOrgEnabled ? requireOrganizationId() : null;
  }

  /** Optional variant of {@link #organizationFilter()}.
   * @return the organization to filter by; empty with multi-org off */
  public Optional<UUID> optionalOrganizationFilter() {
    return multiOrgEnabled ? organizationId() : Optional.empty();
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
      // Con multi-org apagado una fila puede no tener organización.
      if (multiOrgEnabled) {
        throw new OrganizationScopeUnavailableException();
      }
      return;
    }
    Optional<UUID> requestOrganization = explicitOrganizationId();
    if (requestOrganization.isPresent() && !requestOrganization.get().equals(organizationId)) {
      if (multiOrgEnabled) {
        throw new OrganizationScopeUnavailableException();
      }
      LOG.warn("Row organization differs from the request organization; guard not enforced");
      return;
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
    return organizationFromGateway(principalType, organizationHeader);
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
