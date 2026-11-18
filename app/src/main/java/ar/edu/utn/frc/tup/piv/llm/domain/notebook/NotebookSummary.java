package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.util.List;
import java.util.Locale;

/** Resumen del agente del cuaderno (SDD 19, F10): un título en Markdown y el
 * texto. Sabe sacar su título y armar la nota que se guarda como fuente. */
public final class NotebookSummary {
  /** Valor de {@code reply_kind} de un resumen. */
  public static final String KIND = "summary";
  /** Título cuando el resumen no trae uno. */
  public static final String DEFAULT_TITLE = "Resumen";
  /** Largo máximo del título. */
  public static final int MAX_TITLE_CHARS = 120;

  private NotebookSummary() { }

  /** Una fuente citada por el resumen.
   * @param name nombre de la fuente
   * @param page página, o 0 si no tiene */
  public record Cited(String name, int page) {
    String label() {
      return page > 0 ? name + " (p. " + page + ")" : name;
    }
  }

  /** @param content texto del resumen, puede ser {@code null}
   * @return el primer título Markdown, o la primera línea con texto */
  public static String title(String content) {
    if (content == null) {
      return DEFAULT_TITLE;
    }
    String heading = content.lines().map(String::strip).filter(line -> line.startsWith("#")).findFirst()
        .orElseGet(() -> content.lines().map(String::strip).filter(line -> !line.isEmpty()).findFirst().orElse(""));
    String clean = heading.replaceFirst("^#+\\s*", "").replace('/', '-').replace('\\', '-').strip();
    if (clean.isEmpty()) {
      return DEFAULT_TITLE;
    }
    return clean.length() > MAX_TITLE_CHARS ? clean.substring(0, MAX_TITLE_CHARS).strip() : clean;
  }

  /** @param content texto del resumen
   * @param cited fuentes que cita, en orden
   * @return el texto de la nota: el resumen y, al final, sus fuentes */
  public static String noteBody(String content, List<Cited> cited) {
    List<String> labels = cited.stream().map(Cited::label).distinct().toList();
    if (labels.isEmpty()) {
      return content.strip();
    }
    return content.strip() + "\n\n---\n" + "Fuentes: " + String.join("; ", labels);
  }

  /** @param kind valor de {@code reply_kind} de un mensaje
   * @return si el mensaje es un resumen */
  public static boolean isSummary(String kind) {
    return kind != null && KIND.equals(kind.toLowerCase(Locale.ROOT));
  }
}
