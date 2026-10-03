package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.detector;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.TextNormalizerPort;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Pipeline de normalización de texto y neutralización de evasiones (T1): -
 * Normalización Unicode NFKD y eliminación de tildes/signos diacríticos
 * (\p{M}). - Lowercase canónico. - Sustitución de leet speak ('0'->'o',
 * '3'->'e', '1'/'!'/'|'->'i', '4'/'@'->'a', '5'/'$'->'s', '7'->'t') y
 * homoglifos cirílicos comunes. - Colapso de caracteres repetidos (ej.
 * 'holaaaa' -> 'hola'). - Unión de letras separadas por puntuación. */
@Component
// EP-08 H03-08: fuera de todo POST /decisions; se borra en H03-09.
@Deprecated(since = "EP-08")
public class TextNormalizationPipeline implements TextNormalizerPort {

  /** Patrones de normalización aplicados por esta instancia. */
  private final Patterns patterns;

  /** Reconoce marcas diacríticas (tildes) tras la descomposición Unicode. */
  private static final Pattern DIACRITICS_PATTERN = Pattern.compile("\\p{M}+");
  /** Reconoce 3 o más repeticiones consecutivas de una misma letra. */
  private static final Pattern REPEATING_CHARS_PATTERN = Pattern.compile("([a-z])\\1{2,}");
  /** Reconoce repeticiones de vocales que no suelen duplicarse en español (a, i,
   * u). */
  private static final Pattern REPEATING_VOWELS_PATTERN = Pattern.compile("([aiu])\\1+");
  /** Reconoce letras individuales unidas por signos de puntuación (ej.
   * 'p-e-l-o'). */
  private static final Pattern PUNCT_SEPARATED_LETTERS =
      Pattern.compile("\\b([a-z0-9](?:[.\\-_*~/\\\\#|]+[a-z0-9])+)\\b");
  /** Reconoce 4 o más letras individuales separadas por espacios (ej. 'p e l o t
   * u d o'). */
  private static final Pattern SPACE_SEPARATED_LETTERS =
      Pattern.compile("(?:^|(?<=\\s))([a-z0-9](?:\\s+[a-z0-9]){3,})(?=\\s|$)");
  /** Signos de puntuación usados como separador a eliminar al unir letras. */
  private static final Pattern PUNCT_STRIP = Pattern.compile("[.\\-_*~/\\\\#|]+");
  /** Secuencias de espacios usadas como separador a eliminar al unir letras. */
  private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");

  /** Crea el pipeline con los patrones de normalización predeterminados. */
  public TextNormalizationPipeline() {
    this.patterns = Patterns.defaults();
  }

  private record Patterns(
      Pattern diacritics,
      Pattern repeatingChars,
      Pattern repeatingVowels,
      Pattern punctSeparatedLetters,
      Pattern spaceSeparatedLetters,
      Pattern punctStrip,
      Pattern multiSpace) {
    private static Patterns defaults() {
      return new Patterns(
          DIACRITICS_PATTERN,
          REPEATING_CHARS_PATTERN,
          REPEATING_VOWELS_PATTERN,
          PUNCT_SEPARATED_LETTERS,
          SPACE_SEPARATED_LETTERS,
          PUNCT_STRIP,
          MULTI_SPACE);
    }
  }

  /** Aplica normalización Unicode, minúsculas, leet speak/homoglifos, colapso
   * repeticiones y unión de separadores, en ese orden. No pensado para
   * extensión: subclases deben preservar el orden de las fases (cada una asume
   * el resultado normalizado de la anterior).
   * @param text texto a normalizar
   * @return el texto normalizado, o "" si {@code text} es nulo o en blanco */
  @Override
  public String normalize(String text) {
    if (text == null || text.isBlank()) {
      return "";
    }

    // 1. Normalización Unicode NFKD y eliminación de marcas diacríticas
    String decomposed = Normalizer.normalize(text, Normalizer.Form.NFKD);
    String withoutDiacritics = patterns.diacritics().matcher(decomposed).replaceAll("");

    // 2. Minúsculas estándar
    String lower = withoutDiacritics.toLowerCase(Locale.ROOT);

    // 3. Transformación de leet speak y homoglifos
    String leetTransformed = transformLeetAndHomoglyphs(lower);

    // 4. Colapso de caracteres repetidos (ej. holaaaa -> hola)
    String collapsed = collapseRepeatingCharacters(leetTransformed);

    // 5. Unión de letras con separadores (ej. p-e-l-o -> pelo,
    // p.e.l.o.t.u.d.o -> pelotudo)
    return collapseSeparators(collapsed);
  }

  private String transformLeetAndHomoglyphs(String input) {
    StringBuilder sb = new StringBuilder(input.length());
    for (int i = 0; i < input.length(); i++) {
      char c = input.charAt(i);
      sb.append(mapChar(c));
    }
    return sb.toString();
  }

  private char mapChar(char c) {
    return switch (c) {
      case '0' -> 'o';
      case '1', '!', '|' -> 'i';
      case '3' -> 'e';
      case '4', '@' -> 'a';
      case '5', '$' -> 's';
      case '7' -> 't';
      // Homoglifos cirílicos comunes
      case '\u0430' -> 'a'; // а
      case '\u0435' -> 'e'; // е
      case '\u043E' -> 'o'; // о
      case '\u0440' -> 'p'; // р
      case '\u0441' -> 'c'; // с
      case '\u0443' -> 'y'; // у
      case '\u0445' -> 'x'; // х
      case '\u0456' -> 'i'; // і
      default -> c;
    };
  }

  private String collapseRepeatingCharacters(String input) {
    // Reducir cualquier carácter que repita 3+ veces a 1 (ej. 'holaaaa' ->
    // 'hola')
    String res = patterns.repeatingChars().matcher(input).replaceAll("$1");
    // Reducir vocales que no suelen duplicarse en español (a, i, u)
    return patterns.repeatingVowels().matcher(res).replaceAll("$1");
  }

  private String collapseSeparators(String input) {
    // Unir secuencias de caracteres separados por puntuación (ej. 'p-e-l-o'
    // -> 'pelo')
    Matcher punctMatcher = patterns.punctSeparatedLetters().matcher(input);
    StringBuilder sb = new StringBuilder();
    while (punctMatcher.find()) {
      String matched = punctMatcher.group(0);
      String joined = patterns.punctStrip().matcher(matched).replaceAll("");
      punctMatcher.appendReplacement(sb, Matcher.quoteReplacement(joined));
    }
    punctMatcher.appendTail(sb);
    String intermediate = sb.toString();

    // Unir secuencias de 4+ caracteres individuales separados por espacios
    // (ej. 'p e l o t u d o' -> 'pelotudo')
    Matcher spaceMatcher = patterns.spaceSeparatedLetters().matcher(intermediate);
    StringBuilder sbSpace = new StringBuilder();
    while (spaceMatcher.find()) {
      String matched = spaceMatcher.group(1);
      String joined = patterns.multiSpace().matcher(matched).replaceAll("");
      spaceMatcher.appendReplacement(sbSpace, Matcher.quoteReplacement(joined));
    }
    spaceMatcher.appendTail(sbSpace);

    return sbSpace.toString();
  }
}
