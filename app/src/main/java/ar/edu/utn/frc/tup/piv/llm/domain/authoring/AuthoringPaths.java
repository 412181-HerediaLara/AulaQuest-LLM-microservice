package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Repository path rules for authoring: relative, normalized and outside
 * {@code .git}. The editor layout is not reused because this flow accepts any
 * repository file except Git metadata. */
public final class AuthoringPaths {
  /** Forbidden segment in any position. */
  private static final String GIT_SEGMENT = ".git";
  /** Contract path separator. */
  private static final String SEPARATOR = "/";
  /** Windows absolute path prefix. */
  private static final String WINDOWS_ABSOLUTE = "^[A-Za-z]:.*";

  private AuthoringPaths() {
    // Utility class.
  }

  /**
   * @param path received path
   * @return whether the path is relative, normalized and outside {@code .git}
   */
  public static boolean isSafe(String path) {
    if (path == null || path.isBlank() || path.indexOf('\\') >= 0
        || path.startsWith(SEPARATOR) || path.matches(WINDOWS_ABSOLUTE)) {
      return false;
    }
    if (path.endsWith(SEPARATOR) || path.contains("//")) {
      return false;
    }
    for (String segment : path.split(SEPARATOR, -1)) {
      if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)
          || GIT_SEGMENT.equals(segment)) {
        return false;
      }
    }
    return true;
  }
}
