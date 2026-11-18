package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context;

// Topes del contexto que recibe el copiloto en cada turno (diseño K1 §7).
/**
 * @param maxTotalChars tope total de materiales, en caracteres
 * @param maxFragmentChars tope por fragmento de material o skill
 * @param topK fragmentos máximos que se piden al RAG
 * @param maxStatementChars tope del enunciado (límite de context en el bundle v2)
 * @param maxCatalogEntries tope de skills del catálogo que entran en el prompt
 * @param maxCatalogChars tope de caracteres del catálogo en el prompt
 */
public record CopilotContextLimits(int maxTotalChars, int maxFragmentChars, int topK, int maxStatementChars,
    int maxCatalogEntries, int maxCatalogChars) {

  /** Tope por defecto de las entradas del catálogo. */
  public static final int DEFAULT_CATALOG_ENTRIES = 40;
  /** Tope por defecto de los caracteres del catálogo. */
  public static final int DEFAULT_CATALOG_CHARS = 4000;

  /** Valores por defecto: 6000, 1200, 5, 4000, 40 y 4000 (ver los campos). */
  public static final CopilotContextLimits DEFAULT = new CopilotContextLimits(6000, 1200, 5, 4000);

  /** Valida que los topes sean positivos. */
  public CopilotContextLimits {
    if (maxTotalChars <= 0 || maxFragmentChars <= 0 || topK <= 0 || maxStatementChars <= 0
        || maxCatalogEntries <= 0 || maxCatalogChars <= 0) {
      throw new IllegalArgumentException("los topes del contexto tienen que ser positivos");
    }
  }

  /**
   * Topes de materiales y enunciado, con los del catálogo por defecto.
   * @param totalChars tope total de materiales
   * @param fragmentChars tope por fragmento de material o skill
   * @param topKParam fragmentos máximos del RAG
   * @param statementChars tope del enunciado
   */
  public CopilotContextLimits(int totalChars, int fragmentChars, int topKParam, int statementChars) {
    this(totalChars, fragmentChars, topKParam, statementChars, DEFAULT_CATALOG_ENTRIES, DEFAULT_CATALOG_CHARS);
  }
}
