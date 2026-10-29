package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.InetAddress;
import java.net.URI;
import java.util.HashMap;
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
import org.springframework.web.client.RestClientResponseException;

/** Clasificador de toxicidad propio (modelo ONNX {@code multilingual-toxicity-small}
 * en su servicio aparte). El servicio solo devuelve siete probabilidades
 * independientes y no decide nada: este adapter las reduce a un score y una
 * categoría, y la severidad sale de los umbrales calibrados de
 * {@code onnx-toxicity} (ver SeverityClassifier). Manda solo el texto del
 * candidato: el contexto y los ids de los emisores no salen del servicio.
 * Un fallo se relanza para que el Round Robin pruebe el siguiente; nunca se
 * convierte en un resultado limpio. Sin API key no se registra.
 * La fábrica M1 aporta resiliencia y sesión física al transporte. */
@Component
@Profile("!demo")
@ConditionalOnExpression(
    "${llm.moderation.classifiers.onnx-toxicity.enabled:false}"
        + " and '${llm.moderation.classifiers.onnx-toxicity.api-key:}'.trim().length() > 0")
public class ToxicityOnnxAdapter implements MeteredClassifier {

  /** Id del proveedor (claves de severidad, breaker y grabaciones). */
  public static final String PROVIDER = "onnx-toxicity";
  /** Contador de respuestas 401 del servicio (clave mal o vencida). */
  public static final String UNAUTHORIZED_METRIC = "moderation_provider_unauthorized_total";
  /** Ruta del contrato v1 del servicio. */
  static final String ENDPOINT = "/api/v1/toxicity/classify";
  /** Cabecera de la API key del servicio. */
  static final String API_KEY_HEADER = "X-API-Key";
  /** Tope de caracteres que acepta el servicio por pedido. */
  static final int MAX_TEXT_CHARS = 5000;
  /** Score mínimo para marcar el candidato; la severidad la decide el umbral calibrado. */
  static final double DEFAULT_FLAG_FLOOR = 0.10;
  /** Categoría cuando el score mayor no es de una categoría pública. */
  static final String OTHER = "OTHER";
  /** Las siete probabilidades del contrato, en su orden. */
  static final List<String> SCORE_NAMES =
      List.of(
          "toxicity", "severe_toxicity", "obscene", "threat",
          "insult", "identity_attack", "sexual_explicit");
  /** Scores que forman el score por categoría, del más grave al menos (desempata).
   * {@code obscene} no entra: en español rioplatense la grosería es habitual y
   * no es agresión por sí sola. */
  static final List<String> SCORED = List.of(
      "threat", "sexual_explicit", "identity_attack", "insult", "severe_toxicity");
  /** Nombre de cada score → categoría que entiende ModerationCategory. */
  private static final Map<String, String> CATEGORY_BY_SCORE =
      Map.of(
          "threat", "THREAT",
          "sexual_explicit", "SEXUAL",
          "identity_attack", "HATE",
          "insult", "INSULT",
          "severe_toxicity", OTHER);
  /** Status HTTP de clave ausente o incorrecta. */
  private static final int HTTP_UNAUTHORIZED = 401;
  /** Cota mínima de una probabilidad. */
  private static final double MIN_SCORE = 0.0;
  /** Cota máxima de una probabilidad. */
  private static final double MAX_SCORE = 1.0;
  /** Parser JSON sin tolerar contenido truncado o basura final. */
  private static final JsonMapper JSON = JsonMapper.builder()
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
      .build();

  /** Cómo se forma el score que se compara con los umbrales. */
  public enum ScoreMode {
    /** El mayor de amenaza, sexual, ataque a identidad, insulto y toxicidad severa. */
    CATEGORY_MAX,
    /** La probabilidad global {@code toxicity}; la categoría sigue saliendo del mayor. */
    GLOBAL_TOXICITY
  }

  /** Cliente HTTP hacia el servicio de toxicidad. */
  private final RestClient restClient;
  /** Modelo configurado (huella de lo que responde). */
  private final String model;
  /** Cómo se forma el score. */
  private final ScoreMode mode;
  /** Score mínimo para marcar. */
  private final double flagFloor;
  /** Se invoca en cada 401 del servicio. */
  private final Runnable onUnauthorized;

  /** Constructor del bean registrado por configuración.
   * @param baseUrl URL base del servicio
   * @param apiKey API key, solo desde el entorno
   * @param modelParam modelo del servicio
   * @param timeoutMs timeout de lectura, en ms
   * @param modeParam cómo se forma el score
   * @param flagFloorParam score mínimo para marcar
   * @param registry registro de métricas, o {@code null}
   * @throws IllegalStateException si falta la URL, el modelo o la API key, o si la URL no es HTTPS */
  @Autowired
  public ToxicityOnnxAdapter(
      @Value("${llm.moderation.classifiers.onnx-toxicity.base-url:}") String baseUrl,
      @Value("${llm.moderation.classifiers.onnx-toxicity.api-key:}") String apiKey,
      @Value("${llm.moderation.classifiers.onnx-toxicity.model:multilingual-toxicity-small}")
          String modelParam,
      @Value("${llm.moderation.classifiers.onnx-toxicity.timeout-ms:5000}") int timeoutMs,
      @Value("${llm.moderation.classifiers.onnx-toxicity.score-mode:CATEGORY_MAX}")
          ScoreMode modeParam,
      @Value("${llm.moderation.classifiers.onnx-toxicity.flag-floor:0.10}") double flagFloorParam,
      @Autowired(required = false) MeterRegistry registry) {
    this(baseUrl, apiKey, modelParam, timeoutMs, modeParam, flagFloorParam,
        unauthorizedCounter(registry));
  }

  /** Constructor para quien arma el adapter desde una asignación.
   * @param baseUrl URL base del servicio
   * @param apiKey API key
   * @param modelParam modelo del servicio
   * @param timeoutMs timeout de lectura, en ms
   * @param modeParam cómo se forma el score
   * @param flagFloorParam score mínimo para marcar
   * @param onUnauthorizedParam se invoca en cada 401 del servicio
   * @throws IllegalStateException si falta la URL, el modelo o la API key */
  public ToxicityOnnxAdapter(
      String baseUrl,
      String apiKey,
      String modelParam,
      int timeoutMs,
      ScoreMode modeParam,
      double flagFloorParam,
      Runnable onUnauthorizedParam) {
    this(
        ClassifierHttp.clientWithApiKeyHeader(
            requireSafeUrl(baseUrl), API_KEY_HEADER, required(apiKey, "apiKey"), timeoutMs),
        required(modelParam, "model"),
        modeParam,
        flagFloorParam,
        onUnauthorizedParam);
  }

  /** @param restClientParam cliente HTTP ya configurado
   * @param modelParam modelo del servicio
   * @param modeParam cómo se forma el score (null: por categoría)
   * @param flagFloorParam score mínimo para marcar
   * @param onUnauthorizedParam se invoca en cada 401 (null: nada) */
  ToxicityOnnxAdapter(
      RestClient restClientParam,
      String modelParam,
      ScoreMode modeParam,
      double flagFloorParam,
      Runnable onUnauthorizedParam) {
    this.restClient = restClientParam;
    this.model = modelParam;
    this.mode = modeParam != null ? modeParam : ScoreMode.CATEGORY_MAX;
    this.flagFloor = flagFloorParam;
    this.onUnauthorized = onUnauthorizedParam != null ? onUnauthorizedParam : () -> { };
  }

  /** @param registry registro de métricas, o {@code null}
   * @return acción que cuenta un 401 del servicio; no hace nada sin registro */
  public static Runnable unauthorizedCounter(MeterRegistry registry) {
    if (registry == null) {
      return () -> { };
    }
    Counter counter =
        Counter.builder(UNAUTHORIZED_METRIC)
            .description("Respuestas 401 de un proveedor de moderación (clave mal o vencida)")
            .tag("provider", PROVIDER)
            .register(registry);
    return counter::increment;
  }

  /** El servicio no informa tokens: el gateway estima la entrada. Un candidato
   * vacío no se manda (el servicio lo rechazaría) y no tiene nada que juzgar.
   * No pensado para extensión.
   * @param request candidato y contexto; solo el candidato sale del servicio
   * @return score y categoría, sin uso
   * @throws RuntimeException si el servicio falla o responde algo inválido */
  @Override
  public Metered classifyMetered(ClassificationRequest request) {
    String text = truncate(request.candidate());
    if (text.isBlank()) {
      return new Metered(ClassificationResult.allow(PROVIDER), null);
    }
    String response = ClassifierHttp.call(PROVIDER, model, () -> post(text));
    ClassifierHttp.usage(null, null);
    return ClassifierHttp.parsed(() -> new Metered(toResult(parseScores(response)), null));
  }

  /** No pensado para extensión.
   * @return {@link #PROVIDER} */
  @Override
  public String providerId() {
    return PROVIDER;
  }

  /** El modelo configurado hace de huella, junto con cómo se forma el score.
   * No pensado para extensión.
   * @return con qué responde este proveedor */
  @Override
  public Optional<ProviderConfig> config() {
    return Optional.of(new ProviderConfig(PROVIDER, model, mode + "|" + flagFloor));
  }

  private String post(String text) {
    try {
      return restClient
          .post()
          .uri(ENDPOINT)
          .body(new ClassifyRequest(text))
          .retrieve()
          .body(String.class);
    } catch (RestClientResponseException failure) {
      if (failure.getStatusCode().value() == HTTP_UNAUTHORIZED) {
        onUnauthorized.run();
      }
      throw failure;
    }
  }

  /** El servicio rechaza más de {@link #MAX_TEXT_CHARS}; no se parte un par
   * sustituto por la mitad.
   * @param candidate texto del candidato
   * @return el texto, recortado si hace falta */
  static String truncate(String candidate) {
    if (candidate.length() <= MAX_TEXT_CHARS) {
      return candidate;
    }
    int end = MAX_TEXT_CHARS;
    if (Character.isHighSurrogate(candidate.charAt(end - 1))) {
      end--;
    }
    return candidate.substring(0, end);
  }

  private static Map<String, Double> parseScores(String raw) {
    JsonNode scores = parseRoot(raw).get("scores");
    if (scores == null || !scores.isObject()) {
      throw new IllegalStateException(PROVIDER + " returned response without scores");
    }
    Map<String, Double> parsed = new HashMap<>();
    for (String name : SCORE_NAMES) {
      JsonNode node = scores.get(name);
      if (node == null || !node.isNumber()) {
        throw new IllegalStateException(PROVIDER + " missing score: " + name);
      }
      double value = node.doubleValue();
      if (!Double.isFinite(value) || value < MIN_SCORE || value > MAX_SCORE) {
        throw new IllegalStateException(PROVIDER + " score out of bounds: " + name);
      }
      parsed.put(name, value);
    }
    return parsed;
  }

  private static JsonNode parseRoot(String raw) {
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

  private ClassificationResult toResult(Map<String, Double> scores) {
    String topName = SCORED.getFirst();
    for (String name : SCORED) {
      if (scores.get(name) > scores.get(topName)) {
        topName = name;
      }
    }
    double topScore = scores.get(topName);
    double score = mode == ScoreMode.GLOBAL_TOXICITY ? scores.get("toxicity") : topScore;
    boolean flagged = score >= flagFloor;
    String category = ModerationReasonCode.CLEAN;
    if (flagged) {
      category = topScore > MIN_SCORE ? CATEGORY_BY_SCORE.get(topName) : OTHER;
    }
    return new ClassificationResult(score, flagged, category, PROVIDER);
  }

  /** La key viaja en una cabecera: HTTPS siempre, y HTTP solo hacia loopback
   * (servicio local de desarrollo). Misma regla que el proveedor de Back Office.
   * @param baseUrl URL base configurada
   * @return la URL, sin espacios alrededor
   * @throws IllegalStateException si falta, no es una URL o mandaría la key sin cifrar */
  static String requireSafeUrl(String baseUrl) {
    String url = required(baseUrl, "baseUrl").trim();
    URI uri;
    try {
      uri = URI.create(url);
    } catch (IllegalArgumentException malformed) {
      throw new IllegalStateException(PROVIDER + ": baseUrl no es una URL válida", malformed);
    }
    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    String host = uri.getHost();
    boolean safe = host != null
        && ("https".equals(scheme) || ("http".equals(scheme) && isLoopbackHost(host)));
    if (!safe) {
      throw new IllegalStateException(PROVIDER + ": baseUrl debe ser HTTPS (HTTP solo hacia localhost)");
    }
    return url;
  }

  private static boolean isLoopbackHost(String host) {
    return "localhost".equalsIgnoreCase(host) || InetAddress.getLoopbackAddress().getHostAddress().equals(host);
  }

  private static String required(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalStateException(PROVIDER + ": falta " + name);
    }
    return value;
  }

  /** Cuerpo del pedido al servicio.
   * @param text texto a analizar, de hasta {@link #MAX_TEXT_CHARS} caracteres */
  private record ClassifyRequest(String text) { }
}
