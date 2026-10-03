package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Comprueba lo que el código sí puede verificar de que una pregunta está
 * anclada a su fragmento: la respuesta de una palabra tiene que aparecer en el
 * texto fuente. Las demás respuestas las confirma el docente al revisar.
 */
public final class AnswerGrounding {

  /** Marcas de acento que quedan sueltas tras descomponer el texto. */
  private static final Pattern ACCENT_MARKS = Pattern.compile("\\p{M}+");

  /** Borde izquierdo: ninguna letra ni dígito pegado antes de la respuesta. */
  private static final String EDGE_BEFORE = "(?<![\\p{L}\\p{N}])";
  /** Borde derecho: ninguna letra ni dígito pegado después de la respuesta. */
  private static final String EDGE_AFTER = "(?![\\p{L}\\p{N}])";

  private AnswerGrounding() { }

  /**
   * Errores de respaldo de una pregunta.
   *
   * @param question pregunta ya validada contra el esquema
   * @return errores a informar al modelo al regenerar; vacío si está respaldada
   */
  public static List<String> errorsOf(GeneratedQuestion question) {
    if (question.answer() instanceof QuestionAnswer.SingleWord word
        && !appearsAsWord(normalize(question.source().text()), normalize(word.key()))) {
      return List.of("correctAnswer debe aparecer en el fragmento fuente");
    }
    return List.of();
  }

  // Palabra completa: "var" no queda respaldada por "variable".
  private static boolean appearsAsWord(String text, String key) {
    return Pattern.compile(EDGE_BEFORE + Pattern.quote(key) + EDGE_AFTER).matcher(text).find();
  }

  private static String normalize(String text) {
    String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
    return ACCENT_MARKS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
  }
}
