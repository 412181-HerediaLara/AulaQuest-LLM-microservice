package ar.edu.utn.frc.tup.piv.llm.domain;

/** Anonimización de PII (emails, UUIDs, teléfonos) en transcripts antes de
 * usarlos fuera del contexto original. */
public final class TranscriptSanitizer {
  private TranscriptSanitizer() { }

  /** @param value texto a anonimizar
   * @return el texto con emails, IDs tipo UUID
   * @throws IllegalArgumentException si {@code value} es {@code null} */
  public static String anonymize(String value) {
    if (value == null) {
      throw new IllegalArgumentException("Transcript is required");
    }
    return value
        .replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "[REDACTED_EMAIL]")
        .replaceAll("[0-9a-fA-F]{8}-[0-9a-fA-F-]{27,}", "[REDACTED_ID]")
        .replaceAll("(?<!\\d)(?:\\+?54\\s?)?9?\\d{8,12}(?!\\d)", "[REDACTED_PHONE]");
  }
}
