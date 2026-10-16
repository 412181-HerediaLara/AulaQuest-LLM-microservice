package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Locale;

/** Modalidad de indexado del material (LLM-EP09-H10, tarea T3). Selecciona qué
 * artefacto de recuperación produce la ingesta, por configuración externa
 * (ADR-025 decisión #4): vectores (CON IA), índice léxico (SIN IA) o ambos. */
public enum RagIndexMode {
  /** Solo vectores: no se escribe el índice léxico (uso acotado a pruebas). */
  VECTORS,
  /** Solo léxico: no se invoca al proveedor de embeddings. */
  LEXICAL,
  /** Vectores y léxico, el modo por defecto. */
  BOTH;

  /** @return {@code true} si la modalidad genera y persiste embeddings. */
  public boolean indexesVectors() {
    return this != LEXICAL;
  }

  /** @return {@code true} si la modalidad mantiene el índice léxico. */
  public boolean indexesLexical() {
    return this != VECTORS;
  }

  /** Interpreta el valor de configuración sin distinguir mayúsculas.
   * @param value valor crudo de configuración ({@code vectors}, {@code lexical}
   *     o {@code both}); {@code null} o vacío cae en {@link #BOTH}
   * @return la modalidad correspondiente */
  public static RagIndexMode from(String value) {
    if (value == null || value.isBlank()) {
      return BOTH;
    }
    return switch (value.trim().toLowerCase(Locale.ROOT)) {
      case "vectors", "vector", "con-ia", "con_ia" -> VECTORS;
      case "lexical", "sin-ia", "sin_ia", "fts" -> LEXICAL;
      case "both", "ambos" -> BOTH;
      default -> throw new IllegalArgumentException("Modalidad de indexado desconocida: " + value);
    };
  }
}
