package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Convierte las líneas de un apartado en el texto que se muestra: une las
 * líneas cortadas, reconoce subtítulos y listas, y numera los pasos.
 */
final class HelpBlockRenderer {

  /** Prefijo que ya numera un párrafo. */
  private static final Pattern ALREADY_NUMBERED = Pattern.compile("^\\d+\\.\\s.*");

  /** Cierres de oración: la línea siguiente empieza un párrafo nuevo. */
  private static final String TERMINATORS = ".:;?!»”\")";

  /** Largo máximo de una línea corta que se toma por subtítulo. */
  private static final int SUBHEADING_MAX_CHARS = 60;

  /** Sangría de los ítems de una lista dentro de un paso. */
  private static final String ITEM_INDENT = "   - ";

  /** Constructor. */
  HelpBlockRenderer() {
    init();
  }

  private void init() {
    // No-op constructor for PMD compliance
  }

  /**
   * Párrafo de un apartado.
   *
   * @param text texto del párrafo
   * @param heading true si es un subtítulo y no una oración
   */
  private record Para(String text, boolean heading) {
    static Para heading(String text) {
      return new Para(text, true);
    }

    static Para sentence(String text) {
      return new Para(text, false);
    }
  }

  /**
   * Arma el texto de un apartado.
   *
   * @param type apartado
   * @param lines líneas del apartado tal como salieron del PDF
   * @return texto listo para guardar
   */
  String render(HelpBlockType type, List<String> lines) {
    List<Para> paragraphs = paragraphs(lines);
    if (type != HelpBlockType.PROCEDIMIENTO) {
      return paragraphs.stream().map(Para::text).collect(Collectors.joining("\n"));
    }
    List<String> out = new ArrayList<>();
    int step = 0;
    boolean inList = false;
    String previous = "";
    for (Para para : paragraphs) {
      if (para.heading()) {
        out.add(para.text());
        step = 0;
        inList = false;
        previous = "";
        continue;
      }
      boolean item = inList || previous.endsWith(":") && para.text().endsWith(";");
      if (item) {
        out.add(ITEM_INDENT + para.text());
      } else {
        step++;
        out.add(numbered(step, para.text()));
      }
      inList = item && para.text().endsWith(";");
      previous = para.text();
    }
    return String.join("\n", out);
  }

  // Une las líneas cortadas en párrafos. Una línea corta que abre un párrafo y
  // no termina en puntuación es un subtítulo.
  private List<Para> paragraphs(List<String> lines) {
    List<Para> result = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    for (String line : lines) {
      if (!current.isEmpty()) {
        if (endsSentence(current)) {
          result.add(Para.sentence(current.toString()));
          current.setLength(0);
        } else {
          current.append(' ');
        }
      }
      current.append(line);
      if (current.length() == line.length() && isSubheading(line)) {
        result.add(Para.heading(line));
        current.setLength(0);
      }
    }
    if (!current.isEmpty()) {
      result.add(Para.sentence(current.toString()));
    }
    return result;
  }

  private boolean endsSentence(CharSequence text) {
    return TERMINATORS.indexOf(text.charAt(text.length() - 1)) >= 0;
  }

  private boolean isSubheading(String line) {
    return line.length() <= SUBHEADING_MAX_CHARS && !endsSentence(line);
  }

  private String numbered(int step, String text) {
    return ALREADY_NUMBERED.matcher(text).matches() ? text : step + ". " + text;
  }
}
