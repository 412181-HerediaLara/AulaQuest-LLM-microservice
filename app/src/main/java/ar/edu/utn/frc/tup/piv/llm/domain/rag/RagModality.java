package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Locale;

/** Modalidad de recuperación del chat RAG (LLM-EP09-H10, tarea T9): CON IA
 * (embeddings + generación) o SIN IA (léxico/determinístico, sin invocar al
 * proveedor). La modalidad usada es **interna** (configuración, métricas y
 * auditoría); nunca aparece en el contrato de respuesta. */
public enum RagModality {
  /** Recuperación densa por embeddings + síntesis con el modelo. */
  CON_IA,
  /** Recuperación léxica determinística + síntesis extractiva (0 tokens). */
  SIN_IA;

  /** Interpreta el valor de configuración sin distinguir mayúsculas.
   * @param value valor crudo ({@code con-ia} o {@code sin-ia}); {@code null} o
   *     vacío cae en {@link #CON_IA}
   * @return la modalidad correspondiente */
  public static RagModality from(String value) {
    if (value == null || value.isBlank()) {
      return CON_IA;
    }
    return switch (value.trim().toLowerCase(Locale.ROOT)) {
      case "con-ia", "con_ia", "conia", "ai", "vectors", "vector" -> CON_IA;
      case "sin-ia", "sin_ia", "sinia", "lexical", "lexico", "fts" -> SIN_IA;
      default -> throw new IllegalArgumentException("Modalidad de RAG desconocida: " + value);
    };
  }
}
