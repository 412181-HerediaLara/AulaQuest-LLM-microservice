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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
        new ModelDescriptor(EVALUATOR_MODEL_ID, "Fake — evaluador", "1", CAPABILITIES, Map.of()));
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
}
