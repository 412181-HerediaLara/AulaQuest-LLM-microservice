package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context;

// Topes del contexto que recibe el copiloto en cada turno (diseño K1 §7).
/**
 * @param maxTotalChars tope total de materiales, en caracteres
 * @param maxFragmentChars tope por fragmento de material o skill
 * @param topK fragmentos máximos que se piden al RAG
 * @param maxStatementChars tope del enunciado (límite de context en el bundle v2)
 */
public record CopilotContextLimits(int maxTotalChars, int maxFragmentChars, int topK, int maxStatementChars) {

  /** Valores por defecto: 6000, 1200, 5 y 4000 (ver los campos). */
  public static final CopilotContextLimits DEFAULT = new CopilotContextLimits(6000, 1200, 5, 4000);

  /** Valida que los topes sean positivos. */
  public CopilotContextLimits {
    if (maxTotalChars <= 0 || maxFragmentChars <= 0 || topK <= 0 || maxStatementChars <= 0) {
      throw new IllegalArgumentException("los topes del contexto tienen que ser positivos");
    }
  }
}
