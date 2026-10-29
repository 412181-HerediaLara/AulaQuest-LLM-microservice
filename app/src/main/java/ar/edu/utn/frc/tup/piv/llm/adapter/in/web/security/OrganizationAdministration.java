package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

/**
 * Tells whether the current person administers the organization, which lets
 * them operate any course of it
 * without being a member. The decision belongs to the permission catalogue, not
 * to a role name.
 */
public interface OrganizationAdministration {

  /** Administration that nobody holds: the caller is only ever a course member. */
  OrganizationAdministration NONE = () -> false;

  /**
   * Checks the current request identity.
   *
   * @return {@code true} when the person holds the organization administration
   *     permission
   */
  boolean holds();
}
