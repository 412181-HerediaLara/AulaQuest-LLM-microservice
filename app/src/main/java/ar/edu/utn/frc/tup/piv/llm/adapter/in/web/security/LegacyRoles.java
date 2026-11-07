package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

/**
 *
 * <p>They repeat the exact roles develop enforced with its {@code require*}
 * guards, so the
 * fallback keeps the previous access while {@code AUTHZ_MODE} is off.
 */
public final class LegacyRoles {
  /** Platform super administrator. */
  public static final String PLATFORM_SUPER_ADMIN_ROLE = "PLATFORM_SUPER_ADMIN";
  /** Platform administrator. */
  public static final String ADMIN_ROLE = "ADMIN";
  /** Institutional manager. */
  public static final String GESTOR_ROLE = "GESTOR";
  /** Active professor. */
  public static final String PROFESSOR_ROLE = "PROFESSOR";
  /** Read-only professor. */
  public static final String PROFESSOR_READ_ONLY_ROLE = "PROFESSOR_READ_ONLY";
  /** Legacy teacher role. */
  public static final String TEACHER_ROLE = "TEACHER";
  /** Legacy teaching role. */
  public static final String DOCENTE_ROLE = "DOCENTE";
  /** Learner. */
  public static final String STUDENT_ROLE = "STUDENT";

  private LegacyRoles() {
  }
}
