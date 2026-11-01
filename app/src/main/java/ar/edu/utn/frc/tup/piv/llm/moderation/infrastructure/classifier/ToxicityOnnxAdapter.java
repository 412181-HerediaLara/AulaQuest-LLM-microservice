package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Servicio de toxicidad propio (ONNX, aparte): reduce sus siete
 * probabilidades a un score y una categoría; la severidad sale de los umbrales
 * de {@code onnx-toxicity}. Manda solo el candidato, sin contexto ni ids. Un
 * fallo se relanza para que el Round Robin pruebe el siguiente: nunca es un
 * resultado limpio. Sin key o con URL insegura no se registra. */
@Component
@Profile("!demo")
@Conditional(ToxicityOnnxConditions.Registrable.class)
public class ToxicityOnnxAdapter implements MeteredClassifier {

  /** Id del proveedor (claves de severidad, breaker y grabaciones). */
  public static final String PROVIDER = "onnx-toxicity";
  /** Contador de respuestas 401 del servicio (clave mal o vencida). */
  public static final String UNAUTHORIZED_METRIC = "moderation_provider_unauthorized_total";
  /** Ruta del contrato v1 del servicio. */
  static final String ENDPOINT = "/api/v1/toxicity/classify";
  /** Cabecera de la API key del servicio. */
  static final String API_KEY_HEADER = "X-API-Key";
  /** Cabecera W3C de traza que se propaga al servicio. */
  static final String TRACEPARENT_HEADER = "traceparent";
  /** Cabecera de correlación que se propaga al servicio. */
  static final String REQUEST_ID_HEADER = "X-Request-Id";
  /** Tope de caracteres que acepta el servicio por pedido. */
  static final int MAX_TEXT_CHARS = 5000;
  /** Caracteres por ventana: el modelo solo lee los primeros 256 tokens, que en
   * español rondan los 1000 caracteres; 800 deja margen para textos con muchos
   * tokens por palabra. */
  static final int WINDOW_CHARS = 800;
  /** Solapamiento entre ventanas, para no cortar un insulto o amenaza en el borde. */
  static final int WINDOW_OVERLAP_CHARS = 100;
  /** Pedidos simultáneos al servicio (su límite es 4; más da 503). */
  static final int MAX_CONCURRENT_REQUESTS = 4;
  /** Cantidad de ventanas con la que no hace falta un hilo aparte. */
  private static final int SINGLE_WINDOW = 1;
  /** Score mínimo para marcar; la severidad la decide el umbral. */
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
  /** Limita los pedidos en vuelo al servicio, entre todas las clasificaciones. */
  private final Semaphore inFlight = new Semaphore(MAX_CONCURRENT_REQUESTS, true);

  /** Lo usan el bean por configuración y la asignación de Back Office.
   * @param baseUrl URL base del servicio (HTTPS, o HTTP hacia localhost)
   * @param apiKey API key
   * @param modelParam modelo del servicio
   * @param config timeout, modo de score, piso y métrica de 401
   * @throws IllegalStateException si falta algo o la URL no es segura */
  @Autowired
  public ToxicityOnnxAdapter(
      @Value("${llm.moderation.classifiers.onnx-toxicity.base-url:}") String baseUrl,
      @Value("${llm.moderation.classifiers.onnx-toxicity.api-key:}") String apiKey,
      @Value("${llm.moderation.classifiers.onnx-toxicity.model:multilingual-toxicity-small}")
          String modelParam,
      ToxicityOnnxConfig config) {
    this(
        ClassifierHttp.clientWithApiKeyHeader(
            ToxicityOnnxSettings.requireSafeUrl(baseUrl), API_KEY_HEADER,
            ToxicityOnnxSettings.requireHeaderSafeKey(apiKey), config.getTimeoutMs()),
        required(modelParam, "model"),
        config.getScoreMode(),
        config.getFlagFloor(),
        config.getOnUnauthorized());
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
   * @throws RuntimeException si el servicio falla o el texto es muy largo */
  @Override
  public Metered classifyMetered(ClassificationRequest request) {
    String text = request.candidate();
    if (text.isBlank()) {
      return new Metered(ClassificationResult.allow(PROVIDER), null);
    }
    requireWithinLimit(text);
    // Todas las ventanas van en un solo intento del gateway (uno por clasificación)
    // y en paralelo, para que el tiempo total sea el de una llamada. Se queda el
    // máximo de cada score: un texto es tan tóxico como su peor tramo. Una ventana
    // que falla hace fallar todo.
    List<String> windows = windows(text);
    Trace trace = Trace.current();
    List<String> responses = ClassifierHttp.call(PROVIDER, model, () -> postCountingUnauthorized(windows, trace));
    ClassifierHttp.usage(null, null);
    return ClassifierHttp.parsed(() -> {
      Map<String, Double> worst = new HashMap<>();
      for (String response : responses) {
        parseScores(response, model).forEach((name, value) -> worst.merge(name, value, Math::max));
      }
      return new Metered(toResult(worst), null);
    });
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

  /** Una ventana se manda en el hilo del llamador; varias, cada una en su hilo
   * virtual, con a lo sumo {@link #MAX_CONCURRENT_REQUESTS} pedidos en vuelo; el
   * resto espera su turno. Si una falla se cancelan las demás y se relanza su error.
   * @param windows ventanas del candidato
   * @param trace cabeceras de traza del pedido en curso
   * @return las respuestas, en el orden de las ventanas */
  private List<String> postAll(List<String> windows, Trace trace) {
    if (windows.size() == SINGLE_WINDOW) {
      // Una respuesta vacía llega como null y la rechaza el parser.
      List<String> single = new ArrayList<>();
      Outcome only = attempt(windows.getFirst(), trace);
      if (only.error() != null) {
        throw only.error();
      }
      single.add(only.body());
      return single;
    }
    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<Outcome>> pending = new ArrayList<>();
      for (String window : windows) {
        pending.add(pool.submit(() -> attempt(window, trace)));
      }
      List<String> responses = new ArrayList<>();
      try {
        for (Future<Outcome> future : pending) {
          Outcome outcome = future.get();
          if (outcome.error() != null) {
            // Se relanza el error original de la ventana (status HTTP incluido).
            pool.shutdownNow();
            throw outcome.error();
          }
          responses.add(outcome.body());
        }
      } catch (ExecutionException failure) {
        pool.shutdownNow();
        throw new IllegalStateException(PROVIDER + " window failed", failure);
      } catch (InterruptedException interrupted) {
        pool.shutdownNow();
        Thread.currentThread().interrupt();
        throw new IllegalStateException(PROVIDER + " interrupted", interrupted);
      }
      return responses;
    }
  }

  /** Manda una ventana cuando hay lugar y devuelve su error en vez de lanzarlo,
   * para relanzar el original sin envolverlo en el ExecutionException del hilo.
   * @param window texto de la ventana
   * @param trace cabeceras de traza del pedido en curso
   * @return la respuesta, o el error de esa ventana */
  private Outcome attempt(String window, Trace trace) {
    try {
      inFlight.acquire();
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return new Outcome(null, new IllegalStateException(PROVIDER + " interrupted", interrupted));
    }
    try {
      return new Outcome(post(window, trace), null);
    } catch (RuntimeException failure) {
      return new Outcome(null, failure);
    } finally {
      inFlight.release();
    }
  }

  /** Cuenta un 401 una sola vez por clasificación, no una por ventana.
   * @param windows ventanas del candidato
   * @param trace cabeceras de traza del pedido en curso
   * @return las respuestas, en el orden de las ventanas */
  private List<String> postCountingUnauthorized(List<String> windows, Trace trace) {
    try {
      return postAll(windows, trace);
    } catch (RestClientResponseException failure) {
      if (failure.getStatusCode().value() == HTTP_UNAUTHORIZED) {
        onUnauthorized.run();
      }
      throw failure;
    }
  }

  private String post(String text, Trace trace) {
    return restClient
        .post()
        .uri(ENDPOINT)
        .headers(headers -> {
          if (trace.traceparent() != null) {
            headers.set(TRACEPARENT_HEADER, trace.traceparent());
          }
          if (trace.requestId() != null) {
            headers.set(REQUEST_ID_HEADER, trace.requestId());
          }
        })
        .body(new ClassifyRequest(text))
        .retrieve()
        .body(String.class);
  }

  /** El servicio rechaza más de {@link #MAX_TEXT_CHARS} y recortar dejaría sin
   * leer el resto del texto, que podría traer el insulto o la amenaza: un texto
   * más largo falla y el Round Robin prueba el siguiente proveedor. El mensaje
   * del error no incluye el texto.
   * @param candidate texto del candidato
   * @throws IllegalStateException si supera {@link #MAX_TEXT_CHARS} */
  static void requireWithinLimit(String candidate) {
    if (candidate.length() > MAX_TEXT_CHARS) {
      throw new IllegalStateException(
          PROVIDER + ": el texto supera los " + MAX_TEXT_CHARS + " caracteres que acepta el servicio");
    }
  }

  /** Parte el texto en ventanas de {@link #WINDOW_CHARS} que se solapan en
   * {@link #WINDOW_OVERLAP_CHARS}, sin partir un par sustituto.
   * @param text texto ya recortado a {@link #MAX_TEXT_CHARS}
   * @return las ventanas, en orden; una sola si el texto entra entero */
  static List<String> windows(String text) {
    List<String> windows = new ArrayList<>();
    int start = 0;
    while (true) {
      int end = Math.min(start + WINDOW_CHARS, text.length());
      if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) {
        end--;
      }
      windows.add(text.substring(start, end));
      if (end == text.length()) {
        return windows;
      }
      start = end - WINDOW_OVERLAP_CHARS;
      if (Character.isLowSurrogate(text.charAt(start))) {
        start--;
      }
    }
  }

  /** Exige los siete scores y que el servicio responda con el modelo configurado:
   * otro modelo detrás de la URL daría scores con otra calibración.
   * @param raw respuesta del servicio
   * @param expectedModel modelo configurado
   * @return los siete scores */
  private static Map<String, Double> parseScores(String raw, String expectedModel) {
    JsonNode root = parseRoot(raw);
    JsonNode modelNode = root.get("model");
    if (modelNode == null || !modelNode.isTextual()
        || !modelNode.asText().strip().toLowerCase(Locale.ROOT)
            .equals(expectedModel.strip().toLowerCase(Locale.ROOT))) {
      throw new IllegalStateException(PROVIDER + " answered with an unexpected model");
    }
    JsonNode scores = root.get("scores");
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
      // Con el score global, la categoría cuenta solo si su sub-score alcanza el piso.
      category = topScore >= flagFloor && topScore > MIN_SCORE ? CATEGORY_BY_SCORE.get(topName) : OTHER;
    }
    return new ClassificationResult(score, flagged, category, PROVIDER);
  }

  private static String required(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalStateException(PROVIDER + ": falta " + name);
    }
    return value;
  }

  /** Traza del pedido en curso, leída del MDC en el hilo del llamador (los hilos
   * de las ventanas no lo heredan). Un valor inválido queda en null y no se manda.
   * @param traceparent cabecera W3C, o null
   * @param requestId id de correlación, o null */
  private record Trace(String traceparent, String requestId) {
    static Trace current() {
      String traceparent = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
      String requestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
      return new Trace(
          TraceContext.isValidTraceparent(traceparent) ? traceparent : null,
          TraceContext.isValidRequestId(requestId) ? requestId : null);
    }
  }

  /** Resultado de una ventana: la respuesta o el error que la hizo fallar.
   * @param body respuesta del servicio, o null si falló
   * @param error error de la ventana, o null si respondió */
  private record Outcome(String body, RuntimeException error) { }

  /** Cuerpo del pedido al servicio.
   * @param text texto a analizar, de hasta {@link #MAX_TEXT_CHARS} caracteres */
  private record ClassifyRequest(String text) { }
}
