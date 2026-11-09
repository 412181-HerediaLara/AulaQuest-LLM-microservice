package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

/** Hands the prompt-cache hit of the provider call that just finished to the usage log of the same thread.
 * The gateway executor records a call on the thread that made it, right after the call returns. */
@SuppressWarnings("PMD.CommentSize")
public final class CachedTokensScope {
  /** Cached input tokens of the last successful provider call on this thread. */
  private static final ThreadLocal<Integer> LAST = new ThreadLocal<>();

  private CachedTokensScope() {
    // Utility class.
  }

  /** Forgets any previous value; called before each provider call. */
  public static void clear() {
    LAST.remove();
  }

  /** @param tokens input tokens served from the provider's prompt cache, or {@code null} when not reported */
  public static void set(Integer tokens) {
    if (tokens == null) {
      LAST.remove();
    } else {
      LAST.set(tokens);
    }
  }

  /** @return the cached tokens of the call being recorded, or {@code null}; reading it clears it */
  public static Integer take() {
    Integer value = LAST.get();
    LAST.remove();
    return value;
  }
}
