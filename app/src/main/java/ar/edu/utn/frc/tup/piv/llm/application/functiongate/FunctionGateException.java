package ar.edu.utn.frc.tup.piv.llm.application.functiongate;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.Map;

/** Function policy rejection. */
public final class FunctionGateException extends CodedException {
  private static final long serialVersionUID = 1L;

  /** Identifier of the rejected function. */
  private final String functionName;

  private FunctionGateException(String code, String functionParam, String mode, String detail) {
    super(code, detail, Map.of("function", functionParam, "mode", mode));
    this.functionName = functionParam;
  }

  // Nombre de la función para el texto que lee una persona.
  private static String label(String function) {
    return switch (function) {
      case "tutor" -> "tutor socrático";
      case "code_agent" -> "agente de código";
      default -> function;
    };
  }

  /**
   * Builds the rejection for a function switched off.
   *
   * @param function function identifier
   * @return disabled rejection
   */
  public static FunctionGateException disabled(String function) {
    return new FunctionGateException(CatalogCodes.LLM_FUNCTION_DISABLED, function, "OFF",
        "La función «" + label(function) + "» está desactivada en esta organización, así que el asistente no"
            + " responde ni con tu key ni con la de la plataforma. Un administrador tiene que activarla.");
  }

  /**
   * Builds the rejection for a function that only accepts teacher keys.
   *
   * @param function function identifier
   * @return teacher key rejection
   */
  public static FunctionGateException teacherKeyOnly(String function) {
    return new FunctionGateException(CatalogCodes.LLM_FUNCTION_TEACHER_KEY_ONLY, function, "TEACHER_KEY_ONLY",
        "La función «" + label(function) + "» está configurada para usar solo keys de docentes y en este"
            + " curso ningún docente activó la suya, así que no está disponible (tu key propia tampoco aplica)."
            + " El docente puede activar su key o un administrador cambiar el modo de la función.");
  }

  /**
   * Builds the rejection for a missing moderator.
   *
   * @param function function identifier
   * @return moderator rejection
   */
  public static FunctionGateException moderatorUnavailable(String function) {
    return new FunctionGateException(CatalogCodes.LLM_FUNCTION_MODERATOR_UNAVAILABLE, function, "MODERATOR",
        "La función «" + label(function) + "» necesita el moderador de la organización y no está disponible."
            + " Un administrador tiene que activarlo y asignarle un modelo.");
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
