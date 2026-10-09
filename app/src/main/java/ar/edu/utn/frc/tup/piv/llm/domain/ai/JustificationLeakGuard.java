package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Guarda de salida del evaluador (US #4993): detecta si una justificación
 * reproduce un tramo largo de un texto que no debe llegar al alumno, como un
 * criterio o un ancla de la rúbrica. Compara sin distinguir mayúsculas,
 * tildes ni espacios repetidos. Es determinística y no depende de Spring. */
public final class JustificationLeakGuard {
  /** Caracteres seguidos por defecto a partir de los cuales hay fuga. */
  public static final int DEFAULT_MIN_LEAK_CHARS = 40;
  /** Marcas diacríticas que quedan sueltas tras descomponer el texto. */
  private static final Pattern DIACRITICS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
  /** Corridas de espacios, tabulaciones y saltos de línea. */
  private static final Pattern WHITESPACE = Pattern.compile("\\s+");

  /** Caracteres seguidos coincidentes a partir de los cuales hay fuga. */
  private final int minLeakChars;

  /** @param minLeakCharsParam caracteres seguidos que cuentan como fuga
   * @throws IllegalArgumentException si el umbral no es positivo */
  public JustificationLeakGuard(int minLeakCharsParam) {
    if (minLeakCharsParam <= 0) {
      throw new IllegalArgumentException(
          "El umbral de fuga de la guarda de salida del evaluador debe ser mayor que cero"
              + " (llm.evaluation.output-guard.min-leak-chars=" + minLeakCharsParam + ")");
    }
    this.minLeakChars = minLeakCharsParam;
  }

  /** @param justification texto que escribió el modelo
   * @param sensitiveTexts textos que no deben reproducirse
   * @return {@code true} si reproduce un tramo de al menos el umbral */
  public boolean leaks(String justification, List<String> sensitiveTexts) {
    return longestOverlap(justification, sensitiveTexts) >= minLeakChars;
  }

  /** @param justification texto que escribió el modelo; puede ser {@code null}
   * @param sensitiveTexts textos que no deben reproducirse
   * @return largo del tramo común más largo, ya normalizado */
  public int longestOverlap(String justification, List<String> sensitiveTexts) {
    String text = normalize(justification);
    int longest = 0;
    for (String sensitive : sensitiveTexts) {
      longest = Math.max(longest, commonRun(text, normalize(sensitive)));
    }
    return longest;
  }

  // Subcadena común más larga, con dos filas de la tabla dinámica que se alternan.
  private static int commonRun(String left, String right) {
    int[] previous = new int[right.length() + 1];
    int[] current = new int[right.length() + 1];
    int longest = 0;
    for (int i = 1; i <= left.length(); i++) {
      for (int j = 1; j <= right.length(); j++) {
        current[j] = left.charAt(i - 1) == right.charAt(j - 1) ? previous[j - 1] + 1 : 0;
        longest = Math.max(longest, current[j]);
      }
      int[] reused = previous;
      previous = current;
      current = reused;
    }
    return longest;
  }

  private static String normalize(String text) {
    if (text == null) {
      return "";
    }
    String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
    String plain = DIACRITICS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
    return WHITESPACE.matcher(plain).replaceAll(" ").strip();
  }
}
