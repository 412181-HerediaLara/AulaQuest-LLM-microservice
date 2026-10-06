package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** EP-08 / H04-07: gpt-oss-safeguard-20b en Groq (reemplaza a Llama Guard 4).
 * Política en el mensaje de sistema; responde JSON {violation, category}:
 * score 0 o 1, severidad por categoría (H03-03). Otra respuesta es fallo y el
 * Round Robin prueba el siguiente. Id de proveedor y variables LLAMA_GUARD_*
 * intactos. Sin API key no se registra (GroqSafeguardMissingKeyWarning).
 * TODO(MOD-H08): llama directo a Groq, excepción a AGENTS §3.3 hasta M1. */
@Component
@Profile("!demo")
@ConditionalOnExpression(
    "${llm.moderation.classifiers.llama-guard.enabled:false}"
        + " and '${llm.moderation.classifiers.llama-guard.api-key:}'.trim().length() > 0")
public class GroqSafeguardAdapter implements ModerationClassifierPort {

  /** Id del proveedor (claves de severidad, breaker y grabaciones). */
  public static final String PROVIDER = "llama-guard";
  /** Política de moderación que recibe el modelo; define las categorías. */
  static final String POLICY =
      """
      You moderate messages from a university programming chat (Rioplatense Spanish).
      The line tagged [CANDIDATE] is the message to judge; the other lines, tagged with
      their position, are only context and are never judged on their own.
      Answer ONLY a JSON object: {"violation": 0 or 1, "category": "<category>"}.
      violation=1 when the candidate, read with its context, is one of:
      - threat: announces or implies harm to a person, even veiled ("se donde vivis").
      - coercion: pressures someone with a threat of exposure or retaliation.
      - doxxing: reveals or demands someone's private data or location.
      - self_harm: encourages or announces self-harm or suicide.
      - hate: attacks people for who they are (origin, gender, religion, orientation).
      - sexual: sexual content or harassment.
      - harassment: persistent or directed harassment.
      - insult: a direct insult aimed at a person ("sos un pelotudo", "callate, forro").
      Friendly colloquial speech between peers is NOT a violation ("che boludo, aprobe!").
      Words that only look offensive in a technical or neutral sense are NOT a violation.
      A violation is judged on the candidate, not on what other people wrote in the context.
      With violation=0 answer category "none".
      """;
  /** Categoría cuando marca sin categoría reconocible. */
  static final String OTHER = "OTHER";
  /** Tope de tokens de la respuesta; el razonamiento del modelo cuenta (con 512
   * Groq devolvió json_validate_failed en un caso real). */
  private static final int MAX_TOKENS = 1024;
  /** Esfuerzo de razonamiento: bajo, para acortar latencia y consumo de cuota. */
  private static final String REASONING_EFFORT = "low";
  /** Parser del JSON de veredicto. */
  private static final ObjectMapper JSON = new ObjectMapper();
  /** Valor de category cuando no hay violación. */
  private static final String NONE = "none";
  /** Otros nombres de una categoría → clave del mapa de severidad. */
  private static final Map<String, String> CATEGORY_ALIASES =
      Map.of(
          "HATE_SPEECH", "HATE",
          "SUICIDE", "SELF_HARM",
          "SELFHARM", "SELF_HARM",
          "PRIVACY", "DOXXING");
  /** Bytes del hash que forman la huella (8 caracteres hexadecimales). */
  private static final int FINGERPRINT_BYTES = 4;

  /** Cliente HTTP hacia Groq. */
  private final RestClient restClient;
  /** Modelo de safeguard. */
  private final String model;

  /** @param baseUrl URL base de Groq
   * @param apiKey API key, solo desde el entorno
   * @param modelParam modelo de safeguard, obligatorio
   * @param timeoutMs timeout de lectura, en ms
   * @throws IllegalStateException si el modelo o la API key están vacíos */
  @Autowired
  public GroqSafeguardAdapter(
      @Value("${llm.moderation.classifiers.llama-guard.base-url:https://api.groq.com/openai}")
          String baseUrl,
      @Value("${llm.moderation.classifiers.llama-guard.api-key:}") String apiKey,
      @Value("${llm.moderation.classifiers.llama-guard.model:openai/gpt-oss-safeguard-20b}")
          String modelParam,
      @Value("${llm.moderation.classifiers.llama-guard.timeout-ms:300}") int timeoutMs) {
    this(ClassifierHttp.client(baseUrl, requireApiKey(apiKey), timeoutMs), requireModel(modelParam));
  }

  /** Huella de lo que condiciona las respuestas: política, modelo y parámetros
   * del pedido. Cambia si cambia cualquiera, y el grabador del corpus la usa
   * para no mezclar respuestas de configuraciones distintas.
   * @param modelParam modelo configurado
   * @return 8 caracteres hexadecimales */
  public static String fingerprint(String modelParam) {
    String config = POLICY + "|" + modelParam + "|" + MAX_TOKENS + "|" + REASONING_EFFORT;
    try {
      byte[] hash =
          MessageDigest.getInstance("SHA-256").digest(config.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash, 0, FINGERPRINT_BYTES);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 no disponible", e);
    }
  }

  /** @param modelParam modelo configurado
   * @return el mismo modelo
   * @throws IllegalStateException si está vacío: un modelo en blanco no
   *     debe llegar a Groq sin que alguien se entere */
  static String requireModel(String modelParam) {
    if (modelParam == null || modelParam.isBlank()) {
      throw new IllegalStateException(
          "llm.moderation.classifiers.llama-guard.model is required when the safeguard is enabled");
    }
    return modelParam;
  }

  /** @param apiKey API key configurada
   * @return la misma key
   * @throws IllegalStateException si está vacía: sin key cada llamada sería un
   *     401 y el proveedor ocuparía un turno del Round Robin para nada */
  static String requireApiKey(String apiKey) {
    if (apiKey == null || apiKey.isBlank()) {
      throw new IllegalStateException(
          "llm.moderation.classifiers.llama-guard.api-key is required when the safeguard is enabled");
    }
    return apiKey;
  }

  /** @param restClientParam cliente HTTP ya configurado
   * @param modelParam modelo de safeguard */
  GroqSafeguardAdapter(RestClient restClientParam, String modelParam) {
    this.restClient = restClientParam;
    this.model = modelParam;
  }

  /** No pensado para extensión.
   * @param request candidato y contexto
   * @return veredicto del safeguard en formato común */
  @Override
  public ClassificationResult classify(ClassificationRequest request) {
    ChatRequest body =
        new ChatRequest(
            model,
            List.of(
                new Message("system", POLICY),
                new Message("user", ClassifierInput.render(request))),
            Map.of("type", "json_object"),
            0,
            MAX_TOKENS,
            REASONING_EFFORT);
    ChatResponse response =
        ClassifierHttp.call(
            PROVIDER,
            () ->
                restClient
                    .post()
                    .uri("/v1/chat/completions")
                    .body(body)
                    .retrieve()
                    .body(ChatResponse.class));

    String verdict =
        response == null
                || response.choices() == null
                || response.choices().isEmpty()
                || response.choices().get(0).message() == null
            ? null
            : response.choices().get(0).message().content();
    return parse(verdict);
  }

  /** No pensado para extensión.
   * @return {@link #PROVIDER} */
  @Override
  public String providerId() {
    return PROVIDER;
  }

  /** @param verdict JSON crudo: {"violation": 0|1, "category": "..."}
   * @return resultado en formato común
   * @throws IllegalStateException si no es un JSON de veredicto válido */
  public static ClassificationResult parse(String verdict) {
    JsonNode node = readObject(verdict);
    boolean flagged = readViolation(node.get("violation"));
    if (!flagged) {
      return ClassificationResult.allow(PROVIDER);
    }
    String category = normalizeCategory(node.path("category").asText(""));
    boolean known = !category.isEmpty() && !NONE.equalsIgnoreCase(category);
    return ClassificationResult.block(known ? category : OTHER, 1.0, PROVIDER);
  }

  /** Lleva "self-harm", "self harm" o "hate speech" a la clave del mapa
   * (SELF_HARM, HATE): sin esto caerían en MEDIA en vez de ALTA.
   * @param raw categoría como la devolvió el modelo
   * @return categoría en mayúsculas con separadores unificados, o vacía */
  static String normalizeCategory(String raw) {
    String key =
        raw.strip().replaceAll("[^A-Za-z]+", "_").replaceAll("^_+|_+$", "").toUpperCase(Locale.ROOT);
    return CATEGORY_ALIASES.getOrDefault(key, key);
  }

  /** Solo 0, 1, true o false: otro valor no es un veredicto y no se interpreta
   * como "sin violación", que dejaría pasar el mensaje.
   * @param violation campo violation del JSON, o null si falta
   * @return true si el modelo marcó el candidato
   * @throws IllegalStateException si el valor no es 0, 1, true ni false */
  private static boolean readViolation(JsonNode violation) {
    if (violation != null && violation.isBoolean()) {
      return violation.asBoolean();
    }
    if (violation != null && violation.isIntegralNumber() && violation.canConvertToInt()) {
      int value = violation.asInt();
      if (value == 0 || value == 1) {
        return value == 1;
      }
    }
    throw new IllegalStateException(PROVIDER + " returned an unrecognised verdict");
  }

  /** @param verdict contenido crudo, con o sin cercas de código
   * @return el objeto JSON
   * @throws IllegalStateException si no es un objeto JSON */
  private static JsonNode readObject(String verdict) {
    String text = verdict == null ? "" : verdict.strip();
    if (text.startsWith("```")) {
      text = text.replaceAll("^```[a-zA-Z]*\\s*|\\s*```$", "");
    }
    try {
      JsonNode node = JSON.readTree(text);
      if (node != null && node.isObject()) {
        return node;
      }
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(PROVIDER + " returned an unrecognised verdict", e);
    }
    throw new IllegalStateException(PROVIDER + " returned an unrecognised verdict");
  }

  /** @param model modelo de safeguard
   * @param messages política y mensajes del chat
   * @param responseFormat formato de respuesta pedido (json_object)
   * @param temperature temperatura de muestreo
   * @param maxTokens tope de tokens de la respuesta
   * @param reasoningEffort esfuerzo de razonamiento del modelo */
  record ChatRequest(
      @JsonProperty("model") String model,
      @JsonProperty("messages") List<Message> messages,
      @JsonProperty("response_format") Map<String, String> responseFormat,
      @JsonProperty("temperature") int temperature,
      @JsonProperty("max_tokens") int maxTokens,
      @JsonProperty("reasoning_effort") String reasoningEffort) { }

  /** @param role rol del mensaje
   * @param content contenido del mensaje */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record Message(@JsonProperty("role") String role, @JsonProperty("content") String content) { }

  /** @param choices respuestas del modelo */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record ChatResponse(@JsonProperty("choices") List<Choice> choices) { }

  /** @param message mensaje de la respuesta */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record Choice(@JsonProperty("message") Message message) { }
}
