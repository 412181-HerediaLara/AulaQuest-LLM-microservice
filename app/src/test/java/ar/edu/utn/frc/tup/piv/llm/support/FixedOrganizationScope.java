package ar.edu.utn.frc.tup.piv.llm.support;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.Optional;
import java.util.UUID;

/** Organization scope of unit tests that exercise repositories without an HTTP request. */
public final class FixedOrganizationScope extends OrganizationScopeContext {

  /** Organization every operation runs for. */
  private final UUID organization;

  /** Scope fixed to the test organization. */
  public FixedOrganizationScope() {
    this(TestOrganization.ID);
  }

  /** @param organizationParam organization every operation runs for */
  public FixedOrganizationScope(UUID organizationParam) {
    super("on");
    this.organization = organizationParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> organizationId() {
    return Optional.of(organization);
  }
}
