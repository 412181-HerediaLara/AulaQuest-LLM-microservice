package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Detecta si una respuesta del modelo reproduce textualmente reglas del
 * prompt de sistema (LLM-EP09-H04, #3959): el material o la pregunta pueden
 * pedirle que lo revele, y esa respuesta nunca debe llegar al alumno. Compara
 * frases largas del prompt (sin tildes, mayúsculas ni espacios repetidos)
 * contra la respuesta: atrapa la copia literal, no una paráfrasis. */
public final class PromptLeakCheck {
  /** Largo mínimo de una frase del prompt para considerarla distintiva. */
  static final int MIN_SENTENCE_LENGTH = 40;

  /** Marcas de lista al inicio de una línea ("1.", "-", "4)"). */
  private static final Pattern LIST_MARKER = Pattern.compile("^\\s*(?:\\d+[.)]|[-*•])\\s*");

  /** Separador de frases dentro de una línea. */
  private static final Pattern SENTENCE_END = Pattern.compile("[.:;]\\s+");

  /** Diacríticos tras normalizar a NFD. */
  private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");

  /** Espacios repetidos. */
  private static final Pattern SPACES = Pattern.compile("\\s+");

  private PromptLeakCheck() { }

  /** @param answer respuesta del modelo
   * @param systemPrompt prompt de sistema efectivamente enviado
   * @return {@code true} si la respuesta contiene alguna frase distintiva del prompt */
  public static boolean leaks(String answer, String systemPrompt) {
    if (answer == null || answer.isBlank() || systemPrompt == null || systemPrompt.isBlank()) {
      return false;
    }
    String normalizedAnswer = normalize(answer);
    return sentences(systemPrompt).stream().anyMatch(normalizedAnswer::contains);
  }

  private static List<String> sentences(String systemPrompt) {
    return Arrays.stream(systemPrompt.split("\\R"))
        .map(line -> LIST_MARKER.matcher(line).replaceFirst(""))
        .flatMap(SENTENCE_END::splitAsStream)
        .map(PromptLeakCheck::normalize)
        .filter(sentence -> sentence.length() >= MIN_SENTENCE_LENGTH)
        .toList();
  }

  private static String normalize(String text) {
    String withoutAccents =
        DIACRITICS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("");
    return SPACES.matcher(withoutAccents.toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
  }
}
