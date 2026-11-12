package ar.edu.utn.frc.tup.piv.llm.application.functiongate;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** Function policy rejection. */
public final class FunctionGateException extends CodedException {
  private static final long serialVersionUID = 1L;
  private final String function;

  private FunctionGateException(String code, String functionParam) {
    super(code, "La función no está disponible.");
    this.function = functionParam;
  }
  /** @param function function identifier; @return disabled rejection */
  public static FunctionGateException disabled(String function) {
    return new FunctionGateException(CatalogCodes.LLM_FUNCTION_DISABLED, function);
  }
  /** @param function function identifier; @return teacher key rejection */
  public static FunctionGateException teacherKeyOnly(String function) {
    return new FunctionGateException(CatalogCodes.LLM_FUNCTION_TEACHER_KEY_ONLY, function);
  }
  /** @param function function identifier; @return moderator rejection */
  public static FunctionGateException moderatorUnavailable(String function) {
    return new FunctionGateException(CatalogCodes.LLM_FUNCTION_MODERATOR_UNAVAILABLE, function);
  }
  /** @return requested function */
  public String function() { return function; }
}
