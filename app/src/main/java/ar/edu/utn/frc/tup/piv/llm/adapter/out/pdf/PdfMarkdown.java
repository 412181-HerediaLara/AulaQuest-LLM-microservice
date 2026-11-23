package ar.edu.utn.frc.tup.piv.llm.adapter.out.pdf;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** El subconjunto de Markdown que maqueta el PDF de un resumen (SDD 22, D8): subtítulos, párrafos,
 * listas, bloques de código cortos y, dentro del texto, negrita, cursiva y código. Una tabla se
 * maqueta como líneas de texto; lo demás que no entra en el subconjunto queda como texto plano. */
final class PdfMarkdown {
  /** Subtítulo. */
  private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.+)$");
  /** Viñeta. */
  private static final Pattern BULLET = Pattern.compile("^[-*+]\\s+(.+)$");
  /** Ítem numerado. */
  private static final Pattern NUMBERED = Pattern.compile("^(\\d{1,3})[.)]\\s+(.+)$");
  /** Negrita, cursiva o código dentro del texto. */
  private static final Pattern INLINE = Pattern.compile("\\*\\*(.+?)\\*\\*|__(.+?)__|`([^`]+)`|\\*(.+?)\\*|_(.+?)_");

  /** Grupo del código en {@link #INLINE}. */
  private static final int CODE_GROUP = 3;
  /** Grupo de la cursiva con asteriscos. */
  private static final int STAR_ITALIC_GROUP = 4;
  /** Grupo de la cursiva con guiones bajos. */
  private static final int UNDERSCORE_ITALIC_GROUP = 5;

  private PdfMarkdown() { }

  /** Cómo se ve un tramo de texto. */
  enum Style {
    /** Texto común. */
    PLAIN,
    /** Negrita. */
    BOLD,
    /** Cursiva. */
    ITALIC,
    /** Código. */
    CODE
  }

  /** Tipo de bloque. */
  enum Kind {
    /** Subtítulo de sección (### en el cuerpo). */
    HEADING,
    /** Párrafo. */
    PARAGRAPH,
    /** Ítem de una lista. */
    ITEM,
    /** Línea de código. */
    CODE
  }

  /** @param text texto
   * @param style cómo se ve */
  record Run(String text, Style style) { }

  /** @param kind tipo de bloque
   * @param marker viñeta o número de un ítem, o vacío
   * @param runs texto con su estilo */
  record Block(Kind kind, String marker, List<Run> runs) { }

  /** @param markdown cuerpo de una sección
   * @return sus bloques, en orden */
  static List<Block> blocks(String markdown) {
    List<Block> blocks = new ArrayList<>();
    StringBuilder paragraph = new StringBuilder();
    boolean code = false;
    for (String raw : markdown.lines().toList()) {
      String line = raw.strip();
      if (line.startsWith("```")) {
        flush(paragraph, blocks);
        code = !code;
        continue;
      }
      if (code) {
        blocks.add(new Block(Kind.CODE, "", List.of(new Run(raw.replace("\t", "  "), Style.CODE))));
        continue;
      }
      if (line.isEmpty() || line.matches("^[-*_]{3,}$")) {
        flush(paragraph, blocks);
        continue;
      }
      Matcher heading = HEADING.matcher(line);
      Matcher bullet = BULLET.matcher(line);
      Matcher numbered = NUMBERED.matcher(line);
      if (heading.matches()) {
        flush(paragraph, blocks);
        blocks.add(new Block(Kind.HEADING, "", List.of(new Run(strip(heading.group(2)), Style.BOLD))));
      } else if (bullet.matches()) {
        flush(paragraph, blocks);
        blocks.add(new Block(Kind.ITEM, "•", runs(bullet.group(1))));
      } else if (numbered.matches()) {
        flush(paragraph, blocks);
        blocks.add(new Block(Kind.ITEM, numbered.group(1) + ".", runs(numbered.group(2))));
      } else if (line.startsWith("|")) {
        flush(paragraph, blocks);
        if (!line.matches("^[|\\s:-]+$")) {
          blocks.add(new Block(Kind.PARAGRAPH, "", runs(String.join(" · ", cells(line)))));
        }
      } else {
        paragraph.append(paragraph.isEmpty() ? "" : " ").append(line.replaceFirst("^>\\s*", ""));
      }
    }
    flush(paragraph, blocks);
    return List.copyOf(blocks);
  }

  /** @param text línea de texto con Markdown en línea
   * @return sus tramos con estilo */
  static List<Run> runs(String text) {
    List<Run> runs = new ArrayList<>();
    Matcher matcher = INLINE.matcher(text);
    int last = 0;
    while (matcher.find()) {
      if (matcher.start() > last) {
        runs.add(new Run(text.substring(last, matcher.start()), Style.PLAIN));
      }
      if (matcher.group(1) != null || matcher.group(2) != null) {
        runs.add(new Run(matcher.group(1) != null ? matcher.group(1) : matcher.group(2), Style.BOLD));
      } else if (matcher.group(CODE_GROUP) != null) {
        runs.add(new Run(matcher.group(CODE_GROUP), Style.CODE));
      } else {
        runs.add(new Run(matcher.group(STAR_ITALIC_GROUP) != null ? matcher.group(STAR_ITALIC_GROUP)
            : matcher.group(UNDERSCORE_ITALIC_GROUP), Style.ITALIC));
      }
      last = matcher.end();
    }
    if (last < text.length()) {
      runs.add(new Run(text.substring(last), Style.PLAIN));
    }
    return List.copyOf(runs);
  }

  private static void flush(StringBuilder paragraph, List<Block> blocks) {
    if (!paragraph.isEmpty()) {
      blocks.add(new Block(Kind.PARAGRAPH, "", runs(paragraph.toString())));
      paragraph.setLength(0);
    }
  }

  private static String strip(String text) {
    return text.replaceAll("[*_`]", "").strip();
  }

  private static List<String> cells(String line) {
    List<String> cells = new ArrayList<>();
    for (String cell : line.split("\\|")) {
      if (!cell.isBlank()) {
        cells.add(cell.strip());
      }
    }
    return cells;
  }
}
