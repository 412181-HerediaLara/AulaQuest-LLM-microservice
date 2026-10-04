package ar.edu.utn.frc.tup.piv.llm.provider.fake;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Adapter sin llamadas de red ni credenciales, para integrar y probar el
 * circuito completo (tutor y evaluador) antes de tener un proveedor real
 * asignado. El texto del tutor es de plantilla y el puntaje del evaluador es
 * determinístico por hash del prompt (no evalúa nada): sirven para validar la
 * forma del contrato, nunca la calidad de una respuesta real. */
public final class FakeProviderAdapter implements AiProviderAdapter {
  /** Clave de proveedor bajo la que se registra este adapter; también la usa
   * el seed que asigna TUTOR/EVALUATOR a este proveedor por defecto. */
  public static final String PROVIDER_KEY = "fake";

  /** Modelo fake usado por la función TUTOR. */
  public static final String TUTOR_MODEL_ID = "fake-socratic-v1";

  /** Modelo fake usado por la función EVALUATOR. */
  public static final String EVALUATOR_MODEL_ID = "fake-evaluator-v1";

  /** Alias usado por fixtures de integración de develop para TUTOR. */
  public static final String TUTOR_FIXTURE_MODEL_ID = "fake-tutor";

  /** Alias usado por fixtures de integración de develop para EVALUATOR. */
  public static final String EVALUATOR_FIXTURE_MODEL_ID = "fake-evaluator";

  /** Modelo fake de tutor que devuelve contenido válido para el schema. */
  public static final String TUTOR_VALID_MODEL_ID = "fake-tutor-valid";

  /** Modelo fake de tutor que devuelve contenido inválido para el schema. */
  public static final String TUTOR_INVALID_MODEL_ID = "fake-tutor-invalid";

  /** Modelo fake de tutor que demora de forma controlada para probar timeout. */
  public static final String TUTOR_SLOW_MODEL_ID = "fake-tutor-slow";

  /** Modelo fake de evaluador que devuelve JSON válido. */
  public static final String EVALUATOR_VALID_MODEL_ID = "fake-evaluator-valid";

  /** Modelo fake de evaluador que devuelve contenido inválido. */
  public static final String EVALUATOR_INVALID_MODEL_ID = "fake-evaluator-invalid";

  /** Modelo fake usado por la función GENERATOR: arma el JSON de una pregunta
   * teórica a partir del tipo y del fragmento que trae el prompt. */
  public static final String GENERATOR_MODEL_ID = "fake-generator";

  /** Demora deliberada del modelo lento. */
  private static final Duration SLOW_DELAY = Duration.ofMillis(250);

  /** Cantidad de palabras del prompt citadas en la pregunta socrática de
   * plantilla. */
  private static final int SNIPPET_WORD_COUNT = 12;

  /** Encabezado que precede a la pregunta del alumno en el prompt de usuario
   * del tutor ({@code prompts/tutor/user-v1.txt}). */
  private static final String QUESTION_MARKER = "PREGUNTA ACTUAL DEL ALUMNO";

  /** Línea en blanco (con o sin espacios) que cierra la pregunta; se aplica
   * con los saltos ya normalizados a LF. */
  private static final Pattern BLANK_LINE = Pattern.compile("\\n[ \\t]*\\n");

  /** Etiquetas delimitadoras con las que el servicio envuelve el texto del
   * alumno (por ejemplo {@code <mensaje_alumno>}); no son parte de la
   * pregunta y no se citan. */
  private static final Pattern DELIMITER_TAG = Pattern.compile("</?[\\p{L}_]+>");

  /** Patrón para extraer claves de dimensión del prompt del evaluador. */
  private static final Pattern DIMENSION_LINE = Pattern.compile("(?m)^- (\\S+) \\(peso \\S+\\):");

  /** Marca del prompt de producción que pide la nota explicada (US #4423). */
  private static final String EXPLAINED_MARKER = "\"justification\"";

  /** Confianza fija con que responde el evaluador fake. */
  private static final double FAKE_CONFIDENCE = 0.8;

  /** Puntaje mínimo (inclusive) que puede devolver el evaluador fake. */
  private static final int SCORE_MIN = 55;

  /** Cantidad de valores posibles de puntaje, a partir de {@link #SCORE_MIN}. */
  private static final int SCORE_SPAN = 41;

  /** Variación máxima entre dimensiones, en puntos, antes de recortar al rango
   * válido. */
  private static final int DIMENSION_SPREAD = 6;

  /** Dimensiones evaluadas, en el orden y con las claves en minúscula que
   * espera {@code EvaluatorPrompt.scoresFrom}. */
  private static final List<String> DIMENSIONS =
      List.of("autonomy", "clarity", "progression", "compliance", "efficiency");

  /** Capacidades declaradas: sin streaming real, sin parámetros de muestreo,
   * con salida estructurada (el evaluador siempre responde JSON). */
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, false, true, false, false, false, false, false);

  /** Serializador usado para el JSON de puntajes del evaluador. */
  private final ObjectMapper json;

  /** Secuencia de invocaciones del modelo generador: hace que dos respuestas
   * sobre el mismo fragmento difieran, para que "regenerar" se note en la
   * demo. Es atómica y no altera a los demás modelos. */
  private final AtomicLong generatorInvocations = new AtomicLong();

  /** @param jsonParam serializador para el JSON de puntajes del evaluador. */
  public FakeProviderAdapter(ObjectMapper jsonParam) {
    this.json = jsonParam;
  }

  @Override
  public ProviderDescriptor descriptor() {
    return new ProviderDescriptor(PROVIDER_KEY, "Fake (modo de prueba)", "1", List.of(), CAPABILITIES);
  }

  @Override
  public void validate(ProviderCredentialMaterial credential) {
    if (!PROVIDER_KEY.equals(credential.providerKey())) {
      throw new ProviderException(
          "INVALID_CREDENTIAL", "La credencial fake debe usar provider_key=fake");
    }
  }

  @Override
  public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
    validate(credential);
    return List.of(
        new ModelDescriptor(
            TUTOR_VALID_MODEL_ID, "Fake - tutor valido", "1", CAPABILITIES, Map.of()),
        new ModelDescriptor(
            TUTOR_INVALID_MODEL_ID, "Fake - tutor invalido", "1", CAPABILITIES, Map.of()),
        new ModelDescriptor(
            TUTOR_SLOW_MODEL_ID, "Fake - tutor lento", "1", CAPABILITIES, Map.of()),
        new ModelDescriptor(
            EVALUATOR_VALID_MODEL_ID, "Fake - evaluador valido", "1", CAPABILITIES, Map.of()),
        new ModelDescriptor(
            EVALUATOR_INVALID_MODEL_ID, "Fake - evaluador invalido", "1", CAPABILITIES, Map.of()),
        new ModelDescriptor(
            TUTOR_FIXTURE_MODEL_ID, "Fake - tutor fixture", "1", CAPABILITIES, Map.of()),
        new ModelDescriptor(
            EVALUATOR_FIXTURE_MODEL_ID, "Fake - evaluador fixture", "1", CAPABILITIES, Map.of()),
        new ModelDescriptor(TUTOR_MODEL_ID, "Fake — tutor socrático", "1", CAPABILITIES, Map.of()),
        new ModelDescriptor(EVALUATOR_MODEL_ID, "Fake — evaluador", "1", CAPABILITIES, Map.of()),
        new ModelDescriptor(
            GENERATOR_MODEL_ID, "Fake — generador de preguntas", "1", CAPABILITIES, Map.of()));
  }

  @Override
  public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
    validate(credential);
    String modelId = normalize(invocation.modelId());
    if (TUTOR_SLOW_MODEL_ID.equals(modelId)) {
      delay();
    }
    String text =
        switch (modelId) {
          case TUTOR_VALID_MODEL_ID, TUTOR_SLOW_MODEL_ID, TUTOR_MODEL_ID, TUTOR_FIXTURE_MODEL_ID ->
              tutorReply(invocation.prompt());
          case TUTOR_INVALID_MODEL_ID -> "";
          case EVALUATOR_VALID_MODEL_ID, EVALUATOR_MODEL_ID, EVALUATOR_FIXTURE_MODEL_ID ->
              evaluatorReply(invocation.prompt());
          case EVALUATOR_INVALID_MODEL_ID -> "no soy json";
          case GENERATOR_MODEL_ID -> generatorReply(invocation.prompt());
          default ->
              throw new ProviderException(
                  "UNKNOWN_FAKE_MODEL", "Modelo fake no soportado: " + invocation.modelId());
        };
    return new ProviderReply(text, wordCount(invocation.prompt()), wordCount(text), "fake:" + modelId);
  }

  private void delay() {
    try {
      Thread.sleep(SLOW_DELAY.toMillis());
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new ProviderException("FAKE_INTERRUPTED", "Invocación fake interrumpida", exception);
    }
  }

  /** Arma una pregunta socrática de plantilla citando las primeras palabras
   * de la pregunta del alumno; no tiene relación con la calidad real de la
   * respuesta. Nunca cita el comienzo del prompt: ahí va el prompt de sistema,
   * que no se le muestra al alumno. Sin pregunta reconocible, no cita nada.
   * @param prompt prompt de sistema y de usuario ya concatenados.
   * @return el mensaje de plantilla del tutor fake. */
  private String tutorReply(String prompt) {
    String question = studentQuestion(prompt);
    String subject =
        question.isEmpty()
            ? "resolverlo"
            : "resolver \"" + firstWords(question, SNIPPET_WORD_COUNT) + "\"";
    return "¿Qué estructura o patrón te ayudaría a "
        + subject
        + " sin escribir todavía el código completo? Contame qué probaste hasta ahora.";
  }

  /** Extrae la pregunta del alumno del prompt del tutor: el bloque que sigue a
   * la línea de {@value #QUESTION_MARKER} (template
   * {@code prompts/tutor/user-v1.txt}), hasta la primera línea en blanco.
   * @param prompt prompt de sistema y de usuario ya concatenados.
   * @return la pregunta, o vacío si el prompt no trae el marcador (por
   *     ejemplo, los templates de RAG o del agente). */
  private String studentQuestion(String prompt) {
    String text = prompt.replace("\r\n", "\n");
    int marker = text.indexOf(QUESTION_MARKER);
    int lineEnd = marker < 0 ? -1 : text.indexOf('\n', marker);
    if (lineEnd < 0) {
      return "";
    }
    String block = BLANK_LINE.split(text.substring(lineEnd + 1), 2)[0];
    return DELIMITER_TAG.matcher(block).replaceAll(" ").trim();
  }

  /** Arma un JSON de puntajes determinístico por hash del prompt, en el rango
   * [{@value #SCORE_MIN}, {@value #SCORE_MIN} + {@value #SCORE_SPAN} - 1] con
   * una pequeña variación por dimensión; no evalúa nada real.
   * @param prompt contexto del desafío y transcripción a "evaluar".
   * @return el JSON con una clave por dimensión del prompt, listo para {@code
   *     EvaluatorPrompt.scoresFrom}. */
  private String evaluatorReply(String prompt) {
    int base = SCORE_MIN + Math.floorMod(prompt.hashCode(), SCORE_SPAN);
    Map<String, Object> scores = new LinkedHashMap<>();

    List<String> keys = new ArrayList<>();
    Matcher m = DIMENSION_LINE.matcher(prompt);
    while (m.find()) {
      keys.add(m.group(1));
    }
    if (keys.isEmpty()) {
      keys = DIMENSIONS;
    }

    for (int index = 0; index < keys.size(); index++) {
      int spread = Math.floorMod(prompt.hashCode() + index * DIMENSION_SPREAD, DIMENSION_SPREAD + 1);
      int value = Math.min(SCORE_MIN + SCORE_SPAN - 1, Math.max(SCORE_MIN, base - DIMENSION_SPREAD / 2 + spread));
      scores.put(keys.get(index), value);
    }
    if (prompt.contains(EXPLAINED_MARKER)) {
      Map<String, String> justifications = new LinkedHashMap<>();
      keys.forEach(key -> justifications.put(key, "Justificación fake de " + key + "."));
      scores.put("justification", justifications);
      scores.put("confidence", FAKE_CONFIDENCE);
    }
    try {
      return json.writeValueAsString(scores);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo serializar el puntaje fake", exception);
    }
  }

  /** Arma el JSON de una pregunta teórica del tipo pedido con el contenido del
   * último {@code <fragmento>} del prompt. La secuencia de invocaciones hace
   * que dos respuestas sobre el mismo fragmento difieran, para que
   * "regenerar" se note en la demo; no evalúa calidad.
   * @param prompt prompt de sistema y de usuario ya concatenados.
   * @return el JSON que espera {@code QuestionJsonReader}. */
  private String generatorReply(String prompt) {
    Map<String, Object> body =
        GeneratorQuestionFactory.build(prompt, generatorInvocations.getAndIncrement());
    try {
      return json.writeValueAsString(body);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo serializar la pregunta fake", exception);
    }
  }

  /** @param text texto del que tomar las primeras palabras.
   * @param count cantidad de palabras a tomar.
   * @return las primeras {@code count} palabras de {@code text}, separadas
   *     por espacios simples. */
  private String firstWords(String text, int count) {
    String[] words = text.trim().split("\\s+");
    int limit = Math.min(count, words.length);
    return String.join(" ", Arrays.asList(words).subList(0, limit));
  }

  /** @param text texto a contar.
   * @return la cantidad de palabras de {@code text}, usada como aproximación
   *     de tokens para las métricas de uso. */
  private int wordCount(String text) {
    String trimmed = text.trim();
    return trimmed.isEmpty() ? 0 : trimmed.split("\\s+").length;
  }

  private String normalize(String modelId) {
    return modelId == null ? "" : modelId.toLowerCase(Locale.ROOT);
  }

  /** Fábrica del JSON de una pregunta teórica para el modelo
   * {@value FakeProviderAdapter#GENERATOR_MODEL_ID}: arma el objeto a partir
   * del tipo y del último fragmento del prompt, sin usar contenido externo.
   * Vive acá adentro para no crear un archivo fuera del alcance del paso. */
  private static final class GeneratorQuestionFactory {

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
    private static final String TYPE_SINGLE_WORD = "SINGLE_WORD";

    /** Tipo de desarrollo, igual que en {@code QuestionType}. */
    private static final String TYPE_ESSAY = "ESSAY";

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
        case TYPE_SINGLE_WORD -> body.put("correctAnswer", singleWord(fragment, sequence));
        case TYPE_ESSAY -> body.put("expectedAnswer", essayAnswer(fragment, sequence));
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
}
