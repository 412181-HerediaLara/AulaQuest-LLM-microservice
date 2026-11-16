package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt;

/** Topes del prompt de cada turno del copiloto (copiloto-prompt-v1.md §2).
 * @param maxDraftChars largo máximo del bundle parcial serializado; si se pasa, se corta con una marca
 * @param historyTurns cantidad de turnos previos que entran en {@code <historial>}
 * @param maxTurnChars largo máximo del texto de cada turno del historial */
public record CopilotPromptLimits(int maxDraftChars, int historyTurns, int maxTurnChars) {

  /** Valores por defecto: 12000 caracteres de borrador, 12 turnos de historial, 1000 caracteres por turno. */
  public static final CopilotPromptLimits DEFAULT = new CopilotPromptLimits(12000, 12, 1000);

  /** Valida que los topes sean positivos. */
  public CopilotPromptLimits {
    if (maxDraftChars <= 0 || historyTurns <= 0 || maxTurnChars <= 0) {
      throw new IllegalArgumentException("los topes del prompt del copiloto tienen que ser positivos");
    }
  }
}
