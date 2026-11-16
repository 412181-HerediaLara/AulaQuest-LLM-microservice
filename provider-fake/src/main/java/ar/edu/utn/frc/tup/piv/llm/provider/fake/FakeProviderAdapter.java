package ar.edu.utn.frc.tup.piv.llm.provider.fake;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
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

  /** Modelo fake del asistente del evaluador del tutor (función GENERATOR):
   * prompt detallado de plantilla y casos de golden set con notas fijas. */
  public static final String EVALUATOR_AUTHORING_MODEL_ID = "fake-evaluator-authoring";

  /** Modelo fake del copiloto de calibración (CALIBRATION_COPILOT). */
  public static final String CALIBRATION_COPILOT_MODEL_ID = "fake-calibration-copilot";

  /** Respuesta fija del copiloto: mensaje, opciones y un parche válido. */
  static final String CALIBRATION_COPILOT_REPLY = "{\"message\":\"Dejé las instrucciones como las pediste.\","
      + "\"quick_options\":[\"Seguir con los criterios\",\"Cambiar el peso\"],"
      + "\"patch\":[{\"op\":\"set_teacher_prompt\",\"text\":\"Evaluá con rigor la claridad.\"}]}";

  /** Modelo fake del evaluador de prácticos (función PRACTICAL_GRADER): responde
   * {@code {"score":80}}, o un JSON que no cumple o un texto largo según la marca
   * {@code MODO:INVALIDO} o {@code MODO:LARGO} del prompt. */
  public static final String PRACTICAL_GRADER_MODEL_ID = "fake-practical-grader";
  /** Marca de modo que hace fallar al evaluador de prácticos con ese status HTTP. */
  private static final Pattern HTTP_FAILURE_MODE =
      Pattern.compile("MODO:HTTP_(\\d{3})");

  /** Demora deliberada del modelo lento. */
  private static final Duration SLOW_DELAY = Duration.ofMillis(250);

  /** Ventana de contexto que anuncia este catálogo de demostración. */
  private static final long DEMO_CONTEXT_WINDOW_TOKENS = 8192L;

  /** Metadata de los modelos de chat fake: ventana de contexto certificable. */
  private static final Map<String, Object> CHAT_METADATA =
      Map.of("context_window_tokens", DEMO_CONTEXT_WINDOW_TOKENS);

  /** Cantidad de palabras del prompt citadas en la pregunta socrática de
   * plantilla. */
  private static final int SNIPPET_WORD_COUNT = 12;

  /** Encabezado que precede a la pregunta del alumno en el prompt de usuario
   * del tutor ({@code prompts/tutor/user-v1.txt}). */
  private static final String QUESTION_MARKER = "PREGUNTA ACTUAL DEL ALUMNO";

  /** Comienzo del prompt base del corrector de preguntas abiertas con rúbrica
   * ({@code GatewayOpenAnswerJudge}, registro 2026-10-23): con el modelo del
   * evaluador, la respuesta sale en su formato. */
  private static final String OPEN_ANSWER_RUBRIC_MARKER = "Sos un corrector de preguntas abiertas";

  /** Evaluación fija con la rúbrica: cumple, con puntaje completo. */
  private static final String OPEN_ANSWER_RUBRIC_REPLY =
      "{\"correct\": true, \"score\": 1.0, \"justification\": \"Justificación fake con la rúbrica.\"}";

  /** Comienzo del prompt del asistente de rúbricas del corrector
   * ({@code GatewayRubricSuggester}, L5): con el modelo de generator, la
   * respuesta sale en su formato. */
  private static final String RUBRIC_SUGGESTION_MARKER =
      "Sos un asistente que ayuda a un docente a escribir la rúbrica";

  /** Rúbrica sugerida fija. */
  private static final String RUBRIC_SUGGESTION_REPLY =
      "{\"grading_instructions\": \"Rúbrica fake: correcta si responde lo que pide el enunciado.\","
          + " \"rationale\": \"Explicación fake de la sugerencia.\"}";

  /** Línea en blanco (con o sin espacios) que cierra la pregunta; se aplica
   * con los saltos ya normalizados a LF. */
  private static final Pattern BLANK_LINE = Pattern.compile("\\n[ \\t]*\\n");

  /** Etiquetas delimitadoras con las que el servicio envuelve el texto del
   * alumno (por ejemplo {@code <mensaje_alumno>}); no son parte de la
   * pregunta y no se citan. */
  private static final Pattern DELIMITER_TAG = Pattern.compile("</?[\\p{L}_]+>");

  /** Capacidades declaradas: sin streaming real, sin parámetros de muestreo,
   * con salida estructurada (el evaluador siempre responde JSON). */
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, false, true, false, false, false, false, false, false);

  /** Serializador usado para las respuestas JSON fake. */
  private final ObjectMapper json;

  /** Secuencia de invocaciones del modelo generador: hace que dos respuestas
   * sobre el mismo fragmento difieran, para que "regenerar" se note en la
   * demo. Es atómica y no altera a los demás modelos. */
  private final AtomicLong generatorInvocations = new AtomicLong();

  /** Generador de respuestas de evaluación legacy y WP10-B. */
  private final FakeEvaluatorReplyFactory evaluatorReplies;

  /** Respuestas del asistente del evaluador del tutor. */
  private final FakeEvaluatorAuthoringReplyFactory authoringReplies;

  /** @param jsonParam serializador para el JSON de puntajes del evaluador. */
  public FakeProviderAdapter(ObjectMapper jsonParam) {
    this.json = jsonParam;
    this.evaluatorReplies = new FakeEvaluatorReplyFactory(jsonParam);
    this.authoringReplies = new FakeEvaluatorAuthoringReplyFactory(jsonParam);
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
            TUTOR_VALID_MODEL_ID, "Fake - tutor valido", "1", CAPABILITIES, CHAT_METADATA),
        new ModelDescriptor(
            TUTOR_INVALID_MODEL_ID, "Fake - tutor invalido", "1", CAPABILITIES, CHAT_METADATA),
        new ModelDescriptor(
            TUTOR_SLOW_MODEL_ID, "Fake - tutor lento", "1", CAPABILITIES, CHAT_METADATA),
        new ModelDescriptor(
            EVALUATOR_VALID_MODEL_ID, "Fake - evaluador valido", "1", CAPABILITIES, CHAT_METADATA),
        new ModelDescriptor(
            EVALUATOR_INVALID_MODEL_ID, "Fake - evaluador invalido", "1", CAPABILITIES, CHAT_METADATA),
        new ModelDescriptor(
            TUTOR_FIXTURE_MODEL_ID, "Fake - tutor fixture", "1", CAPABILITIES, CHAT_METADATA),
        new ModelDescriptor(
            EVALUATOR_FIXTURE_MODEL_ID, "Fake - evaluador fixture", "1", CAPABILITIES, CHAT_METADATA),
        new ModelDescriptor(TUTOR_MODEL_ID, "Fake — tutor socrático", "1", CAPABILITIES, CHAT_METADATA),
        new ModelDescriptor(EVALUATOR_MODEL_ID, "Fake — evaluador", "1", CAPABILITIES, CHAT_METADATA),
        new ModelDescriptor(
            GENERATOR_MODEL_ID, "Fake — generador de preguntas", "1", CAPABILITIES, CHAT_METADATA),
        new ModelDescriptor(EVALUATOR_AUTHORING_MODEL_ID, "Fake — asistente del evaluador", "1", CAPABILITIES,
            CHAT_METADATA),
        new ModelDescriptor(PRACTICAL_GRADER_MODEL_ID, "Fake — evaluador de prácticos", "1", CAPABILITIES,
            CHAT_METADATA),
        new ModelDescriptor(CALIBRATION_COPILOT_MODEL_ID, "Fake — copiloto de calibración", "1", CAPABILITIES,
            CHAT_METADATA));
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
              evaluatorModelReply(invocation.prompt());
          case EVALUATOR_INVALID_MODEL_ID -> "no soy json";
          case GENERATOR_MODEL_ID -> invocation.prompt().startsWith(RUBRIC_SUGGESTION_MARKER)
              ? RUBRIC_SUGGESTION_REPLY
              : generatorReply(invocation.prompt());
          case EVALUATOR_AUTHORING_MODEL_ID -> invocation.prompt().startsWith(RUBRIC_SUGGESTION_MARKER)
              ? RUBRIC_SUGGESTION_REPLY
              : authoringReplies.create(invocation.prompt());
          case PRACTICAL_GRADER_MODEL_ID -> practicalReply(invocation.prompt());
          // Pedido de casos (C1): conversación válida. El resto, respuesta de chat.
          case CALIBRATION_COPILOT_MODEL_ID ->
              invocation.prompt().contains(FakeEvaluatorAuthoringReplyFactory.GOLDEN_CASE_TASK)
                  ? authoringReplies.create(invocation.prompt())
                  : CALIBRATION_COPILOT_REPLY;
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

  // Con el modelo del evaluador responden el evaluador del tutor y el
  // corrector de abiertas (texto libre o por criterios, que va primero porque
  // su prompt también empieza con la marca del corrector).
  // Con penalizaciones en el prompt, las dos respuestas del corrector suman
  // una entrada por cada una (registro 2026-11-12).
  private String evaluatorModelReply(String prompt) {
    if (prompt.startsWith(FakeOpenAnswerCriteriaReply.MARKER)) {
      return FakeOpenAnswerPenaltiesReply.withPenalties(FakeOpenAnswerCriteriaReply.create(prompt), prompt);
    }
    return prompt.startsWith(OPEN_ANSWER_RUBRIC_MARKER)
        ? FakeOpenAnswerPenaltiesReply.withPenalties(OPEN_ANSWER_RUBRIC_REPLY, prompt)
        : evaluatorReplies.create(prompt);
  }

  /** @param prompt prompt recibido, con la marca de modo si la trae
   * @return la respuesta fija del evaluador de prácticos; con
   *     {@code MODO:HTTP_<status>} falla como un proveedor que responde ese status */
  private static String practicalReply(String prompt) {
    var failure = HTTP_FAILURE_MODE.matcher(prompt);
    if (failure.find()) {
      throw new ProviderException("FAKE_HTTP_FAILURE", "Falla fake del proveedor", null,
          ProviderFailure.http(Integer.parseInt(failure.group(1))));
    }
    if (prompt.contains("MODO:INVALIDO")) {
      return "{\"score\":\"alto\"}";
    }
    if (prompt.contains("MODO:LARGO")) {
      return "{\"score\": 80, \"feedback\": \"una salida larga que llega al tope de tokens";
    }
    return "{\"score\":80}";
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
