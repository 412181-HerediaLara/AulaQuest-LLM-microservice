package ar.edu.utn.frc.tup.piv.llm.provider.fake;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Construye preguntas fake a partir del prompt del modelo generador. */
final class GeneratorQuestionFactory {

  /** Etiqueta del tipo de pregunta en el prompt de usuario. */
  private static final Pattern TYPE_LINE =
      Pattern.compile("(?m)^Tipo:\\s*([A-Za-z_]+)\\s*$");

  /** Cantidad de opciones declarada por el prompt de usuario. */
  private static final Pattern OPTION_COUNT =
      Pattern.compile("con\\s+(\\d+)\\s+opciones");

  /** Etiqueta de apertura del fragmento. */
  private static final String FRAGMENT_OPEN = "<fragmento>";

  /** Etiqueta de cierre del fragmento. */
  private static final String FRAGMENT_CLOSE = "</fragmento>";

  /** Separador de oraciones del fragmento. */
  private static final Pattern SENTENCE_BREAK =
      Pattern.compile("(?<=[.!?\\n])\\s+");

  /** Separador de palabras del fragmento. */
  private static final Pattern WORD_BREAK = Pattern.compile("[^\\p{L}\\p{N}]+");

  /** Puntuación final que se quita al reencuadrar una oración. */
  private static final Pattern TRAILING_PUNCTUATION =
      Pattern.compile("[\\s.!?]+$");

  /** Tipo de opción múltiple, igual que en {@code QuestionType}. */
  private static final String TYPE_MULTIPLE_CHOICE = "MULTIPLE_CHOICE";

  /** Tipo verdadero/falso, igual que en {@code QuestionType}. */
  private static final String TYPE_TRUE_FALSE = "TRUE_FALSE";

  /** Tipo de respuesta de una palabra, igual que en {@code QuestionType}. */
  private static final String TYPE_SHORT_ANSWER = "SHORT_ANSWER";

  /** Tipo de desarrollo, igual que en {@code QuestionType}. */
  private static final String TYPE_OPEN_ANSWER = "OPEN_ANSWER";

  /** Tipo emparejar, igual que en {@code QuestionType}. */
  private static final String TYPE_MATCHING = "MATCHING";

  /** Tipo ordenar, igual que en {@code QuestionType}. */
  private static final String TYPE_ORDERING = "ORDERING";

  /** Tipo completar huecos, igual que en {@code QuestionType}. */
  private static final String TYPE_MISSING_WORD = "MISSING_WORD";

  /** Tipo numérica, igual que en {@code QuestionType}. */
  private static final String TYPE_NUMERIC = "NUMERIC";

  /** Tipo Cloze, igual que en {@code QuestionType}. */
  private static final String TYPE_CLOZE = "CLOZE";

  /** Número del fragmento, con coma o punto decimal. */
  private static final Pattern NUMBER_TOKEN =
      Pattern.compile("(?<![\\p{L}\\p{N}.,])-?\\d+(?:[.,]\\d+)?(?![\\p{N}])");

  /** Valor fake cuando el fragmento no tiene números; el validador lo rechaza. */
  private static final int NO_NUMBER = 1;

  /** Clave del tipo de un hueco de Cloze. */
  private static final String KEY_TYPE = "type";

  /** Clave del valor esperado de la numérica. */
  private static final String KEY_EXPECTED_VALUE = "expectedValue";

  /** Clave del margen de la numérica. */
  private static final String KEY_TOLERANCE = "tolerance";

  /** Marcador de hueco, igual que en {@code QuestionJsonReader}. */
  private static final String GAP_MARKER = "___";

  /** Elementos fake de emparejar u ordenar, dentro de los topes del generador. */
  private static final int LIST_ITEMS = 3;

  /** Opciones fake de cada hueco. */
  private static final int GAP_OPTIONS = 3;

  /** Largo máximo del enunciado fake, bajo el tope por defecto de 500. */
  private static final int STATEMENT_MAX_CHARS = 480;

  /** Largo mínimo del enunciado fake, sobre el piso por defecto de 10. */
  private static final int STATEMENT_MIN_CHARS = 12;

  /** Cantidad de opciones fake cuando el prompt no declara otra. */
  private static final int DEFAULT_OPTIONS = 4;

  /** Largo mínimo de una palabra candidata a opción o respuesta. */
  private static final int WORD_MIN_CHARS = 3;

  /** Largo máximo de la respuesta de una palabra, tope por defecto 40. */
  private static final int WORD_MAX_CHARS = 40;

  /** Largo mínimo de la respuesta guía, sobre el piso por defecto de 20. */
  private static final int ESSAY_MIN_CHARS = 40;

  /** Largo máximo de la respuesta guía, bajo el tope por defecto de 1000. */
  private static final int ESSAY_MAX_CHARS = 1000;

  /** Divisor usado para alternar verdadero y falso. */
  private static final int PARITY = 2;

  /** @param prompt prompt de sistema y de usuario ya concatenados.
   * @param sequence número de invocación, para variar la respuesta.
   * @return el objeto de la pregunta listo para serializar a JSON. */
  static Map<String, Object> build(String prompt, long sequence) {
    String text = prompt == null ? "" : prompt.replace("\r\n", "\n");
    String type = questionType(text);
    String fragment = lastFragment(text);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("type", type);
    body.put("statement", statement(type, fragment, sequence));
    switch (type) {
      case TYPE_MULTIPLE_CHOICE -> {
        List<String> options = choices(text, fragment, sequence);
        body.put("options", options);
        body.put("correctOptionIndex", Math.floorMod(sequence, options.size()));
      }
      case TYPE_TRUE_FALSE ->
          body.put("correctAnswer", sequence % PARITY == 0);
      case TYPE_SHORT_ANSWER -> body.put("correctAnswer", singleWord(fragment, sequence));
      case TYPE_OPEN_ANSWER -> body.put("expectedAnswer", essayAnswer(fragment, sequence));
      case TYPE_MATCHING -> body.put("pairs", pairs(fragment, sequence));
      case TYPE_ORDERING -> body.put("orderedItems", window(wordPool(fragment), sequence, LIST_ITEMS));
      case TYPE_MISSING_WORD -> putMissingWord(body, fragment, sequence);
      case TYPE_NUMERIC -> {
        body.put(KEY_EXPECTED_VALUE, number(fragment, sequence));
        body.put(KEY_TOLERANCE, 0);
      }
      case TYPE_CLOZE -> putCloze(body, text, fragment, sequence);
      default ->
          throw new ProviderException(
              "UNKNOWN_QUESTION_TYPE", "Tipo de pregunta no soportado: " + type);
    }
    return body;
  }

  /** @param prompt prompt completo.
   * @return el tipo de la línea {@code Tipo:}; falla si no está. */
  private static String questionType(String prompt) {
    Matcher matcher = TYPE_LINE.matcher(prompt);
    if (!matcher.find()) {
      throw new ProviderException(
          "GENERATOR_PROMPT_WITHOUT_TYPE", "El prompt no declara el tipo de pregunta");
    }
    return matcher.group(1);
  }

  /** Toma el contenido entre la última etiqueta de cierre y la apertura más
   * cercana por delante; así ignora las menciones sueltas del prompt de
   * sistema, que no cierran ningún bloque.
   * @param prompt prompt completo.
   * @return el último bloque {@code <fragmento>}; si no hay, el prompt. */
  private static String lastFragment(String prompt) {
    int close = prompt.lastIndexOf(FRAGMENT_CLOSE);
    int open = close < 0 ? -1 : prompt.lastIndexOf(FRAGMENT_OPEN, close);
    if (open < 0) {
      return prompt.trim();
    }
    return prompt.substring(open + FRAGMENT_OPEN.length(), close).trim();
  }

  /** @param prompt prompt completo.
   * @return las opciones que pide el prompt, o el valor por defecto. */
  private static int choiceCount(String prompt) {
    Matcher matcher = OPTION_COUNT.matcher(prompt);
    return matcher.find() ? Integer.parseInt(matcher.group(1)) : DEFAULT_OPTIONS;
  }

  /** @param type tipo pedido.
   * @param fragment texto fuente.
   * @param sequence número de invocación.
   * @return un enunciado de largo válido, tomado del fragmento. */
  private static String statement(String type, String fragment, long sequence) {
    String base = pick(fragmentParts(fragment), sequence);
    String trimmed = TRAILING_PUNCTUATION.matcher(base).replaceAll("").trim();
    String framed = TYPE_TRUE_FALSE.equals(type) ? trimmed : "¿" + trimmed + "?";
    return fit(framed, STATEMENT_MAX_CHARS, STATEMENT_MIN_CHARS, fragment);
  }

  /** @param prompt prompt completo.
   * @param fragment texto fuente.
   * @param sequence número de invocación.
   * @return las opciones pedidas, distintas y tomadas del fragmento. */
  private static List<String> choices(String prompt, String fragment, long sequence) {
    int count = choiceCount(prompt);
    List<String> pool = wordPool(fragment);
    if (pool.size() < count) {
      throw new ProviderException(
          "GENERATOR_FRAGMENT_TOO_SHORT",
          "El fragmento no alcanza para " + count + " opciones");
    }
    int offset = Math.floorMod(sequence, pool.size());
    List<String> options = new ArrayList<>(count);
    for (int index = 0; index < count; index++) {
      options.add(pool.get((offset + index) % pool.size()));
    }
    return options;
  }

  /** Empareja palabras del fragmento con la oración donde aparecen.
   * @param fragment texto fuente.
   * @param sequence número de invocación.
   * @return pares distintos de palabra y oración. */
  private static List<Map<String, String>> pairs(String fragment, long sequence) {
    List<String> words = window(wordPool(fragment), sequence, LIST_ITEMS);
    List<Map<String, String>> pairs = new ArrayList<>(words.size());
    for (int index = 0; index < words.size(); index++) {
      pairs.add(Map.of("left", words.get(index), "right", "Definición " + (index + 1) + " de " + words.get(index)));
    }
    return pairs;
  }

  /** Arma un texto con un hueco y las opciones, tomadas del fragmento.
   * @param body pregunta en construcción.
   * @param fragment texto fuente.
   * @param sequence número de invocación. */
  private static void putMissingWord(Map<String, Object> body, String fragment, long sequence) {
    List<String> options = window(wordPool(fragment), sequence, GAP_OPTIONS);
    body.put("text", "Completá la palabra que falta: " + GAP_MARKER + ".");
    body.put("gaps", List.of(Map.of("options", options, "correctIndex", 0)));
  }

  /** Arma un texto con un hueco de opción múltiple, uno de palabra y, si el
   * fragmento tiene números, uno numérico.
   * @param body pregunta en construcción.
   * @param prompt prompt completo.
   * @param fragment texto fuente.
   * @param sequence número de invocación. */
  private static void putCloze(
      Map<String, Object> body, String prompt, String fragment, long sequence) {
    List<Map<String, Object>> blanks = new ArrayList<>();
    blanks.add(Map.of(
        KEY_TYPE, TYPE_MULTIPLE_CHOICE,
        "options", choices(prompt, fragment, sequence),
        "correctOptionIndex", 0));
    blanks.add(Map.of(KEY_TYPE, TYPE_SHORT_ANSWER, "correctAnswer", singleWord(fragment, sequence)));
    if (NUMBER_TOKEN.matcher(fragment).find()) {
      blanks.add(Map.of(
          KEY_TYPE, TYPE_NUMERIC, KEY_EXPECTED_VALUE, number(fragment, sequence), KEY_TOLERANCE, 0));
    }
    body.put("text", "Completá: " + String.join(" y ", Collections.nCopies(blanks.size(), GAP_MARKER)) + ".");
    body.put("blanks", blanks);
  }

  /** @param fragment texto fuente.
   * @param sequence número de invocación.
   * @return un número del fragmento; si no hay, uno que el validador rechaza. */
  private static Number number(String fragment, long sequence) {
    List<String> numbers = new ArrayList<>();
    Matcher matcher = NUMBER_TOKEN.matcher(fragment);
    while (matcher.find()) {
      numbers.add(matcher.group().replace(',', '.'));
    }
    return numbers.isEmpty() ? NO_NUMBER : new BigDecimal(pick(numbers, sequence));
  }

  /** @param pool palabras distintas.
   * @param sequence número de invocación.
   * @param count cantidad pedida.
   * @return {@code count} palabras consecutivas; falla si el fragmento no alcanza. */
  private static List<String> window(List<String> pool, long sequence, int count) {
    if (pool.size() < count) {
      throw new ProviderException(
          "GENERATOR_FRAGMENT_TOO_SHORT", "El fragmento no alcanza para " + count + " elementos");
    }
    int offset = Math.floorMod(sequence, pool.size());
    List<String> values = new ArrayList<>(count);
    for (int index = 0; index < count; index++) {
      values.add(pool.get((offset + index) % pool.size()));
    }
    return values;
  }

  /** @param fragment texto fuente.
   * @param sequence número de invocación.
   * @return una palabra del fragmento, que por venir de él queda respaldada. */
  private static String singleWord(String fragment, long sequence) {
    List<String> pool = wordPool(fragment);
    if (pool.isEmpty()) {
      throw new ProviderException(
          "GENERATOR_FRAGMENT_WITHOUT_WORDS",
          "El fragmento no tiene palabras para la respuesta");
    }
    return pick(pool, sequence);
  }

  /** @param fragment texto fuente.
   * @param sequence número de invocación.
   * @return una respuesta guía de largo válido, tomada del fragmento. */
  private static String essayAnswer(String fragment, long sequence) {
    List<String> parts = fragmentParts(fragment);
    int start = Math.floorMod(sequence, parts.size());
    StringBuilder answer = new StringBuilder();
    for (int index = 0; index < parts.size(); index++) {
      answer.append(parts.get((start + index) % parts.size())).append(' ');
    }
    return fit(answer.toString().trim(), ESSAY_MAX_CHARS, ESSAY_MIN_CHARS, fragment);
  }

  /** @param fragment texto fuente.
   * @return oraciones no vacías del fragmento; el fragmento entero si no hay. */
  private static List<String> fragmentParts(String fragment) {
    List<String> parts = new ArrayList<>();
    for (String part : SENTENCE_BREAK.split(fragment)) {
      String value = part.trim();
      if (!value.isEmpty()) {
        parts.add(value);
      }
    }
    if (parts.isEmpty()) {
      parts.add(fragment.trim());
    }
    return parts;
  }

  /** @param fragment texto fuente.
   * @return palabras distintas del fragmento, dentro de los largos admitidos. */
  private static List<String> wordPool(String fragment) {
    List<String> pool = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (String candidate : WORD_BREAK.split(fragment)) {
      String value = candidate.trim();
      if (value.length() < WORD_MIN_CHARS || value.length() > WORD_MAX_CHARS) {
        continue;
      }
      if (seen.add(value.toLowerCase(Locale.ROOT))) {
        pool.add(value);
      }
    }
    return pool;
  }

  /** @param values lista no vacía.
   * @param sequence número de invocación.
   * @return el elemento que toca, siempre dentro del rango. */
  private static String pick(List<String> values, long sequence) {
    return values.get(Math.floorMod(sequence, values.size()));
  }

  /** Recorta y rellena un texto para caer en el rango pedido.
   * @param text texto a ajustar.
   * @param max largo máximo.
   * @param min largo mínimo.
   * @param fallback relleno si quedó demasiado corto.
   * @return el texto ajustado. */
  private static String fit(String text, int max, int min, String fallback) {
    String value = text == null ? "" : text.trim();
    if (value.length() > max) {
      value = value.substring(0, max).trim();
    }
    if (value.length() < min) {
      String longer = fallback == null ? "" : fallback.trim();
      value = longer.length() > max ? longer.substring(0, max).trim() : longer;
    }
    return value;
  }
}
