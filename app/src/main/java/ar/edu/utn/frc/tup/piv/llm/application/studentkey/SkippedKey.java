package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

/**
 * Public reason a provider was skipped, never containing a secret.
 *
 * @param provider public provider name
 * @param reason public reason it was skipped
 */
public record SkippedKey(String provider, String reason) {
}
