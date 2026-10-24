package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassifierInput;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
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
 * La fábrica M1 aporta resiliencia y sesión física al transporte. */
@Component
@Profile("!demo")
@ConditionalOnExpression(
    "${llm.moderation.classifiers.llama-guard.enabled:false}"
        + " and '${llm.moderation.classifiers.llama-guard.api-key:}'.trim().length() > 0")
public class GroqSafeguardAdapter implements MeteredClassifier {

  /** Id del proveedor (claves de severidad, breaker y grabaciones). */
  public static final String PROVIDER = "llama-guard";
  /** Recurso con la política (v2: ejemplos que no están en el corpus). */
  public static final String POLICY_RESOURCE = "prompts/moderation/safeguard-policy-v2.txt";
  /** Política de moderación que recibe el modelo; define las categorías. */
  static final String POLICY = loadPolicy(POLICY_RESOURCE);
  /** Categoría cuando marca sin categoría reconocible. */
  static final String OTHER = "OTHER";
  /** Tope de tokens de la respuesta; el razonamiento del modelo cuenta (con 512
   * Groq devolvió json_validate_failed en un caso real). */
  private static final int MAX_TOKENS = 1024;
  /** Esfuerzo de razonamiento: bajo, para acortar latencia y consumo de cuota. */
  private static final String REASONING_EFFORT = "low";
  /** Parser del JSON de veredicto. */
  private static final ObjectMapper JSON = new ObjectMapper()
      .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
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

  /** Lee la política una sola vez, en UTF-8. Sin el recurso no arranca: un
   * safeguard sin política respondería cualquier cosa.
   * @param resource ruta del recurso en el classpath
   * @return el texto de la política
   * @throws IllegalStateException si el recurso no existe o no se puede leer */
  static String loadPolicy(String resource) {
    try (InputStream in =
        Thread.currentThread().getContextClassLoader().getResourceAsStream(resource)) {
      if (in == null) {
        throw new IllegalStateException("Falta la política del safeguard: " + resource);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException("No se pudo leer la política del safeguard", e);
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
   * @return veredicto del safeguard y los tokens que informó Groq (`usage`) */
  @Override
  public Metered classifyMetered(ClassificationRequest request) {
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
            PROVIDER, model,
            () ->
                restClient
                    .post()
                    .uri("/v1/chat/completions")
                    .body(body)
                    .retrieve()
                    .body(ChatResponse.class));
    if (response == null) {
      ClassifierHttp.usage(null, null);
    } else {
      response.observe();
    }
    String verdict = response == null ? null : response.verdict();
    return new Metered(ClassifierHttp.parsed(() -> parse(verdict)),
        Optional.ofNullable(response).map(ChatResponse::tokens).orElse(null));
  }

  /** No pensado para extensión.
   * @return {@link #PROVIDER} */
  @Override
  public String providerId() {
    return PROVIDER;
  }

  /** Modelo y huella de la política y los parámetros (MOD-H10b). No pensado
   * para extensión.
   * @return con qué responde este safeguard */
  @Override
  public Optional<ProviderConfig> config() {
    return Optional.of(new ProviderConfig(PROVIDER, model, fingerprint(model)));
  }

  /** @param verdict JSON crudo: {"violation": 0|1, "category": "..."}
   * @return resultado en formato común
   * @throws IllegalStateException si no es un JSON de veredicto válido */
  public static ClassificationResult parse(String verdict) {
    JsonNode node = readObject(verdict);
    boolean flagged = readViolation(node.get("violation"));
    if (!flagged) {
      String unflaggedCategory = node.path("category").asText("");
      if (!unflaggedCategory.isBlank() && !NONE.equalsIgnoreCase(unflaggedCategory)) {
        throw new IllegalStateException(PROVIDER + " returned contradictory evidence");
      }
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

  /** @param choices respuestas del modelo
   * @param usage tokens consumidos, o null si Groq no los informa */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record ChatResponse(
      @JsonProperty("choices") List<Choice> choices, @JsonProperty("usage") TokenUsage usage) {
    /** Persiste los contadores crudos antes del parser funcional. */
    void observe() {
      ClassifierHttp.usage(usage == null ? null : usage.promptTokens(), usage == null ? null : usage.completionTokens());
    }

    /** @return contenido existente, sin reinterpretar una respuesta incompleta */
    String verdict() {
      return choices == null || choices.isEmpty() || choices.get(0).message() == null
          ? null : choices.get(0).message().content();
    }

    /** @return tokens que informó Groq, o null si no los informa */
    Usage tokens() {
      return usage == null ? null : new Usage(usage.promptTokens() == null ? 0 : usage.promptTokens(),
          usage.completionTokens() == null ? 0 : usage.completionTokens());
    }
  }

  /** @param promptTokens tokens de entrada
   * @param completionTokens tokens de salida (incluye el razonamiento) */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record TokenUsage(
      @JsonProperty("prompt_tokens") Integer promptTokens,
      @JsonProperty("completion_tokens") Integer completionTokens) { }

  /** @param message mensaje de la respuesta */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record Choice(@JsonProperty("message") Message message) { }
}
