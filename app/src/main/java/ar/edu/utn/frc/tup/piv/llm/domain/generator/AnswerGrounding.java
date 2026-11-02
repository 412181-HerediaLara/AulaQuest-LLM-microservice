package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Comprueba lo que el código sí puede verificar de que una pregunta está
 * anclada a su fragmento: la respuesta de una palabra y el valor numérico
 * tienen que aparecer en el texto fuente, también dentro de cada hueco de
 * Cloze. Las demás respuestas las confirma el docente al revisar.
 */
public final class AnswerGrounding {

  /** Marcas de acento que quedan sueltas tras descomponer el texto. */
  private static final Pattern ACCENT_MARKS = Pattern.compile("\\p{M}+");

  /** Borde izquierdo: ninguna letra ni dígito pegado antes de la respuesta. */
  private static final String EDGE_BEFORE = "(?<![\\p{L}\\p{N}])";
  /** Borde derecho: ninguna letra ni dígito pegado después de la respuesta. */
  private static final String EDGE_AFTER = "(?![\\p{L}\\p{N}])";

  /** Borde izquierdo de un número: nada de letras, dígitos, signo ni separador. */
  private static final String NUMBER_EDGE_BEFORE = "(?<![\\p{L}\\p{N}.,-])";
  /** Borde derecho de un número: ningún dígito ni decimal pegado después. */
  private static final String NUMBER_EDGE_AFTER = "(?![\\p{N}]|[.,]\\p{N})";

  /** Error de una palabra que no sale del fragmento. */
  private static final String WORD_ERROR = "correctAnswer debe aparecer en el fragmento fuente";
  /** Error de un valor que no sale del fragmento. */
  private static final String NUMBER_ERROR = "expectedValue debe aparecer en el fragmento fuente";

  private AnswerGrounding() { }

  /**
   * Errores de respaldo de una pregunta.
   *
   * @param question pregunta ya validada contra el esquema
   * @return errores a informar al modelo al regenerar; vacío si está respaldada
   */
  public static List<String> errorsOf(GeneratedQuestion question) {
    String source = question.source().text();
    if (question.answer() instanceof QuestionAnswer.Cloze cloze) {
      List<String> errors = new ArrayList<>();
      for (int index = 0; index < cloze.blanks().size(); index++) {
        String error = errorOf(cloze.blanks().get(index).answer(), source);
        if (error != null) {
          errors.add("hueco " + (index + 1) + ": " + error);
        }
      }
      return errors;
    }
    String error = errorOf(question.answer(), source);
    return error == null ? List.of() : List.of(error);
  }

  private static String errorOf(QuestionAnswer answer, String source) {
    if (answer instanceof QuestionAnswer.SingleWord word
        && !appearsAsWord(normalize(source), normalize(word.key()))) {
      return WORD_ERROR;
    }
    if (answer instanceof QuestionAnswer.Numeric numeric
        && !appearsAsNumber(source, numeric.expectedValue())) {
      return NUMBER_ERROR;
    }
    return null;
  }

  // Palabra completa: "var" no queda respaldada por "variable".
  private static boolean appearsAsWord(String text, String key) {
    return Pattern.compile(EDGE_BEFORE + Pattern.quote(key) + EDGE_AFTER).matcher(text).find();
  }

  // Compara por valor: 2.5 queda respaldado por "2,5" y por "2.50"; 8, por
  // "8,0".
  private static boolean appearsAsNumber(String text, BigDecimal value) {
    String plain = value.stripTrailingZeros().toPlainString();
    int point = plain.indexOf('.');
    String integer = point < 0 ? plain : plain.substring(0, point);
    String decimals =
        point < 0 ? "(?:[.,]0+)?" : "[.,]" + Pattern.quote(plain.substring(point + 1)) + "0*";
    return Pattern.compile(NUMBER_EDGE_BEFORE + Pattern.quote(integer) + decimals + NUMBER_EDGE_AFTER)
        .matcher(text)
        .find();
  }

  private static String normalize(String text) {
    String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
    return ACCENT_MARKS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
  }
}
