package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.regex.Pattern;

/** Removes credentials from text before it is sent to a provider. Only
 * literals go: quoted values and known token shapes. An expression such as
 * {@code password = input("...")} is code the student debugs and stays. */
public final class SecretRedactor {
  /** Marker that replaces a removed secret. */
  public static final String MARKER = "[redacted]";
  /** {@code key = "value"} pairs whose key names a secret, quoted value. */
  private static final Pattern NAMED_QUOTED = Pattern.compile(
      "(?i)\\b([A-Za-z0-9_.-]*(?:api[_-]?key|secret|token|password|passwd|private[_-]?key)[A-Za-z0-9_.-]*)"
          + "(\\s*[:=]\\s*)(\"[^\"\\n]*\"|'[^'\\n]*')");
  /** {@code KEY=value} with an unquoted literal value: letters and digits,
   * not followed by a call or a member access. */
  private static final Pattern NAMED_TOKEN = Pattern.compile(
      "(?i)\\b([A-Za-z0-9_.-]*(?:api[_-]?key|secret|token|password|passwd|private[_-]?key)[A-Za-z0-9_.-]*)"
          + "(\\s*[:=]\\s*)((?=[A-Za-z0-9_\\-+/=]*\\d)(?=[A-Za-z0-9_\\-+/=]*[A-Za-z])[A-Za-z0-9_\\-+/=]{4,})"
          + "(?![\\w.(\\[])");
  /** Common token shapes. */
  private static final Pattern SHAPES = Pattern.compile(
      "\\bsk-[A-Za-z0-9_-]{16,}|\\bAKIA[0-9A-Z]{16}\\b|\\bgh[pousr]_[A-Za-z0-9]{20,}|"
          + "(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{20,}");
  /** PEM private key blocks. */
  private static final Pattern PEM = Pattern.compile(
      "-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----");

  private SecretRedactor() { }

  /** @param text text that may carry secrets, may be {@code null}
   * @return the text with secret literals replaced by {@link #MARKER} */
  public static String redact(String text) {
    if (text == null) {
      return "";
    }
    String clean = PEM.matcher(text).replaceAll(MARKER);
    clean = NAMED_QUOTED.matcher(clean).replaceAll("$1$2" + MARKER);
    clean = NAMED_TOKEN.matcher(clean).replaceAll("$1$2" + MARKER);
    return SHAPES.matcher(clean).replaceAll(MARKER);
  }
}
