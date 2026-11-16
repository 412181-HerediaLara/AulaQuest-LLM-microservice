package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotLevel;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Casos de uso de generación y ensayo de casos del copiloto (operaciones 8 y 9).
 * <p>Ver docs/03-capacidades-de-ia/10-copiloto-authoring-operacion.md.
 */
public class CopilotCaseService {

  /**
   * Casos máximos por borrador: los mismos que admite una versión de golden
   * set.
   */
  public static final int MAX_CASES = GoldenSetProposalInput.MAX_CASES;
  /** Etapa en la que se piden casos. */
  static final CopilotStage CASES_STAGE = CopilotStage.CASES;
  /**
   * Etapas en las que se puede ensayar: los casos ya existen y el docente está
   * revisándolos.
   */
  static final Set<CopilotStage> REHEARSAL_STAGES = Set.of(CopilotStage.CASES, CopilotStage.REHEARSAL);
  /** Código del contrato: el pedido no cumple la forma o la etapa. */
  static final String VALIDATION = "COPILOT_VALIDATION";
  /**
   * Código del contrato: la revisión que mandó el docente ya no es la vigente.
   */
  static final String REVISION_CONFLICT = "COPILOT_REVISION_CONFLICT";
  /** Código del contrato: ya hay un turno en curso en la sesión. */
  static final String TURN_IN_PROGRESS = "COPILOT_TURN_IN_PROGRESS";
  /** Código del contrato: la sesión no existe o no es del docente. */
  static final String SESSION_NOT_FOUND = "COPILOT_SESSION_NOT_FOUND";
  /** Código del contrato: la sesión venció. */
  static final String SESSION_EXPIRED = "COPILOT_SESSION_EXPIRED";
  /** Nota mínima y máxima de un objetivo. */
  private static final int MIN_SCORE = 0;
  /** Nota máxima de un objetivo. */
  private static final int MAX_SCORE = 100;
  /** Clave del pedido de casos dentro del patch. */
  static final String REQUEST_CASES = "request_cases";
  /** Nombre del origen del pedido automático, para el docente delegado. */
  private static final String AUTO_SERVICE = "copilot-turn";

  /** Sesiones y turnos. */
  private final CopilotSessionStore store;
  /**
   * Cola de autoría: encola los trabajos {@code COPILOT_TURN} y valida que el
   * curso use IA.
   */
  private final EvaluatorAuthoringService queue;
  /** Serializador JSON. */
  private final ObjectMapper mapper;
  /** Reloj del sistema. */
  private final Clock clock;

  /**
   * Lo que se guarda del turno que se encola.
   * @param kind tipo de turno
   * @param author quién lo pide
   * @param patch operaciones del turno, o nulo
   * @param focus ruta del caso a ensayar, o nulo
   */
  private record TurnDraft(CopilotTurnKind kind, CopilotAuthor author, JsonNode patch, String focus) {
  }

  /**
   * @param storeParam sesiones y turnos
   * @param queueParam cola de autoría
   * @param mapperParam serializador JSON
   * @param clockParam reloj del sistema
   */
  public CopilotCaseService(CopilotSessionStore storeParam, EvaluatorAuthoringService queueParam,
      ObjectMapper mapperParam, Clock clockParam) {
    this.store = storeParam;
    this.queue = queueParam;
    this.mapper = mapperParam;
    this.clock = clockParam;
  }

  /**
   * Pide la generación de casos (operación 8).
   * @param session sesión leída por quien llama
   * @param revision revisión que vio el docente
   * @param targets un objetivo por caso, de 0 a 100 por dimensión
   * @param actor docente que lo pide
   * @param idempotencyKey clave de idempotencia (obligatoria)
   * @return el turno de casos
   */
  public CopilotTurn generate(CopilotSession session, long revision, List<Map<String, Integer>> targets,
      CallerIdentity actor, UUID idempotencyKey) {
    UUID turnId = replayOrNull(session, idempotencyKey, actor);
    if (turnId == null) {
      return existingOrNew(session, revision, idempotencyKey, actor, requestPatch(targets), targets);
    }
    return store.findTurn(session.organizationId(), session.courseCohortId(), session.id(), turnId)
        .orElseThrow(() -> new CopilotCaseException(SESSION_NOT_FOUND, "El turno de la clave ya no existe"));
  }

  /**
   * Pide el ensayo de un caso o de todos (operación 9).
   * @param session sesión leída por quien llama
   * @param revision revisión que vio el docente
   * @param index caso a ensayar desde 0, o nulo para todos
   * @param actor docente que lo pide
   * @param idempotencyKey clave de idempotencia (obligatoria)
   * @return el turno de ensayo
   */
  public CopilotTurn rehearse(CopilotSession session, long revision, Integer index, CallerIdentity actor,
      UUID idempotencyKey) {
    UUID turnId = replayOrNull(session, idempotencyKey, actor);
    if (turnId == null) {
      requireOpen(session, actor);
      requireRevision(session, revision);
      requireNoTurnInFlight(session);
      validateRehearsal(session, index);
      String focus = index == null ? null : "golden_cases[" + index + "]";
      return enqueue(session, UUID.nameUUIDFromBytes(key(session, idempotencyKey)),
          new TurnDraft(CopilotTurnKind.REHEARSE, CopilotAuthor.TEACHER, null, focus), idempotencyKey, actor);
    }
    return store.findTurn(session.organizationId(), session.courseCohortId(), session.id(), turnId)
        .orElseThrow(() -> new CopilotCaseException(SESSION_NOT_FOUND, "El turno de la clave ya no existe"));
  }

  /**
   * Indica si un pedido automático de casos se puede encolar con el borrador.
   * @param session sesión
   * @param bundle borrador que deja el turno de chat
   * @param targets pedidos de casos
   * @return {@code true} si la validación pasa
   */
  public boolean canQueueGeneration(CopilotSession session, JsonNode bundle, List<Map<String, Integer>> targets) {
    try {
      validateCases(session, bundle, targets);
      return true;
    } catch (CopilotCaseException rejected) {
      return false;
    }
  }

  /**
   * Encola los casos pedidos por el copiloto en un turno de chat (sin clave).
   * @param session sesión (etapa, dueño y curso)
   * @param bundle borrador ya aplicado por el turno de chat
   * @param targets pedidos de casos
   * @return el turno encolado
   */
  public CopilotTurn queueGeneration(CopilotSession session, JsonNode bundle, List<Map<String, Integer>> targets) {
    validateCases(session, bundle, targets);
    CallerIdentity actor = new CallerIdentity(AUTO_SERVICE, session.ownerUserId(), null, null);
    return enqueue(session, UUID.randomUUID(),
        new TurnDraft(CopilotTurnKind.GENERATE_CASES, CopilotAuthor.COPILOT, requestPatch(targets), null), null, actor);
  }

  /**
   * Los pedidos de casos que lleva un turno {@code GENERATE_CASES} ({@code
   * patch}).
   * @param patch operaciones del turno
   * @return un objetivo por caso, en orden
   */
  static List<Map<String, Integer>> targetsOf(JsonNode patch) {
    List<Map<String, Integer>> out = new ArrayList<>();
    if (patch == null || !patch.isArray()) {
      return out;
    }
    for (JsonNode op : patch) {
      if (!REQUEST_CASES.equals(op.path("op").asText())) {
        continue;
      }
      for (JsonNode item : op.path("cases")) {
        out.add(caseTargets(item));
      }
    }
    return out;
  }

  /**
   * Las dimensiones del borrador como las ensaya la calibración: con sus tres
   * niveles como anclas, y la nota de referencia fija del código (25, 60 y 90).
   * @param bundle borrador
   * @return una especificación por dimensión, en orden
   * @throws IllegalArgumentException si algún nivel no tiene conducta o si la
   *     dimensión no es válida
   */
  static List<RubricDimensionSpec> specsOf(JsonNode bundle) {
    List<RubricDimensionSpec> out = new ArrayList<>();
    for (JsonNode dimension : dimensionsOf(bundle)) {
      JsonNode levels = dimension.path("levels");
      out.add(new RubricDimensionSpec(dimension.path("key").asText(), dimension.path("name").asText(),
          dimension.path("weight").decimalValue(), dimension.path("description").asText(),
          new RubricAnchors(anchorOf(levels, CopilotLevel.LOW), anchorOf(levels, CopilotLevel.MEDIUM),
              anchorOf(levels, CopilotLevel.HIGH))));
    }
    return out;
  }

  /**
   * @param bundle borrador
   * @return si cada dimensión trae sus tres niveles con conducta y ejemplo no
   *     vacíos
   */
  static boolean levelsComplete(JsonNode bundle) {
    for (JsonNode dimension : dimensionsOf(bundle)) {
      JsonNode levels = dimension.path("levels");
      for (CopilotLevel level : CopilotLevel.values()) {
        JsonNode node = levels.path(level.jsonKey());
        if (!node.path("behavior").isTextual() || node.path("behavior").asText().isBlank()
            || !node.path("example").isTextual() || node.path("example").asText().isBlank()) {
          return false;
        }
      }
    }
    return true;
  }

  // Ancla de un nivel: conducta y ejemplo del borrador, y la nota de referencia
  // que pone el código.
  private static RubricAnchor anchorOf(JsonNode levels, CopilotLevel level) {
    JsonNode node = levels.path(level.jsonKey());
    return new RubricAnchor(node.path("behavior").asText(), level.referenceScore(), node.path("example").asText());
  }

  /**
   * @param bundle borrador
   * @return las claves de las dimensiones, en orden
   */
  static List<String> keysOf(JsonNode bundle) {
    List<String> keys = new ArrayList<>();
    for (JsonNode dimension : dimensionsOf(bundle)) {
      keys.add(dimension.path("key").asText());
    }
    return keys;
  }

  /**
   * @param bundle borrador
   * @return los casos del borrador ({@code golden_cases}), o un arreglo vacío
   */
  static JsonNode goldenCasesOf(JsonNode bundle) {
    JsonNode cases = bundle == null ? null : bundle.get("golden_cases");
    return cases != null && cases.isArray() ? cases : JsonNodeFactory.instance.arrayNode();
  }

  // Devuelve el turno del reintento si la clave ya existe; nulo si es un pedido
  // nuevo.
  private UUID replayOrNull(CopilotSession session, UUID idempotencyKey, CallerIdentity actor) {
    if (idempotencyKey == null) {
      throw new CopilotCaseException(VALIDATION, "Idempotency-Key es obligatoria");
    }
    requireOwner(session, actor);
    UUID turnId = UUID.nameUUIDFromBytes(key(session, idempotencyKey));
    Optional<CopilotTurn> existing =
        store.findTurn(session.organizationId(), session.courseCohortId(), session.id(), turnId);
    if (existing.isEmpty()) {
      return null;
    }
    if (existing.get().status() == CopilotTurnStatus.FAILED) {
      requeue(session, existing.get(), actor);
    }
    return turnId;
  }

  private CopilotTurn existingOrNew(CopilotSession session, long revision, UUID idempotencyKey,
      CallerIdentity actor, JsonNode patch, List<Map<String, Integer>> targets) {
    requireOpen(session, actor);
    requireRevision(session, revision);
    requireNoTurnInFlight(session);
    validateCases(session, session.bundleDraft(), targets);
    return enqueue(session, UUID.nameUUIDFromBytes(key(session, idempotencyKey)),
        new TurnDraft(CopilotTurnKind.GENERATE_CASES, CopilotAuthor.TEACHER, patch, null), idempotencyKey, actor);
  }

  // Un turno fallido vuelve a la cola con un trabajo nuevo: la clave del
  // trabajo incluye el trabajo anterior.
  private void requeue(CopilotSession session, CopilotTurn failed, CallerIdentity actor) {
    String previousJob = String.valueOf(failed.jobId());
    UUID jobKey = UUID.nameUUIDFromBytes((failed.id() + ":" + previousJob).getBytes(StandardCharsets.UTF_8));
    var job = queue.submit(new EvaluatorAuthoringService.Submission(session.courseCohortId(),
        AuthoringJobKind.COPILOT_TURN, payload(session, failed.id()), jobKey, AiCallDomain.CALIBRATION_COPILOT),
        actor);
    store.requeueFailedTurn(session.organizationId(), session.courseCohortId(), session.id(), failed.id(), job.id());
  }

  // Encola el trabajo y guarda el turno en PENDING. El id del turno y la clave
  // del trabajo son la misma para el primer intento, así que un reintento con
  // la misma clave llega a este mismo turno.
  private CopilotTurn enqueue(CopilotSession session, UUID turnId, TurnDraft draft, UUID idempotencyKey,
      CallerIdentity actor) {
    var job = queue.submit(new EvaluatorAuthoringService.Submission(session.courseCohortId(),
        AuthoringJobKind.COPILOT_TURN, payload(session, turnId), turnId, AiCallDomain.CALIBRATION_COPILOT), actor);
    Instant now = clock.instant();
    var insert = store.addTeacherTurn(session.organizationId(), session.courseCohortId(), session.id(),
        new CopilotTurn(turnId, session.id(), session.organizationId(), session.courseCohortId(), 0, draft.author(),
            draft.kind(), null, draft.patch(), null, draft.focus(), CopilotTurnStatus.PENDING, null, null, null, null,
            job.id(),
            idempotencyKey == null ? null : idempotencyKey.toString(), now, now));
    return insert.orElseThrow(() -> new CopilotCaseException(SESSION_NOT_FOUND, "La sesión no es de ese curso"))
        .turn();
  }

  // Entrada del trabajo: la misma forma que lee CopilotTurnTask.
  private Map<String, String> payload(CopilotSession session, UUID turnId) {
    return Map.of("session_id", session.id().toString(), "turn_id", turnId.toString());
  }

  // Clave determinista por sesión y clave de idempotencia.
  private static byte[] key(CopilotSession session, UUID idempotencyKey) {
    return (session.id() + ":" + idempotencyKey).getBytes(StandardCharsets.UTF_8);
  }

  private void requireOwner(CopilotSession session, CallerIdentity actor) {
    if (!Objects.equals(session.ownerUserId(), actor.delegatedUserId())) {
      throw new CopilotCaseException(SESSION_NOT_FOUND, "La sesión no es del docente");
    }
  }

  private void requireOpen(CopilotSession session, CallerIdentity actor) {
    requireOwner(session, actor);
    if (session.isExpired(clock.instant())) {
      throw new CopilotCaseException(SESSION_EXPIRED, "La sesión venció");
    }
  }

  private static void requireRevision(CopilotSession session, long revision) {
    if (revision != session.revision()) {
      throw new CopilotCaseException(REVISION_CONFLICT, "La revisión cambió", session.revision());
    }
  }

  private void requireNoTurnInFlight(CopilotSession session) {
    if (store.hasInFlightTurn(session.id())) {
      throw new CopilotCaseException(TURN_IN_PROGRESS, "Ya hay un turno en curso en la sesión");
    }
  }

  // Reglas de la generación: etapa CASES, de 1 a 5 casos por pedido, tope total
  // de 5, objetivos con las claves exactas del borrador y notas de 0 a 100.
  private static void validateCases(CopilotSession session, JsonNode bundle, List<Map<String, Integer>> targets) {
    if (session.stage() != CASES_STAGE) {
      throw new CopilotCaseException(VALIDATION, "Los casos se piden en la etapa CASES");
    }
    if (targets == null || targets.isEmpty() || targets.size() > MAX_CASES) {
      throw new CopilotCaseException(VALIDATION, "Se piden de 1 a 5 casos por vez");
    }
    Set<String> keys = new HashSet<>(keysOf(bundle));
    if (keys.isEmpty()) {
      throw new CopilotCaseException(VALIDATION, "El borrador no tiene dimensiones");
    }
    int existing = goldenCasesOf(bundle).size();
    if (existing + targets.size() > MAX_CASES) {
      throw new CopilotCaseException(VALIDATION, "El borrador ya tiene " + existing + " casos; el tope es 5");
    }
    validateTargets(targets, keys);
  }

  // Cada caso puntúa exactamente las dimensiones del borrador, con notas de 0 a 100.
  private static void validateTargets(List<Map<String, Integer>> targets, Set<String> keys) {
    for (Map<String, Integer> target : targets) {
      if (target == null || !target.keySet().equals(keys)) {
        throw new CopilotCaseException(VALIDATION, "Cada caso debe puntuar exactamente las dimensiones del borrador");
      }
      for (Integer score : target.values()) {
        if (score == null || score < MIN_SCORE || score > MAX_SCORE) {
          throw new CopilotCaseException(VALIDATION, "Cada objetivo va de 0 a 100");
        }
      }
    }
  }

  // Reglas del ensayo: etapa CASES o REHEARSAL, y el índice debe existir si se
  // pide uno.
  private static void validateRehearsal(CopilotSession session, Integer index) {
    if (!REHEARSAL_STAGES.contains(session.stage())) {
      throw new CopilotCaseException(VALIDATION, "El ensayo se pide en la etapa CASES o REHEARSAL");
    }
    int count = goldenCasesOf(session.bundleDraft()).size();
    if (count == 0) {
      throw new CopilotCaseException(VALIDATION, "No hay casos para ensayar");
    }
    if (index != null && (index < 0 || index >= count)) {
      throw new CopilotCaseException(VALIDATION, "El caso " + index + " no existe; hay " + count);
    }
  }

  // El pedido de casos viaja como una operación request_cases, igual que la
  // Objetivos de un pedido de caso del parche, en orden de clave.
  private static Map<String, Integer> caseTargets(JsonNode item) {
    Map<String, Integer> targets = new TreeMap<>();
    item.path("targets").fields().forEachRemaining(field -> targets.put(field.getKey(), field.getValue().asInt()));
    return targets;
  }

  // Entradas de un mapa ordenadas por clave, para escribir siempre igual.
  private static List<Map.Entry<String, Integer>> sortedEntries(Map<String, Integer> values) {
    return new TreeMap<>(values).entrySet().stream().toList();
  }

  // forma del parche.
  private ArrayNode requestPatch(List<Map<String, Integer>> targets) {
    ObjectNode op = mapper.createObjectNode();
    op.put("op", REQUEST_CASES);
    ArrayNode cases = op.putArray("cases");
    if (targets != null) {
      for (Map<String, Integer> target : targets) {
        ObjectNode values = cases.addObject().putObject("targets");
        for (Map.Entry<String, Integer> entry : sortedEntries(target)) {
          values.put(entry.getKey(), entry.getValue());
        }
      }
    }
    ArrayNode patch = mapper.createArrayNode();
    patch.add(op);
    return patch;
  }

  private static List<JsonNode> dimensionsOf(JsonNode bundle) {
    List<JsonNode> out = new ArrayList<>();
    JsonNode dimensions = bundle == null ? null : bundle.get("dimensions");
    if (dimensions != null && dimensions.isArray()) {
      dimensions.forEach(out::add);
    }
    return out;
  }
}
