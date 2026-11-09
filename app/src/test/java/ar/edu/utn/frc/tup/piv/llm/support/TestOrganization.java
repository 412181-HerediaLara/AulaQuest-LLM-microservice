package ar.edu.utn.frc.tup.piv.llm.support;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.Optional;
import java.util.UUID;

/** Organization used by tests; the platform has no default organization. */
public final class TestOrganization {

  /** Test organization identifier. */
  public static final UUID ID = UUID.fromString("a0000000-0000-4000-8000-000000000001");

  private TestOrganization() { }

  /** Scope that always answers {@link #ID}, for unit tests of repositories that
   * filter by the caller's organization. Nothing is bound to the thread, so
   * nothing leaks into the next test.
   * @return the scope of the test organization */
  public static OrganizationScopeContext scope() {
    OrganizationScopeContext scope = mock(OrganizationScopeContext.class);
    lenient().when(scope.organizationFilter()).thenReturn(ID);
    lenient().when(scope.organizationForWrite()).thenReturn(ID);
    lenient().when(scope.requireOrganizationId()).thenReturn(ID);
    lenient().when(scope.organizationId()).thenReturn(Optional.of(ID));
    lenient().when(scope.optionalOrganizationFilter()).thenReturn(Optional.of(ID));
    return scope;
  }

  /** Row scope where every course belongs to {@link #ID}; it binds a real
   * context only while the work runs and restores it afterwards.
   * @return the row scope of the test organization */
  public static ar.edu.utn.frc.tup.piv.llm.application.service.RowOrganizationScope rows() {
    return new ar.edu.utn.frc.tup.piv.llm.application.service.RowOrganizationScope(
        new OrganizationScopeContext(), course -> Optional.of(ID));
  }
}
