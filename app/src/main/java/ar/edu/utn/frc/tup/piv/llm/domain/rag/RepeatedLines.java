package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

// Registro 2026-11-14: el encabezado de cada página de un apunte ("Programación
// IV – Back End Material de Estudio - U4 Pág. 18") queda en un fragmento de
// cada página y sus palabras pasaban a ser las más frecuentes del material. Una
// línea que se repite en muchos fragmentos del mismo documento (sin contar los
// números, que cambian de página en página) no es contenido: el solapamiento
// entre fragmentos vecinos repite una línea en dos, nunca en cuatro.
/** Líneas que se repiten en los fragmentos de un documento, como encabezados y
 * pies de página, y el texto de un fragmento sin ellas. */
public final class RepeatedLines {

  /** Fragmentos en los que tiene que aparecer una línea, como mínimo. */
  public static final int MIN_CHUNKS = 4;

  /** Parte de los fragmentos del documento en la que tiene que aparecer. */
  public static final double MIN_SHARE = 0.2;

  /** Letras que necesita una línea para contar: un número o una viñeta no. */
  private static final int MIN_LETTERS = 3;

  /** Cada salto de línea, con o sin retorno de carro. */
  private static final Pattern LINE_BREAK = Pattern.compile("\\r?\\n");

  /** Los números, que cambian de página en página. */
  private static final Pattern DIGITS = Pattern.compile("\\p{Nd}+");

  // Revisión del PR #510: en un apunte de código, "@Override" o
  // "return result;" se repiten en cuatro fragmentos y son contenido. Un
  // encabezado o pie no lleva llaves, punto y coma, "=", corchetes, una
  // anotación ni una llamada pegada a su nombre. La "@" de un mail, que sí
  // puede ir en un pie de página, no cuenta: tiene letras antes.
  /** Símbolos que solo aparecen en una línea de código. */
  private static final Pattern CODE = Pattern.compile("[{};=\\[\\]]|(?<!\\w)@\\w|\\w\\(");

  /** Espacios consecutivos. */
  private static final Pattern SPACES = Pattern.compile("\\s+");

  private RepeatedLines() { }

  /** @param chunkTexts textos de los fragmentos de un mismo documento
   * @return las líneas repetidas, normalizadas como las compara {@link #strip} */
  public static Set<String> of(List<String> chunkTexts) {
    if (chunkTexts == null || chunkTexts.isEmpty()) {
      return Set.of();
    }
    Map<String, Integer> chunksWithLine = new HashMap<>();
    // Cada línea cuenta una sola vez por fragmento (distinct).
    for (String text : chunkTexts) {
      Arrays.stream(lines(text)).map(RepeatedLines::key).filter(key -> !key.isEmpty())
          .distinct().forEach(key -> chunksWithLine.merge(key, 1, Integer::sum));
    }
    int minimum = Math.max(MIN_CHUNKS, (int) Math.ceil(MIN_SHARE * chunkTexts.size()));
    Set<String> repeated = new HashSet<>();
    chunksWithLine.forEach((key, count) -> {
      if (count >= minimum) {
        repeated.add(key);
      }
    });
    return Set.copyOf(repeated);
  }

  /** @param text texto de un fragmento
   * @param repeated líneas repetidas de su documento ({@link #of})
   * @return el texto sin esas líneas; el mismo texto si no hay ninguna */
  public static String strip(String text, Set<String> repeated) {
    if (text == null || repeated == null || repeated.isEmpty()) {
      return text;
    }
    StringBuilder kept = new StringBuilder(text.length());
    boolean removed = false;
    for (String line : lines(text)) {
      if (repeated.contains(key(line))) {
        removed = true;
      } else {
        if (!kept.isEmpty()) {
          kept.append('\n');
        }
        kept.append(line);
      }
    }
    return removed ? kept.toString() : text;
  }

  private static String[] lines(String text) {
    return text == null ? new String[0] : LINE_BREAK.split(text, -1);
  }

  // Sin números, en minúsculas y con los espacios colapsados; vacía si la línea
  // tiene menos de tres letras o es código.
  private static String key(String line) {
    String composed = Normalizer.normalize(line, Normalizer.Form.NFC);
    if (CODE.matcher(composed).find()) {
      return "";
    }
    String withoutDigits = DIGITS.matcher(composed).replaceAll("");
    String key = SPACES.matcher(withoutDigits).replaceAll(" ").strip().toLowerCase(Locale.ROOT);
    long letters = key.codePoints().filter(Character::isLetter).count();
    return letters < MIN_LETTERS ? "" : key;
  }
}
