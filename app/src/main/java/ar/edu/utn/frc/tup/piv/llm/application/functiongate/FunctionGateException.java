package ar.edu.utn.frc.tup.piv.llm.application.functiongate;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** Function policy rejection. */
public final class FunctionGateException extends CodedException {
  private static final long serialVersionUID = 1L;

  /** Identifier of the rejected function. */
  private final String functionName;

  private FunctionGateException(String code, String functionParam) {
    super(code, "La función no está disponible.");
    this.functionName = functionParam;
  }

  /**
   * Builds the rejection for a function switched off.
   *
   * @param function function identifier
   * @return disabled rejection
   */
  public static FunctionGateException disabled(String function) {
    return new FunctionGateException(CatalogCodes.LLM_FUNCTION_DISABLED, function);
  }

  /**
   * Builds the rejection for a function that only accepts teacher keys.
   *
   * @param function function identifier
   * @return teacher key rejection
   */
  public static FunctionGateException teacherKeyOnly(String function) {
    return new FunctionGateException(CatalogCodes.LLM_FUNCTION_TEACHER_KEY_ONLY, function);
  }

  /**
   * Builds the rejection for a missing moderator.
   *
   * @param function function identifier
   * @return moderator rejection
   */
  public static FunctionGateException moderatorUnavailable(String function) {
    return new FunctionGateException(CatalogCodes.LLM_FUNCTION_MODERATOR_UNAVAILABLE, function);
  }

  /**
   * Returns the rejected function.
   *
   * @return requested function
   */
  public String function() {
    return functionName;
  }
}
