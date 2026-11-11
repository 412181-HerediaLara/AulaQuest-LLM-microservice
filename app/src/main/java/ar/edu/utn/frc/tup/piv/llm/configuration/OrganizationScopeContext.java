package ar.edu.utn.frc.tup.piv.llm.configuration;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Organization scope resolved from Gateway identity or a persisted resource. */
@Component
public class OrganizationScopeContext {

  /** Gateway principal type for a person-bound request. */
  private static final String USER_PRINCIPAL = "user";
  /** Gateway principal type for a service-to-service caller. */
  private static final String SERVICE_PRINCIPAL = "service";
  /** Query parameter that is only compared with the Gateway header. */
  public static final String ORGANIZATION_PARAM = "organization_id";
  /** Request attribute used to retain the organization derived from a resource row. */
  private static final String ORGANIZATION_ATTRIBUTE =
      OrganizationScopeContext.class.getName() + ".organizationId";

  /** Organization scope of the current thread, shared by every instance: one
   * thread works for one organization at a time. */
  private static final ThreadLocal<ScopeState> CURRENT_SCOPE = new ThreadLocal<>();
  /** Resolver for {@link #propagateCurrent}, which has no bean at hand. */
  private static final OrganizationScopeContext SHARED = new OrganizationScopeContext();

  /** Creates an empty context; requests and workers bind validated scope. */
  @Autowired
  public OrganizationScopeContext() { }

  /**
   * Returns the organization the caller asserted: the Gateway header, which the
   * Gateway writes from the signed token claim for a person and for a service
   * principal alike. The {@code organization_id} query parameter is never a
   * source. Never falls back.
   * @param request current request
   * @return the asserted organization, or empty when none or malformed
   */
  public Optional<UUID> assertedOrganization(HttpServletRequest request) {
    String type = request.getHeader(IdentityHeaders.PRINCIPAL_TYPE);
    if (SERVICE_PRINCIPAL.equals(type)) {
      return ServiceOrganizationAssertion.of(request);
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
    ScopeState previous = CURRENT_SCOPE.get();
    UUID organizationId = resolveRequestOrganization(principalType, organizationHeader);
    CURRENT_SCOPE.set(new ScopeState(organizationId));
    return new Binding(previous);
  }

  /** Binds a validated organization to the current worker or listener thread.
   * The caller closes the binding when the processing ends.
   * @param organizationId organization validated for the event or job
   * @return binding that restores the prior thread scope
   * @throws OrganizationScopeUnavailableException if no organization was given */
  public Binding bindOrganization(UUID organizationId) {
    if (organizationId == null) {
      throw new OrganizationScopeUnavailableException();
    }
    ScopeState previous = CURRENT_SCOPE.get();
    CURRENT_SCOPE.set(new ScopeState(organizationId));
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

  /** Organization of the current thread, for code that has no bean at hand.
   * @return the bound or asserted organization, if any */
  public static Optional<UUID> current() {
    return SHARED.organizationId();
  }

  /** Carries the caller's organization to a worker thread of the same call,
   * such as the timed call to the provider; without one the work runs as is.
   * @param <T> result
   * @param body work to run in another thread
   * @return work that binds the caller's organization while it runs */
  public static <T> java.util.function.Supplier<T> propagateCurrent(java.util.function.Supplier<T> body) {
    UUID organization = SHARED.organizationId().orElse(null);
    if (organization == null) {
      return body;
    }
    return () -> {
      try (var ignored = SHARED.bindOrganization(organization)) {
        return body.get();
      }
    };
  }

  private Optional<UUID> explicitOrganizationId() {
    ScopeState scope = CURRENT_SCOPE.get();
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

  /** Organization a row is written with.
   * @return the required organization to store */
  public UUID organizationForWrite() {
    return requireOrganizationId();
  }

  /** Organization a tenant read filters by.
   * @return the required organization to filter by */
  public UUID organizationFilter() {
    return requireOrganizationId();
  }

  /** Optional filter for explicitly platform-scoped reads.
   * @return the organization, or empty when this operation is platform-scoped */
  public Optional<UUID> optionalOrganizationFilter() {
    return organizationId();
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
    Optional<UUID> requestOrganization = explicitOrganizationId();
    if (requestOrganization.isPresent() && !requestOrganization.get().equals(organizationId)) {
      throw new OrganizationScopeUnavailableException();
    }
    RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
    if (attributes != null) {
      attributes.setAttribute(
          ORGANIZATION_ATTRIBUTE, organizationId, RequestAttributes.SCOPE_REQUEST);
    } else if (CURRENT_SCOPE.get() != null) {
      CURRENT_SCOPE.set(new ScopeState(organizationId));
    }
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
        CURRENT_SCOPE.remove();
      } else {
        CURRENT_SCOPE.set(previous);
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
