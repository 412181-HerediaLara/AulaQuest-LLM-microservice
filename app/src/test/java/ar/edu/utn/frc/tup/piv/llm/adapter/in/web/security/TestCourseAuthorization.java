package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.support.FixedOrganizationScope;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.Optional;

/** Builds {@link CourseAuthorization} for unit tests that do not exercise
 * delegated organization administration. */
public final class TestCourseAuthorization {
  private TestCourseAuthorization() { }

  /** @param memberships course membership port
   * @return authorization that requires membership, without administrators */
  public static CourseAuthorization of(CourseMembershipPort memberships) {
    return of(memberships, true);
  }

  /** @param memberships course membership port
   * @param requireMembership whether the gateway user must teach the cohort
   * @return authorization without organization administrators */
  public static CourseAuthorization of(CourseMembershipPort memberships, boolean requireMembership) {
    return of(memberships, requireMembership, OrganizationAdministration.NONE);
  }

  /** @param memberships course membership port
   * @param requireMembership whether the gateway user must teach the cohort
   * @param administration who administers the organization
   * @return authorization without the delegated-person check */
  public static CourseAuthorization of(
      CourseMembershipPort memberships, boolean requireMembership, OrganizationAdministration administration) {
    return new CourseAuthorization(memberships, requireMembership, administration,
        new CourseOrganizationAuthorization(
            course -> Optional.of(TestOrganization.ID), new FixedOrganizationScope(), null));
  }
}
