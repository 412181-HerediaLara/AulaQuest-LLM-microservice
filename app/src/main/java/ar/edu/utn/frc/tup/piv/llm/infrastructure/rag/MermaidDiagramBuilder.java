package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import java.util.List;

/** Genera un diagrama Mermaid determinístico y simple para representar una
 * figura detectada: un nodo por entidad clave, o una descripción de respaldo. */
final class MermaidDiagramBuilder {

  /** Capacidad inicial del builder del código Mermaid. */
  private static final int MERMAID_INITIAL_CAPACITY = 128;
  /** Cantidad máxima de nodos de entidad generados en el diagrama. */
  private static final int MAX_MERMAID_ENTITY_NODES = 6;
  /** Largo al que se trunca la descripción de un nodo en el diagrama. */
  private static final int MERMAID_DESCRIPTION_TRUNCATE_LENGTH = 70;

  private MermaidDiagramBuilder() { }

  /** @param title título de la figura
   * @param entities entidades clave detectadas
   * @param paragraphs párrafos de contexto, usados si no hay entidades
   * @return el código Mermaid del diagrama */
  static String build(String title, List<String> entities, List<String> paragraphs) {
    StringBuilder sb = new StringBuilder(MERMAID_INITIAL_CAPACITY);
    sb.append("graph TD\n  MAIN[\"📐 ").append(escapeMermaid(title)).append("\"]\n");

    if (!entities.isEmpty()) {
      int limit = Math.min(entities.size(), MAX_MERMAID_ENTITY_NODES);
      for (int i = 0; i < limit; i++) {
        sb.append(String.format("  NODE_%d[\"%s\"]%n", i, escapeMermaid(entities.get(i))))
            .append(String.format("  MAIN --> NODE_%d%n", i));
      }
    } else if (!paragraphs.isEmpty()) {
      sb.append("  DESC[\"")
          .append(escapeMermaid(truncate(paragraphs.get(0), MERMAID_DESCRIPTION_TRUNCATE_LENGTH)))
          .append("\"]\n  MAIN --> DESC\n");
    } else {
      sb.append("  DESC[\"Figura técnica del documento\"]\n  MAIN --> DESC\n");
    }
    return sb.toString().trim();
  }

  private static String escapeMermaid(String text) {
    if (text == null) {
      return "";
    }
    return text.replace("\"", "'")
        .replace("[", "(")
        .replace("]", ")")
        .replace("{", "(")
        .replace("}", ")")
        .replace("\n", " ")
        .trim();
  }

  private static String truncate(String text, int maxLen) {
    if (text == null) {
      return "";
    }
    return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
  }
}
