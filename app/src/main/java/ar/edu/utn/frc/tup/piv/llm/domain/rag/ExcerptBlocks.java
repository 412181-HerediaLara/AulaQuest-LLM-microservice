package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Clasifica y puntúa los bloques de un chunk para elegir el extracto
 * (SDD 09, D1). */
final class ExcerptBlocks {

  /** Encabezado de fuente horneado por ingestas viejas. */
  private static final Pattern SOURCE_HEADER = Pattern.compile("^\\[Fuente:.*]$");

  /** Proporción mínima de símbolos de tabla para clasificar un bloque. */
  static final double TABLE_RATIO = 0.30;

  /** Palabras mínimas de una oración completa. */
  private static final int MIN_SENTENCE_WORDS = 8;

  /** Bonus de posición del primer bloque. */
  private static final double FIRST_BLOCK_BONUS = 0.5;

  /** Bonus de posición del segundo bloque. */
  private static final double SECOND_BLOCK_BONUS = 0.25;

  private ExcerptBlocks() { }

  /** @param content contenido original
   * @return el contenido sin una primera línea {@code [Fuente: ...]} */
  static String withoutSourceHeader(String content) {
    String[] lines = content.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
    int start = 0;
    while (start < lines.length && SOURCE_HEADER.matcher(lines[start].strip()).matches()) {
      start++;
    }
    if (start == 0) {
      return content;
    }
    StringBuilder builder = new StringBuilder(content.length());
    for (int i = start; i < lines.length; i++) {
      if (i > start) {
        builder.append('\n');
      }
      builder.append(lines[i]);
    }
    return builder.toString();
  }

  /** @param content contenido sin encabezado
   * @return los bloques clasificados */
  static List<Block> classify(String content) {
    String[] rawBlocks = content.strip().split("\\n\\s*\\n", -1);
    List<Block> blocks = new ArrayList<>();
    for (String raw : rawBlocks) {
      String normalized = raw.strip();
      if (normalized.isEmpty()) {
        continue;
      }
      if (isDiagram(normalized)) {
        blocks.add(new Block(normalized, Kind.DIAGRAM));
      } else if (tableRatio(normalized) >= TABLE_RATIO) {
        blocks.add(new Block(normalized, Kind.TABLE));
      } else {
        blocks.add(new Block(normalized, Kind.PROSE));
      }
    }
    return blocks;
  }

  private static boolean isDiagram(String block) {
    String lower = block.toLowerCase(Locale.ROOT);
    return block.contains("```") || lower.contains("mermaid");
  }

  static double tableRatio(String block) {
    int significant = 0;
    int table = 0;
    for (int i = 0; i < block.length(); i++) {
      char c = block.charAt(i);
      if (Character.isLetterOrDigit(c)) {
        significant++;
      } else if (!Character.isWhitespace(c)) {
        table++;
      }
    }
    int total = significant + table;
    return total == 0 ? 0.0 : (double) table / total;
  }

  /** @param blocks bloques del chunk
   * @param queryWords palabras de la consulta
   * @return el bloque de prosa con mejor puntaje, o {@code null} */
  static Block bestProse(List<Block> blocks, List<String> queryWords) {
    Block best = null;
    double bestScore = Double.NEGATIVE_INFINITY;
    for (int i = 0; i < blocks.size(); i++) {
      Block block = blocks.get(i);
      if (block.kind() != Kind.PROSE || sentenceScore(block.raw()) <= 0) {
        continue;
      }
      double score = sentenceScore(block.raw()) + positionBonus(i) + queryDensity(block.raw(), queryWords);
      if (score > bestScore) {
        bestScore = score;
        best = block;
      }
    }
    return best;
  }

  private static double positionBonus(int index) {
    return index == 0 ? FIRST_BLOCK_BONUS : index == 1 ? SECOND_BLOCK_BONUS : 0.0;
  }

  private static double sentenceScore(String block) {
    double score = 0;
    for (String sentence : block.split("(?<=[.?!:])\\s+")) {
      if (words(sentence).size() >= MIN_SENTENCE_WORDS) {
        score += 1;
      }
    }
    return score;
  }

  private static double queryDensity(String block, List<String> queryWords) {
    if (queryWords.isEmpty()) {
      return 0;
    }
    Set<String> blockWords = Set.copyOf(words(block));
    long matches = queryWords.stream().filter(blockWords::contains).count();
    return (double) matches / queryWords.size();
  }

  static List<String> words(String text) {
    if (text == null || text.isBlank()) {
      return List.of();
    }
    List<String> words = new ArrayList<>();
    for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
      if (!word.isBlank()) {
        words.add(word);
      }
    }
    return words;
  }

  /** @param blocks bloques del chunk
   * @return el primer bloque de tabla, o {@code null} */
  static Block firstTable(List<Block> blocks) {
    return blocks.stream().filter(b -> b.kind() == Kind.TABLE).findFirst().orElse(null);
  }

  /** @param winner bloque ganador
   * @param blocks bloques del chunk
   * @param maxChars tope
   * @return el extracto, creciendo con prosa vecina */
  static String fit(Block winner, List<Block> blocks, int maxChars) {
    String text = winner.raw().strip();
    if (text.length() > maxChars) {
      return ExcerptCuts.cutSentence(text, maxChars);
    }
    int index = blocks.indexOf(winner);
    for (int i = index + 1; i < blocks.size(); i++) {
      text = grow(text, blocks.get(i), maxChars, true);
    }
    for (int i = index - 1; i >= 0; i--) {
      text = grow(text, blocks.get(i), maxChars, false);
    }
    return ExcerptCuts.cutSentence(text, maxChars);
  }

  private static String grow(String text, Block block, int maxChars, boolean after) {
    if (block.kind() != Kind.PROSE) {
      return text;
    }
    String candidate = after ? text + "\n\n" + block.raw().strip() : block.raw().strip() + "\n\n" + text;
    return candidate.length() > maxChars ? text : candidate;
  }

  /** @param raw texto del bloque
   * @param kind clasificación del bloque */
  record Block(String raw, Kind kind) { }

  /** Tipo de bloque del contenido. */
  enum Kind { PROSE, TABLE, DIAGRAM }
}
