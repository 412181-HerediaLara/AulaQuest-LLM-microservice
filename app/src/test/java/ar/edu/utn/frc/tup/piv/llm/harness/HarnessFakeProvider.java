package ar.edu.utn.frc.tup.piv.llm.harness;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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

  private static final Pattern PROFILE_HASH_PATTERN = Pattern.compile("profileHash.*?([a-f0-9]{64})");
  private static final ObjectMapper JSON = new ObjectMapper();

  private final HttpServer server;
  private final Random random;
  private final HarnessSettings.FakeBehavior behavior;
  private final List<String> finishReasons = new ArrayList<>();
  private int requests;

  HarnessFakeProvider(long seed, HarnessSettings.FakeBehavior behavior) throws IOException {
    this.random = new Random(seed);
    this.behavior = behavior;
    this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    this.server.createContext("/v1/chat/completions", this::chat);
    this.server.start();
  }

  /** @return URL base OpenAI-compatible del proveedor falso */
  String baseUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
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
    String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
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
      content = evaluatorEnvelope(request);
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

  private String evaluatorEnvelope(String request) throws IOException {
    Matcher matcher = PROFILE_HASH_PATTERN.matcher(request);
    String profileHash = matcher.find() ? matcher.group(1) : "invalid-profile-hash";
    ObjectNode envelope = JSON.createObjectNode();
    envelope.put("schemaVersion", "1.0");
    envelope.put("profileHash", profileHash);
    var scores = envelope.putArray("scores");
    for (Map.Entry<String, Integer> reference : REFERENCE_SCORES.entrySet()) {
      int noise = behavior.noise();
      int score = reference.getValue() + random.nextInt(2 * noise + 1) - noise;
      scores.addObject().put("unitId", reference.getKey()).put("score", Math.max(0, Math.min(100, score)));
    }
    return envelope.toString();
  }

  private static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }
}
