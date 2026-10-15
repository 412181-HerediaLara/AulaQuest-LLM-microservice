package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import java.util.EnumSet;
import java.util.Set;

/** Pure transition policy for versioned skills. */
public final class SkillStateMachine {
  private SkillStateMachine() {
  }

  /** Returns the target state or throws without changing any domain object.
   * @param current current state
   * @param target requested state
   * @return target state
   */
  public static SkillState transition(SkillState current, SkillState target) {
    if (current == null || target == null || !allowed(current).contains(target)) {
      throw new SkillInvalidTransition(current, target);
    }
    return target;
  }

  /** Checks whether a transition is supported.
   * @param current current state
   * @param target requested state
   * @return true when supported
   */
  public static boolean canTransition(SkillState current, SkillState target) {
    return current != null && target != null && allowed(current).contains(target);
  }

  /** @param state state to inspect
   * @return true when new work may use the version
   */
  public static boolean canUse(SkillState state) {
    return state == SkillState.AVAILABLE;
  }

  /** @param state state to inspect
   * @return true when new attachments may reference the version
   */
  public static boolean canAttach(SkillState state) {
    return canUse(state);
  }

  /** @param state state to inspect
   * @return true when an explicit replacement may be requested
   */
  public static boolean canReplace(SkillState state) {
    return state == SkillState.DISABLED || state == SkillState.SECURITY_FAILED;
  }

  private static Set<SkillState> allowed(SkillState state) {
    return switch (state) {
      case AVAILABLE -> EnumSet.of(
          SkillState.UNDER_REVIEW, SkillState.ARCHIVED, SkillState.SUSPENDED,
          SkillState.DISABLED, SkillState.SECURITY_FAILED);
      case UNDER_REVIEW -> EnumSet.of(
          SkillState.AVAILABLE, SkillState.SUSPENDED, SkillState.DISABLED,
          SkillState.SECURITY_FAILED);
      case SUSPENDED -> EnumSet.of(SkillState.AVAILABLE, SkillState.DISABLED,
          SkillState.SECURITY_FAILED);
      case ARCHIVED, DISABLED, SECURITY_FAILED -> EnumSet.noneOf(SkillState.class);
    };
  }

  /** Stable domain error consumed by the application exception mapper. */
  public static final class SkillInvalidTransition extends IllegalStateException {
    /** State before the rejected transition. */
    private static final long serialVersionUID = 1L;
    /** State before the rejected transition. */
    private final SkillState currentState;
    /** Requested destination state. */
    private final SkillState targetState;

    /** @param currentParam state before the rejected transition
     * @param targetParam requested destination state
     */
    public SkillInvalidTransition(SkillState currentParam, SkillState targetParam) {
      super("Invalid skill transition");
      this.currentState = currentParam;
      this.targetState = targetParam;
    }

    /** @return state before the rejected transition */
    public SkillState current() {
      return currentState;
    }

    /** @return requested destination state */
    public SkillState target() {
      return targetState;
    }
  }
}
