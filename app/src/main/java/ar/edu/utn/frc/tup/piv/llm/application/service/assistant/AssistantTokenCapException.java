package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** The attempt has exhausted the token cap for an assistance level. */
public final class AssistantTokenCapException extends CodedException {
  private static final long serialVersionUID = 1L;

  /** Tokens already consumed. */
  private final long usedCount;
  /** Token cap of the level. */
  private final long capCount;
  /** Assistance level that reached the cap. */
  private final String assistanceLevel;

  /**
   * Creates the rejection.
   *
   * @param used consumed tokens
   * @param cap token cap
   * @param level assistance level
   */
  public AssistantTokenCapException(long used, long cap, String level) {
    super(CatalogCodes.LLM_ASSISTANT_TOKEN_CAP_REACHED, "Se alcanzó el límite de tokens del desafío.");
    this.usedCount = used;
    this.capCount = cap;
    this.assistanceLevel = level;
  }

  /**
   * Returns the consumed tokens.
   *
   * @return consumed tokens
   */
  public long usedTokens() {
    return usedCount;
  }

  /**
   * Returns the token cap.
   *
   * @return cap
   */
  public long capTokens() {
    return capCount;
  }

  /**
   * Returns the assistance level.
   *
   * @return assistance level
   */
  public String assistance() {
    return assistanceLevel;
  }
}
