package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds triple-backtick code blocks in a model answer. */
public final class FencedCode {
  /** Opening fence with an optional language tag, body, closing fence. */
  private static final Pattern BLOCK = Pattern.compile("```([A-Za-z0-9_+#.-]*)[ \\t]*\\r?\\n([\\s\\S]*?)```");

  private FencedCode() { }

  /** One fenced block.
   * @param language lower-case language tag, empty when none
   * @param body text between the fences
   * @param start index of the opening fence in the scanned text
   * @param end index right after the closing fence */
  public record Block(String language, String body, int start, int end) {
    /** @return non-blank lines of the body */
    public int lines() {
      return (int) body.lines().filter(line -> !line.isBlank()).count();
    }
  }

  /** @param text answer to scan, may be {@code null}
   * @return blocks in order of appearance */
  public static List<Block> blocks(String text) {
    List<Block> found = new ArrayList<>();
    if (text == null) {
      return found;
    }
    Matcher matcher = BLOCK.matcher(text);
    while (matcher.find()) {
      found.add(new Block(matcher.group(1).toLowerCase(Locale.ROOT), matcher.group(2),
          matcher.start(), matcher.end()));
    }
    return found;
  }
}
