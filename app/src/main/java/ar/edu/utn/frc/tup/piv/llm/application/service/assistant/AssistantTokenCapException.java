package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** The attempt has exhausted the token cap for an assistance level. */
public final class AssistantTokenCapException extends CodedException {
  private static final long serialVersionUID = 1L;
  private final long usedTokens;
  private final long capTokens;
  private final String assistance;

  /** @param used consumed tokens; @param cap token cap; @param level assistance level */
  public AssistantTokenCapException(long used, long cap, String level) {
    super(CatalogCodes.LLM_ASSISTANT_TOKEN_CAP_REACHED, "Se alcanzó el límite de tokens del desafío.");
    this.usedTokens = used;
    this.capTokens = cap;
    this.assistance = level;
  }
  /** @return consumed tokens */
  public long usedTokens() { return usedTokens; }
  /** @return cap */
  public long capTokens() { return capTokens; }
  /** @return assistance level */
  public String assistance() { return assistance; }
}
