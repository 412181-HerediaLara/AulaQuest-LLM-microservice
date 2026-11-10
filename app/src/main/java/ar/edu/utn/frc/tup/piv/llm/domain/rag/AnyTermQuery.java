package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Consulta léxica que acepta cualquier término del texto (unidos con {@code |}),
 * en la sintaxis de {@code to_tsquery}. Solo deja letras y dígitos: comillas,
 * {@code &}, {@code |}, {@code !}, {@code :}, paréntesis y cualquier otro signo
 * separan palabras, así ningún texto rompe la consulta. Las palabras vacías y
 * las raíces las resuelve la configuración de texto de Postgres. */
public final class AnyTermQuery {

  /** Tope de términos: un enunciado largo no arma una consulta enorme. */
  public static final int MAX_TERMS = 32;

  /** Una letra o dígito suelto trae ruido y no describe la pregunta. */
  private static final int MIN_TERM_LENGTH = 2;

  /** Todo lo que no es letra ni dígito decimal separa palabras. */
  private static final Pattern SEPARATOR = Pattern.compile("[^\\p{L}\\p{Nd}]+");

  /** Operador OR de {@code to_tsquery}. */
  private static final String OR = " | ";

  /** Solo métodos estáticos. */
  private AnyTermQuery() { }

  /** @param text texto libre, por ejemplo el enunciado de una pregunta
   * @return los términos unidos con {@code |}, sin repetidos y en el orden en
   *     que aparecen; vacío si el texto no tiene ninguno */
  public static String of(String text) {
    if (text == null || text.isBlank()) {
      return "";
    }
    // NFC: una tilde escrita como marca aparte no parte la palabra en dos.
    String composed = Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    Set<String> terms = new LinkedHashSet<>();
    for (String word : SEPARATOR.split(composed)) {
      if (word.length() >= MIN_TERM_LENGTH) {
        terms.add(word);
      }
      if (terms.size() == MAX_TERMS) {
        break;
      }
    }
    return String.join(OR, terms);
  }
}
