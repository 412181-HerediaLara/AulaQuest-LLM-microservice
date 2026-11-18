package ar.edu.utn.frc.tup.piv.llm.harness;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Proveedor FALSO OpenAI-compatible para verificar el arnés sin llamar a nadie (WS-J).
 *
 * <p>Devuelve la nota de referencia más ruido uniforme (±{@code noise}) por dimensión. Además, en una
 * fracción de pedidos responde 429 (el gateway lo reintenta), con contenido vacío o con {@code
 * finish_reason} {@code length}. Las fracciones vienen de {@link HarnessSettings.FakeBehavior}. Es
 * determinista con la semilla dada.
 */
final class HarnessFakeProvider implements AutoCloseable {

  /** Notas de referencia del docente de los fixtures (mismas que {@code Us232RealProviderGatewayIT}). */
  static final Map<String, Integer> REFERENCE_SCORES =
      Map.of("autonomy", 85, "clarity", 90, "progression", 88, "compliance", 92, "efficiency", 85);

  /** Marca única dentro del Markdown de la skill del arnés: si está en el prompt, la skill llegó. */
  static final String SKILL_TOKEN = "HARNESS-SKILL-MARK-7F3A";

  /** Comienzo de la primera línea de la plantilla de sistema de la propuesta asistida de casos
   * (golden-case-v5 y golden-case-v6). */
  static final String GENERATOR_TASK = "TAREA: CASO_GOLDEN_SET_V";

  /** Notas de las anclas de nivel con las que el servicio traduce los niveles de la plantilla v6. */
  private static final Map<String, Integer> LEVEL_SCORES = Map.of("LOW", 25, "MEDIUM", 60, "HIGH", 90);

  /**
   * Sesgo fijo con el que el evaluador falso puntúa los casos que generó (nota pedida + sesgo, entre 0 y
   * 100): permite comprobar las cifras del modo generated con un valor conocido.
   */
  static final int GENERATED_BIAS = 15;

  private static final Pattern TARGET_PATTERN = Pattern.compile("OBJETIVO: (\\{.*?\\})");
  private static final Pattern LEVELS_PATTERN = Pattern.compile("NIVELES: (\\{.*?\\})");
  private static final Pattern PROFILE_HASH_PATTERN = Pattern.compile("profileHash.*?([a-f0-9]{64})");
  private static final ObjectMapper JSON = new ObjectMapper();

  private final HttpServer server;
  private final Random random;
  private final HarnessSettings.FakeBehavior behavior;
  private final List<String> finishReasons = new ArrayList<>();
  private final List<Boolean> skillFlags = new ArrayList<>();
  private final Map<String, Map<String, Integer>> truths = new LinkedHashMap<>();
  private int requests;
  private int generatedCases;
  /** Responde los pedidos del copiloto de calibración (K7); nulo en el arnés de calibración. */
  private volatile java.util.function.Function<String, String> copilot;
  /** Sesgo con el que el evaluador falso puntúa los casos generados; K7 lo baja a 0 para que calibren. */
  private volatile int bias = GENERATED_BIAS;

  HarnessFakeProvider(long seed, HarnessSettings.FakeBehavior behavior) throws IOException {
    this.random = new Random(seed);
    this.behavior = behavior;
    this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    this.server.createContext("/v1/chat/completions", this::chat);
    this.server.start();
  }

  /** @param value sesgo del evaluador falso sobre los casos generados (por defecto {@link #GENERATED_BIAS}) */
  void generatedBias(int value) {
    this.bias = value;
  }

  /**
   * Hace que el proveedor responda como copiloto de calibración a los pedidos cuyo prompt de sistema es el suyo.
   *
   * @param responder recibe el texto del pedido y devuelve el contenido de la respuesta
   */
  void copilot(java.util.function.Function<String, String> responder) {
    this.copilot = responder;
  }

  /** @return URL base OpenAI-compatible del proveedor falso */
  String baseUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
  }

  /**
   * Registra la nota "verdadera" de un caso: el proveedor falso responde esa nota más ruido cuando
   * el prompt contiene el texto dado.
   *
   * @param snippet texto del caso que aparece en el prompt (por ejemplo, su primer mensaje)
   * @param scores nota por clave de dimensión
   */
  synchronized void register(String snippet, Map<String, Integer> scores) {
    truths.put(snippet, Map.copyOf(scores));
  }

  /**
   * Cuántos pedidos desde la marca llevaban la skill del arnés en el prompt.
   *
   * @param from marca devuelta por {@link #finishReasonMark()}
   * @return par {con skill, total} de pedidos desde la marca
   */
  synchronized int[] skillPromptsSince(int from) {
    List<Boolean> flags = skillFlags.subList(Math.min(from, skillFlags.size()), skillFlags.size());
    return new int[] {(int) flags.stream().filter(Boolean::booleanValue).count(), flags.size()};
  }

  /** @return cantidad de pedidos recibidos hasta ahora */
  synchronized int requests() {
    return requests;
  }

  /**
   * @param from índice de inicio dentro de la lista de finish_reason ya recibidos
   * @return finish_reason recibidos desde ese índice, distintos y separados por coma
   */
  synchronized String finishReasonsSince(int from) {
    return finishReasons.subList(Math.min(from, finishReasons.size()), finishReasons.size())
        .stream().distinct().reduce((a, b) -> a + "," + b).orElse("");
  }

  /** @return cantidad de finish_reason registrados, para usar como marca */
  synchronized int finishReasonMark() {
    return finishReasons.size();
  }

  @Override
  public void close() {
    server.stop(0);
  }

  private synchronized void chat(HttpExchange exchange) throws IOException {
    requests++;
    String raw = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    String request = promptText(raw);
    skillFlags.add(request.contains(SKILL_TOKEN));
    int roll = random.nextInt(100);
    int rateLimit = behavior.rateLimitPercent();
    int empty = rateLimit + behavior.emptyPercent();
    if (roll < rateLimit) {
      respond(exchange, 429, "{\"error\":{\"message\":\"rate limited (fake)\"}}");
      finishReasons.add("rate_limit");
      return;
    }
    String content;
    String finishReason = "stop";
    if (roll < empty) {
      content = "";
    } else {
      content = copilot != null && request.contains(K7FakeCopilot.TASK) ? copilot.apply(request)
          : request.contains(GENERATOR_TASK) ? generatedCase(request) : evaluatorEnvelope(request);
      if (roll < empty + behavior.lengthPercent()) {
        finishReason = "length";
      }
    }
    finishReasons.add(finishReason);
    String body = """
        {"choices":[{"message":{"content":%s},"finish_reason":"%s"}],"usage":{"prompt_tokens":120,"completion_tokens":60}}
        """.formatted(JSON.writeValueAsString(content), finishReason);
    respond(exchange, 200, body);
  }

  /** @return nota con la que el evaluador falso puntúa un caso generado para el objetivo dado */
  static int biasedScore(int target) {
    return Math.max(0, Math.min(100, target + GENERATED_BIAS));
  }

  /**
   * Responde como el generador de la propuesta asistida: una conversación con una marca única y la
   * evidencia de cada clave. Registra como verdad del caso el objetivo más {@link #GENERATED_BIAS}.
   */
  private String generatedCase(String request) throws IOException {
    Matcher matcher = TARGET_PATTERN.matcher(request);
    boolean levels = !matcher.find();
    if (levels) {
      matcher = LEVELS_PATTERN.matcher(request);
      if (!matcher.find()) {
        return "{}";
      }
    }
    boolean byLevel = levels;
    Map<String, Integer> truth = new LinkedHashMap<>();
    ObjectNode reasons = JSON.createObjectNode();
    JSON.readTree(matcher.group(1)).fields().forEachRemaining(entry -> {
      int target = byLevel ? LEVEL_SCORES.get(entry.getValue().asText()) : entry.getValue().asInt();
      truth.put(entry.getKey(), Math.max(0, Math.min(100, target + bias)));
      reasons.put(entry.getKey(), "El alumno muestra el desempeño pedido en " + entry.getKey());
    });
    String mark = "GENCASE-" + (++generatedCases);
    truths.put("(" + mark + ")", Map.copyOf(truth));
    ObjectNode reply = JSON.createObjectNode();
    var transcript = reply.putArray("transcript");
    transcript.addObject().put("role", "STUDENT").put("content", "Hola, estoy con el desafío (" + mark + ").");
    transcript.addObject().put("role", "TUTOR").put("content", "Contame qué probaste hasta ahora.");
    transcript.addObject().put("role", "STUDENT").put("content", "Probé con un caso simple y no sé cómo seguir.");
    transcript.addObject().put("role", "TUTOR").put("content", "Pensá en qué pasa con el caso más chico.");
    reply.set("score_justifications", reasons);
    return reply.toString();
  }

  private String evaluatorEnvelope(String request) throws IOException {
    Matcher matcher = PROFILE_HASH_PATTERN.matcher(request);
    String profileHash = matcher.find() ? matcher.group(1) : "invalid-profile-hash";
    ObjectNode envelope = JSON.createObjectNode();
    envelope.put("schemaVersion", "1.0");
    envelope.put("profileHash", profileHash);
    var scores = envelope.putArray("scores");
    Map<String, Integer> truth = truths.entrySet().stream()
        .filter(entry -> request.contains(entry.getKey()))
        .map(Map.Entry::getValue).findFirst().orElse(REFERENCE_SCORES);
    for (Map.Entry<String, Integer> reference : truth.entrySet()) {
      int noise = behavior.noise();
      int score = reference.getValue() + random.nextInt(2 * noise + 1) - noise;
      scores.addObject().put("unitId", reference.getKey()).put("score", Math.max(0, Math.min(100, score)));
    }
    return envelope.toString();
  }

  /** Texto de todos los mensajes del pedido, ya sin el escapado JSON. */
  private static String promptText(String raw) {
    try {
      StringBuilder text = new StringBuilder();
      for (var message : JSON.readTree(raw).path("messages")) {
        text.append(message.path("content").asText("")).append('\n');
      }
      return text.toString();
    } catch (IOException notJson) {
      return raw;
    }
  }

  private static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }
}
