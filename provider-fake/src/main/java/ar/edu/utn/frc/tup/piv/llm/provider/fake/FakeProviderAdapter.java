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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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
   * del prompt recibido; no tiene relación con la calidad real de la
   * respuesta.
   * @param prompt prompt de sistema y de usuario ya concatenados.
   * @return el mensaje de plantilla del tutor fake. */
  private String tutorReply(String prompt) {
    return "¿Qué estructura o patrón te ayudaría a resolver \""
        + firstWords(prompt, SNIPPET_WORD_COUNT)
        + "\" sin escribir todavía el código completo? Contame qué probaste hasta ahora.";
  }

  /** Arma un JSON de puntajes determinístico por hash del prompt, en el rango
   * [{@value #SCORE_MIN}, {@value #SCORE_MIN} + {@value #SCORE_SPAN} - 1] con
   * una pequeña variación por dimensión; no evalúa nada real.
   * @param prompt contexto del desafío y transcripción a "evaluar".
   * @return el JSON con las cinco dimensiones, listo para {@code
   *     EvaluatorPrompt.scoresFrom}. */
  private String evaluatorReply(String prompt) {
    int base = SCORE_MIN + Math.floorMod(prompt.hashCode(), SCORE_SPAN);
    Map<String, Integer> scores = new LinkedHashMap<>();
    for (int index = 0; index < DIMENSIONS.size(); index++) {
      int spread = Math.floorMod(prompt.hashCode() + index * DIMENSION_SPREAD, DIMENSION_SPREAD + 1);
      int value = Math.min(SCORE_MIN + SCORE_SPAN - 1, Math.max(SCORE_MIN, base - DIMENSION_SPREAD / 2 + spread));
      scores.put(DIMENSIONS.get(index), value);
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
