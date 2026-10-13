package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** Saca el objeto JSON de una respuesta de modelo que lo trae envuelto (entre
 * ```json``` o con texto alrededor). <p>No corrige JSON inválido: si no hay
 * llaves balanceadas, devuelve el texto tal cual y la validación posterior
 * falla como siempre. */
public final class JsonObjectExtractor {
  /** Delimitador de string JSON. */
  private static final char QUOTE = '"';
  /** Marca el siguiente carácter dentro de un string como escapado. */
  private static final char ESCAPE = '\\';
  /** Abre un objeto JSON. */
  private static final char OPEN_BRACE = '{';
  /** Cierra un objeto JSON. */
  private static final char CLOSE_BRACE = '}';

  private JsonObjectExtractor() { }

  /** @param text respuesta cruda del modelo
   * @return el primer objeto JSON con llaves balanceadas encontrado */
  public static String extract(String text) {
    if (text == null || text.isBlank()) {
      return text;
    }
    int start = text.indexOf('{');
    while (start >= 0) {
      int end = matchingBrace(text, start);
      if (end > 0) {
        return text.substring(start, end + 1);
      }
      start = text.indexOf('{', start + 1);
    }
    return text;
  }

  /** Índice de la llave que cierra la de {@code start}, o -1. Ignora llaves
   * dentro de strings.
   * @param text texto sobre el que se busca
   * @param start índice de la llave de apertura
   * @return índice de la llave de cierre correspondiente */
  private static int matchingBrace(String text, int start) {
    int depth = 0;
    int i = start;
    while (i < text.length()) {
      char c = text.charAt(i);
      if (c == QUOTE) {
        i = skipString(text, i + 1);
      } else if (c == OPEN_BRACE) {
        depth++;
      } else if (c == CLOSE_BRACE) {
        depth--;
        if (depth == 0) {
          return i;
        }
      }
      i++;
    }
    return -1;
  }

  private static int skipString(String text, int index) {
    int current = index;
    while (current < text.length()) {
      char character = text.charAt(current);
      if (character == ESCAPE) {
        current++;
      } else if (character == QUOTE) {
        return current;
      }
      current++;
    }
    return current;
  }
}
