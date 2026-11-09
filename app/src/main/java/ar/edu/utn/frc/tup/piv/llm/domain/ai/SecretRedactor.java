package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.regex.Pattern;

/** Removes credentials from the workspace context before it is sent to a provider. */
@SuppressWarnings("PMD.CommentSize")
public final class SecretRedactor {
  /** Marker that replaces a removed secret. */
  public static final String MARKER = "[redacted]";
  /** {@code key = value} pairs whose key names a secret. */
  private static final Pattern NAMED = Pattern.compile(
      "(?i)\\b([A-Za-z0-9_.-]*(?:api[_-]?key|secret|token|password|passwd|private[_-]?key)[A-Za-z0-9_.-]*)"
          + "(\\s*[:=]\\s*)(\"[^\"\\n]*\"|'[^'\\n]*'|[^\\s,;\"']+)");
  /** Common token shapes. */
  private static final Pattern SHAPES = Pattern.compile(
      "\\bsk-[A-Za-z0-9_-]{16,}|\\bAKIA[0-9A-Z]{16}\\b|\\bgh[pousr]_[A-Za-z0-9]{20,}|"
          + "(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{20,}");
  /** PEM private key blocks. */
  private static final Pattern PEM = Pattern.compile(
      "-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----");

  private SecretRedactor() { }

  /** @param text text that may carry secrets, may be {@code null}
   * @return the text with secrets replaced by {@link #MARKER}; empty for {@code null} */
  public static String redact(String text) {
    if (text == null) {
      return "";
    }
    String clean = PEM.matcher(text).replaceAll(MARKER);
    clean = NAMED.matcher(clean).replaceAll("$1$2" + MARKER);
    return SHAPES.matcher(clean).replaceAll(MARKER);
  }
}
