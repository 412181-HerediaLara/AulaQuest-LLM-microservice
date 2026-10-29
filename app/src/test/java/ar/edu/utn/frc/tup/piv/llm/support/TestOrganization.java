package ar.edu.utn.frc.tup.piv.llm.support;

import java.util.UUID;

/** Organization used by tests; the platform has no default organization. */
public final class TestOrganization {

  /** Test organization identifier. */
  public static final UUID ID = UUID.fromString("a0000000-0000-4000-8000-000000000001");

  private TestOrganization() { }
}
