package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyTurnResult;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringTask;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCases;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContextAssembler;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotPromptBuilder;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotPromptBuilder.HistoryTurn;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotPromptLimits;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotReply;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotReplyParser;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotFocus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchApplier;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchOp;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchViolation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Trabajo {@code COPILOT_TURN} de la cola: responde un mensaje del docente en una sesión del copiloto de calibración
 * (diseno-copiloto-k1.md §4 y §9). Lee la sesión y el turno, arma el contexto, pide la propuesta al modelo de la
 * función {@code CALIBRATION_COPILOT} y valida el parche. Si el parche no valida, reintenta una vez con los errores
 * en el prompt. Si vuelve a fallar, el turno queda {@code FAILED} y el borrador no cambia.
 *
 * <p>Nunca deja el turno en {@code RUNNING}: cada falla se cierra como {@code FAILED} con su código y el trabajo
 * termina normal, sin reintento de la cola (cada reintento gasta cuota; el reintento lo pide el docente con la misma
 * clave de idempotencia). Solo registra ids, códigos y duraciones; nunca el prompt ni el texto del docente.
 *
 * <p>Las {@code request_cases} del chat: si el borrador ya aplicado las acepta, se encolan como turno
 * {@code GENERATE_CASES} al terminar con éxito y se quitan de {@code draft_meta.pending_case_requests}; si no las
 * acepta (por ejemplo, otra etapa), quedan pendientes.
 *
 * <p>Los turnos {@code GENERATE_CASES} y {@code REHEARSE} también pasan por esta tarea y los corre
 * {@link CopilotCaseRunner}.
 */
public class CopilotTurnTask implements AuthoringTask {

  /** Código: el borrador no admite una respuesta válida tras el reintento. */
  public static final String INVALID_RESPONSE = "COPILOT_INVALID_RESPONSE";
  /** Código: la revisión cambió y el parche no se puede volver a aplicar. */
  public static final String REVISION_CONFLICT = "COPILOT_REVISION_CONFLICT";
  /** Código: presupuesto de IA agotado. */
  public static final String QUOTA_EXCEEDED = "COPILOT_QUOTA_EXCEEDED";
  /** Código: el curso no tiene IA habilitada. */
  public static final String AI_DISABLED = "COPILOT_AI_DISABLED";
  /** Código: el proveedor no respondió, hizo timeout, agotó el límite o devolvió vacío. */
  public static final String PROVIDER_UNAVAILABLE = "COPILOT_PROVIDER_UNAVAILABLE";
  /** Código: la sesión ya no admite turnos. */
  public static final String SESSION_CLOSED = "COPILOT_SESSION_NOT_FOUND";

  /** Fase: leyendo sesión, turnos y contexto. */
  public static final String PHASE_READING_CONTEXT = "READING_CONTEXT";
  /** Fase: el modelo está redactando la propuesta. */
  public static final String PHASE_DRAFTING = "DRAFTING";
  /** Fase: se valida el parche contra el borrador. */
  public static final String PHASE_VALIDATING = "VALIDATING";

  /** Estado del resultado cuando el turno se aplicó. */
  static final String STATUS_SUCCEEDED = "SUCCEEDED";
  /** Estado del resultado cuando el turno terminó sin aplicar nada. */
  static final String STATUS_FAILED = "FAILED";
  /** Estado del resultado cuando no había nada que hacer. */
  static final String STATUS_SKIPPED = "SKIPPED";

  /** Intentos al modelo por turno: la primera llamada y un único reintento con los errores. */
  static final int MAX_ATTEMPTS = 2;

  /** Registro de la clase, sin prompts ni texto del docente. */
  private static final Logger LOG = LoggerFactory.getLogger(CopilotTurnTask.class);

  /** Modelo de la función CALIBRATION_COPILOT. */
  private final EvaluatorAuthoringModelPort model;
  /** Sesiones y turnos. */
  private final CopilotSessionStore store;
  /** Contexto del curso de cada turno. */
  private final CopilotContextAssembler assembler;
  /** Armado del prompt del usuario. */
  private final CopilotPromptBuilder prompts;
  /** Topes del prompt, con el largo del historial. */
  private final CopilotPromptLimits limits;
  /** Tope de tokens de salida por llamada. */
  private final int maxOutputTokens;
  /** Serializador JSON. */
  private final ObjectMapper mapper;
  /** Reloj del sistema. */
  private final Clock clock;
  /** Corre los turnos de generación y ensayo de casos; nulo solo en los tests de chat. */
  private final CopilotCaseRunner caseRunner;
  /** Encola la generación de los casos que pide un turno de chat; nulo solo en los tests de chat. */
  private final CopilotCaseService caseService;

  /**
   * @param modelParam modelo de la función CALIBRATION_COPILOT (ya asignado con {@code forFunction})
   * @param storeParam sesiones y turnos
   * @param assemblerParam contexto del curso de cada turno
   * @param settingsParam topes del prompt y tope de salida por llamada
   * @param mapperParam serializador JSON
   * @param clockParam reloj del sistema
   * @param casesParam ejecutor y encolador de los casos (KB3); nulo solo en los tests de chat
   */
  public CopilotTurnTask(EvaluatorAuthoringModelPort modelParam, CopilotSessionStore storeParam,
      CopilotContextAssembler assemblerParam, CopilotTurnSettings settingsParam, ObjectMapper mapperParam,
      Clock clockParam, CopilotCases casesParam) {
    this.model = modelParam;
    this.store = storeParam;
    this.assembler = assemblerParam;
    this.prompts = new CopilotPromptBuilder(settingsParam.limits());
    this.limits = settingsParam.limits();
    this.maxOutputTokens = settingsParam.maxOutputTokens();
    this.mapper = mapperParam;
    this.clock = clockParam;
    this.caseRunner = casesParam == null ? null : casesParam.runner();
    this.caseService = casesParam == null ? null : casesParam.service();
  }

  /** {@inheritDoc} */
  @Override
  public AuthoringJobKind kind() {
    return AuthoringJobKind.COPILOT_TURN;
  }

  /** {@inheritDoc} El consumo de este trabajo es del copiloto, no del generador. */
  @Override
  public AiCallDomain domain() {
    return AiCallDomain.CALIBRATION_COPILOT;
  }

  /** Entrada del trabajo: la sesión y el turno del docente que se responde.
   * @param sessionId sesión del copiloto
   * @param turnId turno del docente que se responde */
  record Payload(@JsonProperty("session_id") UUID sessionId, @JsonProperty("turn_id") UUID turnId) {
  }

  /** Propuesta validada del modelo: respuesta, parche aplicado sobre el borrador y foco del turno.
   * @param reply respuesta ya validada
   * @param applied resultado de aplicar el parche
   * @param focus foco del turno, o {@code null} */
  private record Proposal(CopilotReply reply, CopilotPatchApplier.Result applied, CopilotFocus focus) {
  }

  /**
   * Responde el turno. El runner ya fijó la organización y el curso (el de la atribución de la llamada).
   *
   * @param input JSON {@code {session_id, turn_id}}
   * @return JSON con {@code status} ({@code SUCCEEDED}, {@code FAILED} o {@code SKIPPED}) y el código si falló
   */
  @Override
  public String run(String input) {
    long started = clock.millis();
    Payload payload = read(input);
    UUID organization = OrganizationScopeContext.current()
        .orElseThrow(() -> new IllegalStateException("El turno del copiloto no tiene organización fijada"));
    UUID course = AiCallScope.current().courseCohortId();
    if (course == null) {
      throw new IllegalStateException("El turno del copiloto no tiene curso fijado");
    }
    Optional<CopilotSession> session = store.find(organization, course, payload.sessionId());
    Optional<CopilotTurn> turn = store.findTurn(organization, course, payload.sessionId(), payload.turnId());
    if (session.isEmpty() || turn.isEmpty() || !turn.get().status().isInFlight()) {
      LOG.info("Turno {} del copiloto sin trabajo: ya terminó o no existe", payload.turnId());
      return result(STATUS_SKIPPED, payload.turnId(), null);
    }
    CopilotTurn current = turn.get();
    if (session.get().stage().isTerminal()) {
      return fail(current, SESSION_CLOSED, started);
    }
    try {
      if (current.kind() == CopilotTurnKind.GENERATE_CASES || current.kind() == CopilotTurnKind.REHEARSE) {
        return cases(session.get(), current, started);
      }
      return respond(organization, course, session.get(), current, started);
    } catch (BudgetExceededException | ar.edu.utn.frc.tup.piv.llm.domain.consumption.BudgetExceededException e) {
      return fail(current, QUOTA_EXCEEDED, started);
    } catch (CourseAiDisabledException e) {
      return fail(current, AI_DISABLED, started);
    } catch (ModelUnavailableException | ModelTimeoutException | InvalidModelResponseException
        | ProviderException e) {
      LOG.warn("Turno {} del copiloto: falla del proveedor ({})", current.id(), e.getClass().getSimpleName());
      return fail(current, PROVIDER_UNAVAILABLE, started);
    } catch (RuntimeException e) {
      LOG.warn("Turno {} del copiloto: falla inesperada ({})", current.id(), e.getClass().getSimpleName());
      return fail(current, PROVIDER_UNAVAILABLE, started);
    }
  }

  private String respond(UUID organization, UUID course, CopilotSession session, CopilotTurn turn, long started) {
    if (!store.markRunning(turn.id(), PHASE_READING_CONTEXT, null)) {
      return result(STATUS_SKIPPED, turn.id(), null);
    }
    CopilotContext context = assembler.assemble(course, session.challengeId(), turn.text(), session.bundleDraft());
    List<HistoryTurn> history = history(organization, course, session, turn);
    CopilotDraftMeta meta = CopilotDraftJson.metaOf(session.draftMeta());
    CopilotFocus focus = focusOf(turn);
    Set<String> dimensionKeys = dimensionKeys(session.bundleDraft());
    List<CopilotPatchViolation> previousErrors = List.of();
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      store.markRunning(turn.id(), PHASE_DRAFTING, null);
      String prompt = prompts.build(new CopilotPromptBuilder.Input(session.stage(), turn.focus(),
          session.bundleDraft(), meta, history, context, turn.text(), previousErrors));
      ModelInvocationResult reply = model.ask(CopilotPromptBuilder.systemPrompt(), prompt, maxOutputTokens);
      if (reply == null || reply.text() == null || reply.text().isBlank()) {
        throw new InvalidModelResponseException("La respuesta del copiloto llegó vacía");
      }
      store.markRunning(turn.id(), PHASE_VALIDATING, null);
      var parsed = CopilotReplyParser.parse(reply.text(), dimensionKeys);
      if (!parsed.valid()) {
        LOG.info("Turno {} del copiloto: respuesta inválida en el intento {} ({} errores)", turn.id(), attempt,
            parsed.violations().size());
        previousErrors = parsed.violations();
        continue;
      }
      var applied = CopilotPatchApplier.apply(session.bundleDraft(), meta, parsed.reply().ops(),
          new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, focus, turn.turnNo() + 1));
      if (!applied.valid()) {
        LOG.info("Turno {} del copiloto: el parche no se aplica en el intento {} ({} errores)", turn.id(), attempt,
            applied.violations().size());
        previousErrors = applied.violations();
        continue;
      }
      return persist(organization, course, session, turn, new Proposal(parsed.reply(), applied, focus), started);
    }
    return fail(turn, INVALID_RESPONSE, started);
  }

  /** Guarda el resultado. Si la revisión cambió mientras el modelo pensaba, vuelve a aplicar el mismo parche una vez.
   * @param organization organización de la sesión
   * @param course curso de la sesión
   * @param session sesión tal como se leyó al empezar
   * @param turn turno del docente que se responde
   * @param proposal propuesta validada del modelo
   * @param started instante de inicio, para medir la duración
   * @return el resultado JSON del trabajo */
  private String persist(UUID organization, UUID course, CopilotSession session, CopilotTurn turn, Proposal proposal,
      long started) {
    List<Map<String, Integer>> pending = pendingOf(session, proposal.applied());
    boolean queue = canQueue(session, proposal.applied().bundleDraft(), pending);
    ApplyOutcome outcome = store.applyTurnResult(
        applyCommand(organization, course, session, turn, proposal.reply(), proposal.applied(), queue));
    if (outcome instanceof ApplyOutcome.Applied) {
      return queued(session, proposal.applied().bundleDraft(), pending, queue, turn, started);
    }
    if (outcome instanceof ApplyOutcome.NotFound) {
      return fail(turn, SESSION_CLOSED, started);
    }
    LOG.info("Turno {} del copiloto: la revisión cambió mientras pensaba; se reaplica el parche", turn.id());
    Optional<CopilotSession> current = store.find(organization, course, session.id());
    if (current.isEmpty()) {
      return fail(turn, SESSION_CLOSED, started);
    }
    var again = CopilotPatchApplier.apply(current.get().bundleDraft(),
        CopilotDraftJson.metaOf(current.get().draftMeta()), proposal.reply().ops(),
        new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, proposal.focus(), turn.turnNo() + 1));
    if (!again.valid()) {
      return fail(turn, REVISION_CONFLICT, started);
    }
    boolean queueAgain = canQueue(current.get(), again.bundleDraft(), pending);
    ApplyOutcome retried = store.applyTurnResult(
        applyCommand(organization, course, current.get(), turn, proposal.reply(), again, queueAgain));
    if (retried instanceof ApplyOutcome.Applied) {
      return queued(current.get(), again.bundleDraft(), pending, queueAgain, turn, started);
    }
    return fail(turn, REVISION_CONFLICT, started);
  }

  /** Arma el cambio que se aplica en el store: la respuesta del copiloto, el borrador y los metadatos nuevos. La
   * revisión esperada es la de la sesión que se pasa, que es la que vio el parche.
   * @param organization organización de la sesión
   * @param course curso de la sesión
   * @param session sesión sobre la que se aplica
   * @param turn turno del docente que se responde
   * @param reply respuesta validada
   * @param applied resultado de aplicar el parche sobre esa sesión
   * @param clearPending {@code true} si los pedidos de casos se encolan en este mismo cambio: se quitan de
   *     {@code pending_case_requests}; {@code false} los deja pendientes
   * @return el cambio listo para el store */
  private ApplyTurnResult applyCommand(UUID organization, UUID course, CopilotSession session, CopilotTurn turn,
      CopilotReply reply, CopilotPatchApplier.Result applied, boolean clearPending) {
    Instant now = clock.instant();
    ObjectNode meta = clearPending
        ? CopilotDraftJson.toJson(applied.draftMeta(), null, List.of())
        : CopilotDraftJson.toJson(applied.draftMeta(), session.draftMeta(),
            applied.caseRequests().stream().map(CopilotPatchOp.CaseRequest::targets).toList());
    CopilotTurn copilot = new CopilotTurn(UUID.randomUUID(), session.id(), organization, course, 0,
        CopilotAuthor.COPILOT, CopilotTurnKind.MESSAGE, reply.message(), CopilotDraftJson.opsToJson(reply.ops()),
        quickOptions(reply.quickOptions()), turn.focus(), CopilotTurnStatus.SUCCEEDED, null, null, null,
        reply.stageSuggestion() == null ? null : reply.stageSuggestion().name(), null, null, now, now);
    return new ApplyTurnResult(organization, course, session.id(), session.revision(), turn.id(), copilot,
        applied.bundleDraft(), meta, null, now);
  }

  // Pedidos de casos que quedaron pendientes en el borrador, más los que pidió este turno.
  private static List<Map<String, Integer>> pendingOf(CopilotSession session, CopilotPatchApplier.Result applied) {
    List<Map<String, Integer>> out = new ArrayList<>();
    for (JsonNode request : CopilotDraftJson.pendingCaseRequestsOf(session.draftMeta())) {
      Map<String, Integer> targets = new TreeMap<>();
      request.path("targets").fields().forEachRemaining(field -> targets.put(field.getKey(), field.getValue().asInt()));
      out.add(targets);
    }
    applied.caseRequests().forEach(request -> out.add(request.targets()));
    return out;
  }

  // Se encola solo si hay pedidos y el borrador ya aplicado los acepta (etapa CASES, cantidad, claves).
  private boolean canQueue(CopilotSession session, JsonNode bundle, List<Map<String, Integer>> pending) {
    return caseService != null && !pending.isEmpty() && caseService.canQueueGeneration(session, bundle, pending);
  }

  // Tras aplicar el turno, encola la generación de los casos pedidos. Si el encolado falla después de aplicar, el
  // turno de chat ya quedó respondido: el pedido se pierde y queda en el log (la validación previa lo hace raro).
  private String queued(CopilotSession session, JsonNode bundle, List<Map<String, Integer>> pending, boolean queue,
      CopilotTurn turn, long started) {
    if (queue) {
      try {
        caseService.queueGeneration(session, bundle, pending);
      } catch (RuntimeException rejected) {
        LOG.warn("Turno {} del copiloto: no se encoló la generación de casos ({})", turn.id(),
            rejected.getClass().getSimpleName());
      }
    }
    return succeeded(turn, started);
  }

  // Turno de generación o ensayo de casos: lo corre el ejecutor y su resultado cierra el turno.
  private String cases(CopilotSession session, CopilotTurn turn, long started) {
    if (!store.markRunning(turn.id(), PHASE_READING_CONTEXT, null)) {
      return result(STATUS_SKIPPED, turn.id(), null);
    }
    CopilotCaseRunner.Outcome outcome = caseRunner.run(session, turn);
    return outcome.succeeded() ? succeeded(turn, started) : fail(turn, outcome.errorCode(), started);
  }

  private List<HistoryTurn> history(UUID organization, UUID course, CopilotSession session, CopilotTurn current) {
    List<HistoryTurn> out = new ArrayList<>();
    for (CopilotTurn previous : store.recentTurns(organization, course, session.id(), limits.historyTurns() + 1)) {
      if (previous.id().equals(current.id()) || previous.text() == null) {
        continue;
      }
      out.add(new HistoryTurn(previous.author().name(), previous.text()));
    }
    return out;
  }

  private static CopilotFocus focusOf(CopilotTurn turn) {
    return turn.focus() == null ? null : CopilotFocus.parse(turn.focus());
  }

  private static Set<String> dimensionKeys(JsonNode bundle) {
    Set<String> keys = new HashSet<>();
    JsonNode dimensions = bundle.get("dimensions");
    if (dimensions != null && dimensions.isArray()) {
      for (JsonNode dimension : dimensions) {
        String key = dimension.path("key").asText(null);
        if (key != null && !key.isBlank()) {
          keys.add(key);
        }
      }
    }
    return keys;
  }

  private ArrayNode quickOptions(List<String> options) {
    var out = mapper.createArrayNode();
    options.forEach(out::add);
    return out;
  }

  private String succeeded(CopilotTurn turn, long started) {
    LOG.info("Turno {} del copiloto respondido en {} ms", turn.id(), clock.millis() - started);
    return result(STATUS_SUCCEEDED, turn.id(), null);
  }

  private String fail(CopilotTurn turn, String code, long started) {
    store.markFailed(turn.id(), code);
    LOG.warn("Turno {} del copiloto fallido: {} ({} ms)", turn.id(), code, clock.millis() - started);
    return result(STATUS_FAILED, turn.id(), code);
  }

  private String result(String status, UUID turnId, String errorCode) {
    ObjectNode node = mapper.createObjectNode();
    node.put("status", status);
    node.put("turn_id", turnId.toString());
    if (errorCode != null) {
      node.put("error_code", errorCode);
    }
    return node.toString();
  }

  private Payload read(String input) {
    try {
      return mapper.readValue(input, Payload.class);
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("La entrada del turno del copiloto no es válida", e);
    }
  }
}
