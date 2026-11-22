package ar.edu.utn.frc.tup.piv.llm.domain.teacherrules;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Checks proposed and teacher-edited criteria before persistence. The copilot
 * is asked for abstract criteria without code, exercise values or quotations.
 * This guard limits length, rejects code-shaped text and compares six-word
 * passages with the case transcript. When the expected solution is available,
 * the caller also applies the existing output anti-leak guard. A teacher's
 * approval is the final barrier: this check cannot prove semantic abstraction.
 */
public final class RuleTextGuard {
  /** Maximum length of a criterion. */
  private static final int MAX_LENGTH = 300;
  /** Minimum consecutive words checked against each source turn. */
  private static final int MIN_SHARED_WORDS = 6;
  /** Syntax and keywords that suggest executable code. */
  private static final Pattern CODE = Pattern.compile(
      "(?i)([`{};]|\\b(?:class|interface|public|private|return|import|function|def|const|var)\\b)");

  private RuleTextGuard() { }

  /**
   * @param criterion proposed or edited abstract criterion
   * @param sourceTexts turns from the original case
   * @return true when the text fails the deterministic check
   */
  public static boolean rejects(String criterion, List<String> sourceTexts) {
    if (criterion == null || sourceTexts == null) {
      throw new IllegalArgumentException("Rule and source material are required");
    }
    if (criterion.isBlank() || criterion.length() > MAX_LENGTH || CODE.matcher(criterion).find()
        || sourceTexts.isEmpty() || sourceTexts.stream().noneMatch(text -> text != null && !text.isBlank())) {
      return true;
    }
    List<String> words = words(criterion);
    for (String sensitive : sourceTexts) {
      if (sensitive == null || sensitive.isBlank()) {
        continue;
      }
      List<String> source = words(sensitive);
      for (int start = 0; start + MIN_SHARED_WORDS <= source.size(); start++) {
        if (contains(words, source.subList(start, start + MIN_SHARED_WORDS))) {
          return true;
        }
      }
    }
    return false;
  }

  private static boolean contains(List<String> text, List<String> excerpt) {
    for (int start = 0; start + excerpt.size() <= text.size(); start++) {
      if (text.subList(start, start + excerpt.size()).equals(excerpt)) {
        return true;
      }
    }
    return false;
  }

  private static List<String> words(String text) {
    String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    return Arrays.stream(normalized.split("[^\\p{L}\\p{N}]+"))
        .filter(word -> !word.isEmpty()).toList();
  }
}
