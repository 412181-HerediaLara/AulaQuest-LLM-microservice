package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Optional;

/** Level of AI assistance a request is served at, frozen by the caller per
 * attempt. Order of strictness: {@link #SOCRATIC_TUTOR} &lt; {@link #ASSISTED}
 * &lt; {@link #AGENT}. */
public enum Assistance {
  /** Socratic tutor: guides with questions, never hands over code. */
  SOCRATIC_TUTOR,
  /** Copilot "Ask": answers with bounded code, no tools. */
  ASSISTED,
  /** Copilot "Agent": answers and may request tools that edit files. */
  AGENT;

  /** @param wire value received on the wire (exact upper-case name)
   * @return the level, or empty when it is absent or unknown (callers fail closed) */
  public static Optional<Assistance> parse(String wire) {
    if (wire == null) {
      return Optional.empty();
    }
    for (Assistance value : values()) {
      if (value.name().equals(wire.trim())) {
        return Optional.of(value);
      }
    }
    return Optional.empty();
  }

  /** @return whether answers may carry code blocks of their own */
  public boolean allowsCodeBlocks() {
    return this != SOCRATIC_TUTOR;
  }

  /**
   * Single rule shared by the JSON and streaming output guards. AGENT
   * writes code and config in prose too (its blocks keep the line cap and
   * the expected-solution check still runs), so it is the only level that
   * does not hide code-shaped prose lines.
   *
   * @return whether prose lines that look like code are hidden
   */
  public boolean hidesCodeShapedProse() {
    return this != AGENT;
  }

  /** @return whether the level may declare and receive tool calls */
  public boolean allowsTools() {
    return this == AGENT;
  }

  /** @return the model function that serves this level: the Tutor for the socratic
   * level, the code agent for the others */
  public ModelFunction modelFunction() {
    return this == SOCRATIC_TUTOR ? ModelFunction.TUTOR : ModelFunction.CODE_AGENT;
  }
}
