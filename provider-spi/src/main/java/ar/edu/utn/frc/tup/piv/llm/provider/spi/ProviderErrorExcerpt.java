package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.util.regex.Pattern;

/** Builds the only provider error text that may leave an adapter: a short,
 * single-line excerpt with URLs, e-mails, account identifiers and key-like
 * tokens redacted. Adapters decide which body fields go in; this class only
 * guarantees the excerpt is bounded and carries no obvious secrets. It never
 * receives prompts: callers pass provider error fields, not request content. */
public final class ProviderErrorExcerpt {
  /** Upper bound of a kept excerpt, in characters. */
  public static final int MAX_LENGTH = 300;
  /** Replacement for every redacted fragment. */
  private static final String REDACTED = "[redacted]";
  /** URLs, which may carry account or billing identifiers. */
  private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?|wss?)://\\S+");
  /** E-mail addresses. */
  private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+");
  /** Account, organization, project and user identifiers (e.g. {@code
   * org_01h...}). */
  private static final Pattern ACCOUNT_ID =
      Pattern.compile("(?i)\\b(?:org|organization|proj|project|user|acct|account)[_-][A-Za-z0-9_-]{4,}");
  /** Key-like prefixes used by common providers (sk-, gsk_, xai-, AIza...). */
  private static final Pattern KEY_LIKE = Pattern.compile("\\b(?:sk|gsk|xai|pk|rk|key|AIza)[_-]?[A-Za-z0-9_-]{12,}");
  /** Long opaque runs (hashes, JWT segments, base64). Hyphens, slashes and
   * dots split a run, so model names survive. */
  private static final Pattern OPAQUE = Pattern.compile("[A-Za-z0-9_+=]{32,}");
  /** Control characters and line breaks. */
  private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}\\s]+");

  private ProviderErrorExcerpt() { }

  /** @param raw provider error fields chosen by the adapter, or {@code null}
   * @return sanitized single-line excerpt of at most {@link #MAX_LENGTH}
   * characters,
   *     or {@code null} when nothing is left */
  public static String sanitize(String raw) {
    if (raw == null) {
      return null;
    }
    String text = CONTROL.matcher(raw).replaceAll(" ");
    text = URL.matcher(text).replaceAll(REDACTED);
    text = EMAIL.matcher(text).replaceAll(REDACTED);
    text = ACCOUNT_ID.matcher(text).replaceAll(REDACTED);
    text = KEY_LIKE.matcher(text).replaceAll(REDACTED);
    text = OPAQUE.matcher(text).replaceAll(REDACTED);
    return bounded(text.strip());
  }

  /** @param excerpt excerpt already sanitized, or {@code null}
   * @return the excerpt cut to {@link #MAX_LENGTH}, or {@code null} if blank */
  static String bounded(String excerpt) {
    if (excerpt == null || excerpt.isBlank()) {
      return null;
    }
    return excerpt.length() > MAX_LENGTH ? excerpt.substring(0, MAX_LENGTH) : excerpt;
  }
}
