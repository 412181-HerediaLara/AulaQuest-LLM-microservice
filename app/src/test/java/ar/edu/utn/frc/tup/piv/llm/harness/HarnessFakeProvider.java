package ar.edu.utn.frc.tup.piv.llm.harness;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterResponseParser;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationTeamParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
 *
 * <p>Con equipo ({@link HarnessSettings.Team}) responde según el modelo del pedido. Los evaluadores (A y B) usan el
 * formato {@code team-1.0} con nivel, puntaje y cita. B lee otro nivel que A en el porcentaje de dimensiones que
 * fija {@code teamDisagree}, elegido por un hash de la dimensión y del caso (no por azar): así el guion es el mismo
 * en cada corrida. El árbitro, que solo recibe las dimensiones en desacuerdo, declara duda en el porcentaje
 * {@code teamDoubt} de ellas y en las otras da la razón a A (dos de cada tres) o a B citando la primera regla.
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
  private final HarnessSettings.Team team;
  private final List<Boolean> arbiterFlags = new ArrayList<>();
  private final Map<Role, Integer> roleRequests = new java.util.EnumMap<>(Role.class);
  private final List<String> finishReasons = new ArrayList<>();
  private final List<Boolean> skillFlags = new ArrayList<>();
  private final Map<String, Map<String, Integer>> truths = new LinkedHashMap<>();
  private int requests;
  private int generatedCases;
  /** Responde los pedidos del copiloto de calibración (K7); nulo en el arnés de calibración. */
  private volatile java.util.function.Function<String, String> copilot;
  /** Sesgo con el que el evaluador falso puntúa los casos generados; K7 lo baja a 0 para que calibren. */
  private volatile int bias = GENERATED_BIAS;

  /** Quién responde un pedido, según el modelo con que llega. */
  enum Role { EVALUATOR_A, EVALUATOR_B, ARBITER }

  /** Nivel con el que el B falso lee una dimensión en que se aparta de A, según el nivel de A. */
  private static final int LOW_MAX_SCORE = 40;
  private static final int MEDIUM_MAX_SCORE = 75;
  private static final int LOW_SCORE = 22;
  private static final int MEDIUM_SCORE = 58;
  private static final int HIGH_SCORE = 88;
  private static final int PERCENT = 100;
  private static final int ARBITER_B_ONE_IN = 3;
  /** Cita del turno 0 que ponen los evaluadores falsos. */
  private static final String FAKE_CITATION = "Cita del alumno (proveedor falso)";
  private static final Pattern DISAGREEMENT_PATTERN =
      Pattern.compile("(?m)^## (\\S+)\\nEvaluador A:(.*?)(?=^## \\S+\\nEvaluador A:|\\z)", Pattern.DOTALL);
  private static final Pattern RULE_PATTERN = Pattern.compile("(?m)^- \\[([^\\]]+)\\] ");

  HarnessFakeProvider(long seed, HarnessSettings.FakeBehavior behavior) throws IOException {
    this(seed, behavior, HarnessSettings.Team.off());
  }

  HarnessFakeProvider(long seed, HarnessSettings.FakeBehavior behavior, HarnessSettings.Team team)
      throws IOException {
    this.random = new Random(seed);
    this.behavior = behavior;
    this.team = team;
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
    int withSkill = 0;
    int total = 0;
    for (int i = Math.min(from, skillFlags.size()); i < skillFlags.size(); i++) {
      // El árbitro recibe las reglas de las dimensiones en desacuerdo, no la skill: no entra en la cuenta.
      if (!arbiterFlags.get(i)) {
        total++;
        withSkill += skillFlags.get(i) ? 1 : 0;
      }
    }
    return new int[] {withSkill, total};
  }

  /** @return pedidos recibidos por rol; solo hay B y árbitro con equipo */
  synchronized Map<Role, Integer> requestsByRole() {
    return Map.copyOf(roleRequests);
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
    Role role = roleOf(modelOf(raw));
    roleRequests.merge(role, 1, Integer::sum);
    skillFlags.add(request.contains(SKILL_TOKEN));
    arbiterFlags.add(role == Role.ARBITER);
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
          : request.contains(GENERATOR_TASK) ? generatedCase(request) : evaluatorReply(request, role);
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

  private Role roleOf(String model) {
    if (!team.enabled()) {
      return Role.EVALUATOR_A;
    }
    if (model.equals(team.modelArbiter())) {
      return Role.ARBITER;
    }
    return model.equals(team.modelB()) ? Role.EVALUATOR_B : Role.EVALUATOR_A;
  }

  /** Respuesta de un evaluador o del árbitro: el árbitro y el formato del equipo tienen su guion; el resto, el sobre de siempre. */
  private String evaluatorReply(String request, Role role) throws IOException {
    if (role == Role.ARBITER) {
      return arbiterReply(request);
    }
    if (request.contains("\"schemaVersion\":\"" + EvaluationTeamParser.SCHEMA_VERSION + "\"")) {
      return teamEvaluation(request, role == Role.EVALUATOR_B);
    }
    return evaluatorEnvelope(request);
  }

  /** Evaluación en el formato del equipo: la nota de referencia con ruido y, en B, otro nivel en el guion. */
  private String teamEvaluation(String request, boolean divergent) throws IOException {
    Map.Entry<String, Map<String, Integer>> matched = truthOf(request);
    ObjectNode envelope = JSON.createObjectNode();
    envelope.put("schemaVersion", EvaluationTeamParser.SCHEMA_VERSION);
    ArrayNode dimensions = envelope.putArray("dimensions");
    for (Map.Entry<String, Integer> reference : matched.getValue().entrySet()) {
      int noise = behavior.noise();
      int score = Math.max(0, Math.min(PERCENT, reference.getValue() + random.nextInt(2 * noise + 1) - noise));
      String key = reference.getKey().toLowerCase(Locale.ROOT);
      String seed = matched.getKey() + "|" + key;
      if (divergent && percentOf(seed) < team.disagreePercent()) {
        score = otherLevelScore(score, seed);
      }
      ObjectNode entry = dimensions.addObject();
      entry.put("unitId", key).put("level", levelOf(score)).put("score", score);
      entry.putObject("citation").put("turn", 0).put("text", FAKE_CITATION);
    }
    return envelope.toString();
  }

  /** Árbitro falso: una decisión por cada dimensión en desacuerdo del prompt, con el guion de la clase. */
  private String arbiterReply(String request) {
    ObjectNode reply = JSON.createObjectNode();
    reply.put("schemaVersion", ArbiterResponseParser.SCHEMA_VERSION);
    ArrayNode decisions = reply.putArray("decisions");
    Matcher sections = DISAGREEMENT_PATTERN.matcher(request);
    while (sections.find()) {
      String dimension = sections.group(1);
      int roll = percentOf(dimension + sections.group(2));
      ObjectNode decision = decisions.addObject().put("dimension", dimension);
      Matcher rule = RULE_PATTERN.matcher(sections.group(2));
      if (roll < team.doubtPercent() || !rule.find()) {
        decision.put("decision", "DOUBT").put("reason", "Ninguna regla resuelve el desacuerdo (proveedor falso)");
      } else {
        decision.put("decision", "CHOSEN").put("side", roll % ARBITER_B_ONE_IN == 0 ? "B" : "A")
            .put("rule", rule.group(1)).put("reason", "Decide la regla citada (proveedor falso)");
      }
    }
    return reply.toString();
  }

  /** Nota que lee B cuando se aparta de A: un nivel contiguo al de la nota de A. */
  private static int otherLevelScore(int scoreOfA, String seed) {
    return switch (levelOf(scoreOfA)) {
      case "low", "high" -> MEDIUM_SCORE;
      default -> percentOf("other|" + seed) % 2 == 0 ? HIGH_SCORE : LOW_SCORE;
    };
  }

  private static String levelOf(int score) {
    return score < LOW_MAX_SCORE ? "low" : score < MEDIUM_MAX_SCORE ? "medium" : "high";
  }

  /** @return número de 0 a 99 que depende solo del texto: el guion no depende del azar ni del orden de los pedidos */
  private static int percentOf(String text) {
    return Math.floorMod(text.hashCode(), PERCENT);
  }

  /** Verdad registrada del caso que nombra el pedido, con la clave que lo identificó. */
  private Map.Entry<String, Map<String, Integer>> truthOf(String request) {
    return truths.entrySet().stream().filter(entry -> request.contains(entry.getKey())).findFirst()
        .orElse(Map.entry("referencia", REFERENCE_SCORES));
  }

  private static String modelOf(String raw) {
    try {
      return JSON.readTree(raw).path("model").asText("");
    } catch (IOException notJson) {
      return "";
    }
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
