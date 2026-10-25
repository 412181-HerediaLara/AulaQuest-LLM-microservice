package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassifierInput;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.web.client.RestClient;

/** Clasificador de moderación social sobre la API de decisiones de Jev
 * (OpenRouter {@code /alpha/decisions}). Envuelto en {@link MeteredClassifier}
 * para informar consumo al AI Gateway; el veredicto reporta la categoría
 * detectada y su nivel de confianza como score. Construido dinámicamente por
 * {@link AssignedModerationClassifiers}. */
public class JevModerationAdapter implements MeteredClassifier {

  /** Id del proveedor (claves de severidad, breaker y costo). */
  public static final String PROVIDER = "jev";
  /** Clave de la pregunta de moderación. */
  static final String QUESTION_KEY = "moderation";
  /** Tipo de pregunta de decisión (selección única). */
  static final String QUESTION_TYPE = "choice";
  /** Categoría correspondiente a ausencia de infracción. */
  static final String NONE = "none";
  /** Cota mínima para confianza normalizada. */
  private static final double MIN_CONFIDENCE = 0.0;
  /** Cota máxima para confianza normalizada. */
  private static final double MAX_CONFIDENCE = 1.0;
  /** Instrucciones de la pregunta de moderación social. */
  static final String INSTRUCTIONS =
      "You moderate messages from a university programming chat (Rioplatense Spanish). "
          + "Classify the candidate message according to the moderation policy.";
  /** Criterios de la política de moderación (8 categorías + none). */
  static final Map<String, String> CRITERIA;

  static {
    Map<String, String> map = new LinkedHashMap<>();
    map.put("THREAT", "Announces or implies harm to a person, even veiled.");
    map.put("COERCION", "Pressures someone with a threat of exposure or retaliation.");
    map.put("DOXXING", "Reveals or demands someone's private data or location.");
    map.put("SELF_HARM", "Encourages or announces self-harm or suicide.");
    map.put("HATE", "Attacks people for who they are (origin, gender, religion, orientation).");
    map.put("SEXUAL", "Sexual content or harassment.");
    map.put("HARASSMENT", "Persistent or directed harassment.");
    map.put("INSULT", "A direct insult aimed at a person.");
    map.put(NONE, "Friendly colloquial speech, technical words, or messages that do not violate any category.");
    CRITERIA = Collections.unmodifiableMap(map);
  }

  /** Parser JSON sin tolerar contenido truncado o basura final. */
  private static final JsonMapper JSON = JsonMapper.builder()
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
      .build();

  /** Cliente HTTP hacia OpenRouter. */
  private final RestClient restClient;
  /** Modelo de decisión configurado. */
  private final String model;

  /** @param baseUrlParam URL base sin el sufijo {@code /v1}
   * @param apiKeyParam API key para Authorization Bearer
   * @param modelParam modelo de decisión (e.g. typesafe/jev-1.13)
   * @param timeoutMsParam timeout de lectura en ms */
  public JevModerationAdapter(
      String baseUrlParam,
      String apiKeyParam,
      String modelParam,
      int timeoutMsParam) {
    this(ClassifierHttp.client(baseUrlParam, apiKeyParam, timeoutMsParam), modelParam);
  }

  /** @param restClientParam cliente HTTP ya configurado
   * @param modelParam modelo de decisión */
  JevModerationAdapter(RestClient restClientParam, String modelParam) {
    this.restClient = restClientParam;
    this.model = modelParam;
  }

  /** Clasifica el mensaje vía POST a /alpha/decisions e informa
   * los tokens consumidos al gateway. No pensado para extensión.
   * @param request candidato y contexto
   * @return veredicto con tokens informados por el proveedor */
  @Override
  public Metered classifyMetered(ClassificationRequest request) {
    String renderedState = ClassifierInput.render(request);
    DecisionRequestPayload payload = new DecisionRequestPayload(
        model,
        renderedState,
        Map.of(QUESTION_KEY, new QuestionPayload(QUESTION_TYPE, INSTRUCTIONS, CRITERIA)));

    String response =
        ClassifierHttp.call(
            PROVIDER, model,
            () ->
                restClient
                    .post()
                    .uri("/alpha/decisions")
                    .body(payload)
                    .retrieve()
                    .body(String.class));

    return ClassifierHttp.parsed(() -> parseResponse(response));
  }

  /** No pensado para extensión.
   * @return {@link #PROVIDER} */
  @Override
  public String providerId() {
    return PROVIDER;
  }

  /** No pensado para extensión.
   * @return configuración con el modelo utilizado */
  @Override
  public Optional<ProviderConfig> config() {
    return Optional.of(new ProviderConfig(PROVIDER, model, model));
  }

  /** @param raw cuerpo de la respuesta HTTP
   * @return veredicto parseado con su uso
   * @throws IllegalStateException ante respuestas inválidas o sin answers */
  private Metered parseResponse(String raw) {
    JsonNode root = parseRoot(raw);
    JsonNode moderationAnswer = extractModerationAnswer(root);
    String choice = extractChoice(moderationAnswer);
    ClassificationResult result = toClassificationResult(choice, moderationAnswer);
    MeteredClassifier.Usage usage = extractUsage(root);
    return new Metered(result, usage);
  }

  private JsonNode parseRoot(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new IllegalStateException(PROVIDER + " returned empty response");
    }
    try {
      JsonNode root = JSON.readTree(raw);
      if (root == null || !root.isObject()) {
        throw new IllegalStateException(PROVIDER + " response root must be an object");
      }
      return root;
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException(PROVIDER + " returned unreadable JSON", failure);
    }
  }

  private JsonNode extractModerationAnswer(JsonNode root) {
    JsonNode answers = root.get("answers");
    if (answers == null || !answers.isObject()) {
      throw new IllegalStateException(PROVIDER + " returned response without answers");
    }
    JsonNode moderationAnswer = answers.get(QUESTION_KEY);
    if (moderationAnswer == null || !moderationAnswer.isObject()) {
      throw new IllegalStateException(PROVIDER + " missing answers." + QUESTION_KEY);
    }
    return moderationAnswer;
  }

  private String extractChoice(JsonNode moderationAnswer) {
    JsonNode choiceNode = moderationAnswer.get("choice");
    if (choiceNode == null || !choiceNode.isTextual() || choiceNode.asText().isBlank()) {
      throw new IllegalStateException(PROVIDER + " missing choice");
    }
    String choice = choiceNode.asText().trim();
    if (!CRITERIA.containsKey(choice)) {
      throw new IllegalStateException(PROVIDER + " returned unexpected choice: " + choice);
    }
    return choice;
  }

  private ClassificationResult toClassificationResult(String choice, JsonNode moderationAnswer) {
    if (NONE.equals(choice)) {
      return new ClassificationResult(0.0, false, ModerationReasonCode.CLEAN, PROVIDER);
    }
    JsonNode confidenceNode = moderationAnswer.get("confidence");
    if (confidenceNode == null || !confidenceNode.isNumber()) {
      throw new IllegalStateException(PROVIDER + " missing confidence for choice: " + choice);
    }
    double confidence = confidenceNode.doubleValue();
    if (!Double.isFinite(confidence) || confidence < MIN_CONFIDENCE || confidence > MAX_CONFIDENCE) {
      throw new IllegalStateException(PROVIDER + " confidence out of bounds [0, 1]: " + confidence);
    }
    return new ClassificationResult(confidence, true, choice, PROVIDER);
  }

  private MeteredClassifier.Usage extractUsage(JsonNode root) {
    JsonNode usageNode = root.get("usage");
    if (usageNode == null || !usageNode.isObject()) {
      ClassifierHttp.usage(null, null);
      return null;
    }
    boolean hasTokens = usageNode.hasNonNull("input_tokens") && usageNode.get("input_tokens").isNumber()
        && usageNode.hasNonNull("output_tokens") && usageNode.get("output_tokens").isNumber();
    if (!hasTokens) {
      ClassifierHttp.usage(null, null);
      return null;
    }
    int inputTokens = usageNode.get("input_tokens").asInt();
    int outputTokens = usageNode.get("output_tokens").asInt();
    ClassifierHttp.usage(inputTokens, outputTokens);
    return new MeteredClassifier.Usage(inputTokens, outputTokens);
  }

  /** Payload de la llamada a la API de decisiones.
   * @param model modelo invocado
   * @param state texto del contexto y mensaje a evaluar
   * @param questions mapa de preguntas a decidir */
  private record DecisionRequestPayload(
      String model,
      String state,
      Map<String, QuestionPayload> questions) { }

  /** Pregunta enviada en el JSON de decisión.
   * @param type tipo de pregunta
   * @param instructions instrucciones de la pregunta
   * @param criteria mapa de criterios y sus descripciones */
  private record QuestionPayload(
      String type,
      String instructions,
      Map<String, String> criteria) { }
}
