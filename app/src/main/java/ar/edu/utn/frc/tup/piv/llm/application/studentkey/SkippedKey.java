package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

/** Public reason a provider was skipped, never containing a secret. */
public record SkippedKey(String provider, String reason) { }
