package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** Rung of the socratic hint ladder (N2). Rung 1 is today's behaviour. */
public final class HintStep {
  /** First rung: an idea, the pre-ladder behaviour. */
  public static final int IDEA = 1;
  /** Second rung: a strategy. */
  public static final int STRATEGY = 2;
  /** Third rung: pseudocode. */
  public static final int PSEUDOCODE = 3;
  /** Fourth rung: a skeleton with gaps. */
  public static final int SKELETON = 4;

  private HintStep() { }

  /** @param requested rung requested by the caller, or {@code null}
   * @return the rung to apply; absent means {@link #IDEA} */
  public static int orDefault(Integer requested) {
    return requested == null ? IDEA : requested;
  }

  /** @param value rung to check
   * @return whether it is one of the four rungs */
  public static boolean isValid(int value) {
    return value >= IDEA && value <= SKELETON;
  }
}
