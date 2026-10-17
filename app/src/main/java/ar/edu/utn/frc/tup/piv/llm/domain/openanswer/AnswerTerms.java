package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Lleva un texto a la forma en que se comparan los términos: minúsculas, sin
 * tildes ni puntuación, partido en palabras. Distingue las palabras de
 * contenido de las palabras vacías ("el", "de", "que"…).
 */
public final class AnswerTerms {

  /** Largo mínimo de una palabra de contenido: menos no distingue nada. */
  public static final int MIN_TERM_LENGTH = 3;

  /** Marcas de acento que quedan sueltas tras descomponer el texto. */
  private static final Pattern ACCENT_MARKS = Pattern.compile("\\p{M}+");

  /** Todo lo que no es letra ni dígito separa palabras. */
  private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");

  /** Palabras vacías del español, ya normalizadas (sin tildes). */
  private static final Set<String> STOPWORDS = Set.of(
      "a", "al", "algo", "ante", "antes", "asi", "aun", "bajo", "cada", "como", "con", "contra",
      "cual", "cuales", "cuando", "de", "del", "desde", "donde", "durante", "e", "el", "ella",
      "ellas", "ellos", "en", "entre", "era", "es", "esa", "esas", "ese", "eso", "esos", "esta",
      "estan", "estas", "este", "esto", "estos", "fue", "ha", "hace", "hacia", "han", "hasta",
      "hay", "la", "las", "le", "les", "lo", "los", "mas", "me", "mi", "muy", "ni", "no", "nos",
      "o", "otra", "otro", "para", "pero", "por", "porque", "puede", "que", "se", "segun", "ser",
      "si", "sin", "sobre", "son", "su", "sus", "tambien", "tan", "te", "tiene", "toda", "todo",
      "todos", "tras", "u", "un", "una", "unas", "uno", "unos", "y", "ya");

  private AnswerTerms() { }

  /**
   * Parte el texto en palabras normalizadas, en orden y con repeticiones.
   *
   * @param text texto original, posiblemente null
   * @return las palabras normalizadas; vacío si no hay texto
   */
  public static List<String> words(String text) {
    if (text == null || text.isBlank()) {
      return List.of();
    }
    String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
    String plain = ACCENT_MARKS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
    List<String> words = new ArrayList<>();
    for (String word : SEPARATORS.split(plain)) {
      if (!word.isEmpty()) {
        words.add(word);
      }
    }
    return words;
  }

  /**
   * Palabras de contenido del texto, en orden y con repeticiones.
   *
   * @param text texto original, posiblemente null
   * @return las palabras que no son vacías y llegan al largo mínimo
   */
  public static List<String> contentWords(String text) {
    return words(text).stream().filter(AnswerTerms::isContentWord).toList();
  }

  /**
   * Indica si una palabra ya normalizada es vacía.
   *
   * @param word palabra normalizada
   * @return {@code true} si es una palabra vacía del español
   */
  public static boolean isStopword(String word) {
    return STOPWORDS.contains(word);
  }

  private static boolean isContentWord(String word) {
    return word.length() >= MIN_TERM_LENGTH && !isStopword(word);
  }
}
