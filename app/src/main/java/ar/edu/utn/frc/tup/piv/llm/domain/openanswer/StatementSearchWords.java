package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

// Registro 2026-11-14: con la búsqueda que acepta cualquier término, una palabra
// de la pregunta ("qué hace", "cuáles son") que el índice spanish no descarta
// alcanzaba para traer una clase de otro tema ("hace" encuentra "hacer"). Se
// sacan con las mismas palabras vacías con las que el corrector compara las
// respuestas. Revisión del PR #510: solo las del idioma del enunciado; con las
// de los tres, "for", "if" o "this" (vacías en inglés) se perdían en una
// pregunta en español sobre programación, donde son justo el término que busca.
/** Palabras del enunciado con las que se busca su material: las de contenido,
 * escritas como en el enunciado (con tildes), sin las palabras vacías del
 * corrector. */
public final class StatementSearchWords {

  /** Todo lo que no es letra ni dígito decimal separa palabras. */
  private static final Pattern SEPARATOR = Pattern.compile("[^\\p{L}\\p{Nd}]+");

  private StatementSearchWords() { }

  /** @param statement enunciado de la pregunta, posiblemente null
   * @return sus palabras de contenido separadas por un espacio; el enunciado tal
   *     cual si es null, está vacío o todas sus palabras son vacías */
  public static String of(String statement) {
    if (statement == null || statement.isBlank()) {
      return statement;
    }
    String composed = Normalizer.normalize(statement, Normalizer.Form.NFC);
    // Sin señal de idioma, el del curso por defecto (español).
    TermLanguage language =
        LanguageDetector.detect(composed).orElse(LanguageDetector.DEFAULT);
    List<String> kept = new ArrayList<>();
    for (String word : SEPARATOR.split(composed)) {
      if (!word.isEmpty() && !isStopword(word, language)) {
        kept.add(word);
      }
    }
    return kept.isEmpty() ? statement : String.join(" ", kept);
  }

  private static boolean isStopword(String word, TermLanguage language) {
    List<String> normalized = AnswerTerms.words(word);
    if (normalized.isEmpty()) {
      return true;
    }
    for (String part : normalized) {
      if (!language.isStopword(part)) {
        return false;
      }
    }
    return true;
  }
}
