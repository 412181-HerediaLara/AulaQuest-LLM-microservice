package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import java.util.UUID;

/** Gemini returns tool calls without ids. The ids made here are unique per
 * reply, so the calls of different steps of one turn never share an id. */
final class GeminiCallIds {
  /** Hex digits of the random part. */
  private static final int RANDOM_DIGITS = 12;

  private GeminiCallIds() { }

  /** @return a fresh prefix for the calls of one reply */
  static String prefix() {
    return "call_" + UUID.randomUUID().toString().replace("-", "").substring(0, RANDOM_DIGITS) + "_";
  }
}
