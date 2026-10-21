package ar.edu.utn.frc.tup.piv.llm.configuration;

import java.util.Optional;
import java.util.UUID;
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
  /** Request attribute used to retain the organization derived from a resource row. */
  private static final String ORGANIZATION_ATTRIBUTE =
      OrganizationScopeContext.class.getName() + ".organizationId";

  /** Organization scope bound to the current synchronous request thread. */
  private final ThreadLocal<ScopeState> currentScope = new ThreadLocal<>();
  /** Whether private requests require an explicit or row-derived organization. */
  private volatile boolean multiOrgEnabled;

  /** Creates the scope using the configured mode.
   * @param mode configured multi-organization mode */
  public OrganizationScopeContext(@Value("${multi-org.mode:off}") String mode) {
    multiOrgEnabled = "on".equalsIgnoreCase(mode);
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
        UUID organizationId = organizationFromGateway(
            servletAttributes.getRequest().getHeader(IdentityHeaders.PRINCIPAL_TYPE),
            servletAttributes.getRequest().getHeader(IdentityHeaders.ORGANIZATION_ID));
        if (organizationId != null) {
          return Optional.of(organizationId);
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
    Optional<UUID> requestOrganization = organizationId();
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
    if (!USER_PRINCIPAL.equals(principalType) || organizationHeader == null) {
      return null;
    }
    try {
      return UUID.fromString(organizationHeader);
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
