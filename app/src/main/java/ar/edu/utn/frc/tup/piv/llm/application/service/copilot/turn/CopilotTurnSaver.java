package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyTurnResult;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotReply;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchApplier;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchOp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Guarda la respuesta del copiloto: aplica las operaciones directas, deja
 * como propuesta pendiente las de enfoque, criterios y skills, y encola los
 * pedidos de casos si el borrador los acepta.
 */
final class CopilotTurnSaver {

  /** Estado de una propuesta recién creada. */
  private static final String PENDING = "PENDING";
  /** Estado de una propuesta que una nueva reemplazó. */
  private static final String SUPERSEDED = "SUPERSEDED";
  /** Prefijo del foco que pide cambiar una propuesta. */
  private static final String PROPOSAL_FOCUS = "proposal:";
  /** Etapas que tienen propuestas pendientes, en orden. */
  private static final List<CopilotStage> PROPOSAL_STAGES =
      List.of(CopilotStage.FOCUS, CopilotStage.CRITERIA, CopilotStage.SKILLS);

  /** Registro de la clase, sin prompts ni texto del docente. */
  private static final Logger LOG = LoggerFactory.getLogger(CopilotTurnSaver.class);

  /** Sesiones y turnos. */
  private final CopilotSessionStore store;
  /** Serializador JSON. */
  private final ObjectMapper mapper;
  /** Reloj del sistema. */
  private final Clock clock;
  /** Encola la generación de casos del chat; nulo solo en tests de chat. */
  private final CopilotCaseService caseService;

  /**
   * @param storeParam sesiones y turnos
   * @param mapperParam serializador JSON
   * @param clockParam reloj del sistema
   * @param caseServiceParam encolador de casos, o nulo en tests de chat
   */
  CopilotTurnSaver(CopilotSessionStore storeParam, ObjectMapper mapperParam, Clock clockParam,
      CopilotCaseService caseServiceParam) {
    this.store = storeParam;
    this.mapper = mapperParam;
    this.clock = clockParam;
    this.caseService = caseServiceParam;
  }

  /**
   * Si la revisión cambió mientras el modelo pensaba, reaplica la propuesta una
   * vez sobre la sesión nueva.
   *
   * @param ref organización, curso y sesión leída al empezar
   * @param turn turno del docente que se responde
   * @param proposal propuesta validada del modelo
   * @return cómo terminó el turno
   */
  CopilotTurnOutcome save(Ref ref, CopilotTurn turn, CopilotProposal proposal) {
    CopilotSession session = ref.session();
    List<Map<String, Integer>> pending = pendingOf(session, proposal.applied());
    CopilotPatchApplier.Result direct = directOf(session, turn, proposal);
    if (direct.valid()) {
      boolean queue = canQueue(session, direct.bundleDraft(), pending);
      ApplyOutcome outcome = store.applyTurnResult(applyCommand(ref, turn, proposal, direct, queue));
      if (outcome instanceof ApplyOutcome.Applied) {
        return queued(session, direct.bundleDraft(), pending, queue, turn);
      }
      if (outcome instanceof ApplyOutcome.NotFound) {
        return CopilotTurnOutcome.failed(CopilotTurnTask.SESSION_CLOSED);
      }
    }
    LOG.info("Turno {} del copiloto: la revisión cambió mientras pensaba; se reaplica la propuesta", turn.id());
    return reapply(ref, turn, proposal, pending);
  }

  private CopilotTurnOutcome reapply(Ref ref, CopilotTurn turn, CopilotProposal proposal,
      List<Map<String, Integer>> pending) {
    Optional<CopilotSession> current = store.find(ref.organization(), ref.course(), ref.session().id());
    if (current.isEmpty()) {
      return CopilotTurnOutcome.failed(CopilotTurnTask.SESSION_CLOSED);
    }
    CopilotSession latest = current.get();
    if (!stillPending(latest, turn)) {
      return CopilotTurnOutcome.failed(CopilotTurnTask.REVISION_CONFLICT);
    }
    var full = CopilotPatchApplier.apply(latest.bundleDraft(), CopilotDraftJson.metaOf(latest.draftMeta()),
        proposal.reply().ops(), turnOf(turn, proposal));
    CopilotPatchApplier.Result direct = directOf(latest, turn, proposal);
    if (!full.valid() || !direct.valid()) {
      return CopilotTurnOutcome.failed(CopilotTurnTask.REVISION_CONFLICT);
    }
    boolean queue = canQueue(latest, direct.bundleDraft(), pending);
    ApplyOutcome retried = store.applyTurnResult(
        applyCommand(new Ref(ref.organization(), ref.course(), latest), turn, proposal, direct, queue));
    if (retried instanceof ApplyOutcome.Applied) {
      return queued(latest, direct.bundleDraft(), pending, queue, turn);
    }
    return CopilotTurnOutcome.failed(CopilotTurnTask.REVISION_CONFLICT);
  }

  /**
   * Dónde se guarda: la organización, el curso y la sesión sobre la que se
   * aplica la propuesta (su revisión es la esperada).
   *
   * @param organization organización de la sesión
   * @param course curso de la sesión
   * @param session sesión sobre la que se aplica
   */
  record Ref(UUID organization, UUID course, CopilotSession session) {
  }

  // Las operaciones directas se aplican al borrador; las de enfoque,
  // criterios y skills quedan pendientes y no cambian el bundle.
  private static CopilotPatchApplier.Result directOf(CopilotSession session, CopilotTurn turn,
      CopilotProposal proposal) {
    return CopilotPatchApplier.apply(session.bundleDraft(), CopilotDraftJson.metaOf(session.draftMeta()),
        CopilotPendingOps.direct(proposal.reply().ops(), session.stage()), turnOf(turn, proposal));
  }

  private static CopilotPatchApplier.Turn turnOf(CopilotTurn turn, CopilotProposal proposal) {
    return new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, proposal.focus(), turn.turnNo() + 1,
        proposal.skillRules(), proposal.inherited());
  }

  // Un pedido que cambia una propuesta solo sirve mientras esa propuesta siga
  // pendiente; un turno normal siempre puede guardarse.
  private static boolean stillPending(CopilotSession session, CopilotTurn turn) {
    Optional<String> id = proposalIdOf(turn);
    if (id.isEmpty()) {
      return true;
    }
    for (JsonNode proposal : session.draftMeta().path(CopilotDraftJson.PENDING_PROPOSALS)) {
      if (id.get().equals(proposal.path("id").asText()) && PENDING.equals(proposal.path("status").asText())) {
        return true;
      }
    }
    return false;
  }

  private static Optional<String> proposalIdOf(CopilotTurn turn) {
    if (turn.focus() == null || !turn.focus().startsWith(PROPOSAL_FOCUS)) {
      return Optional.empty();
    }
    return Optional.of(turn.focus().substring(PROPOSAL_FOCUS.length()));
  }

  // Cambio que se aplica en el store: respuesta, borrador directo y metadatos
  // con las propuestas de este turno. Con queue, los pedidos de casos se
  // encolan en este mismo cambio y se quitan de pending_case_requests.
  private ApplyTurnResult applyCommand(Ref ref, CopilotTurn turn, CopilotProposal proposal,
      CopilotPatchApplier.Result direct, boolean queue) {
    CopilotSession session = ref.session();
    CopilotReply reply = proposal.reply();
    Instant now = clock.instant();
    UUID copilotId = UUID.randomUUID();
    ObjectNode meta = CopilotDraftJson.toJson(direct.draftMeta(), session.draftMeta(),
        queue ? List.of() : direct.caseRequests().stream().map(CopilotPatchOp.CaseRequest::targets).toList());
    if (queue) {
      meta.putArray(CopilotDraftJson.PENDING_CASE_REQUESTS);
    }
    addProposals(meta, session.stage(), reply.ops(), copilotId, now);
    CopilotTurn copilot = new CopilotTurn(copilotId, session.id(), ref.organization(), ref.course(), 0,
        CopilotAuthor.COPILOT, CopilotTurnKind.MESSAGE, reply.message(), CopilotDraftJson.opsToJson(reply.ops()),
        quickOptions(reply.quickOptions()), turn.focus(), CopilotTurnStatus.SUCCEEDED, null, null, null,
        reply.stageSuggestion() == null ? null : reply.stageSuggestion().name(), null, null, now, now);
    return new ApplyTurnResult(ref.organization(), ref.course(), session.id(), session.revision(), turn.id(),
        copilot, direct.bundleDraft(), meta, null, now);
  }

  // Una propuesta por etapa con operaciones pendientes. La nueva reemplaza a la
  // pendiente de la misma etapa, que queda SUPERSEDED.
  private void addProposals(ObjectNode meta, CopilotStage current, List<CopilotPatchOp> ops, UUID copilotId,
      Instant now) {
    ArrayNode proposals = meta.withArray(CopilotDraftJson.PENDING_PROPOSALS);
    for (CopilotStage stage : PROPOSAL_STAGES) {
      List<CopilotPatchOp> group = ops.stream().filter(op -> CopilotPendingOps.stage(op, current) == stage).toList();
      if (group.isEmpty()) {
        continue;
      }
      for (JsonNode node : proposals) {
        if (stage.name().equals(node.path("stage").asText()) && PENDING.equals(node.path("status").asText())) {
          ((ObjectNode) node).put("status", SUPERSEDED);
        }
      }
      ObjectNode item = proposals.addObject();
      item.put("id", UUID.randomUUID().toString());
      item.put("stage", stage.name());
      item.put("turn_id", copilotId.toString());
      item.set("ops", CopilotDraftJson.opsToJson(group));
      item.put("created_at", now.toString());
      item.put("status", PENDING);
    }
  }

  // Pedidos de casos pendientes en el borrador, más los que pidió este turno.
  private static List<Map<String, Integer>> pendingOf(CopilotSession session, CopilotPatchApplier.Result applied) {
    List<Map<String, Integer>> out = new ArrayList<>();
    CopilotDraftJson.pendingCaseRequestsOf(session.draftMeta()).forEach(request -> out.add(targetsOf(request)));
    applied.caseRequests().forEach(request -> out.add(request.targets()));
    return out;
  }

  private static Map<String, Integer> targetsOf(JsonNode request) {
    Map<String, Integer> targets = new TreeMap<>();
    request.path("targets").fields().forEachRemaining(field -> targets.put(field.getKey(), field.getValue().asInt()));
    return targets;
  }

  // Se encola solo si hay pedidos y el borrador ya aplicado los acepta (etapa
  // CASES, cantidad, claves).
  private boolean canQueue(CopilotSession session, JsonNode bundle, List<Map<String, Integer>> pending) {
    return caseService != null && !pending.isEmpty() && caseService.canQueueGeneration(session, bundle, pending);
  }

  // Tras aplicar el turno, encola la generación de los casos pedidos. Si el
  // encolado falla, el turno de chat ya quedó respondido: el pedido se pierde y
  // queda en el log (la validación previa lo hace raro).
  private CopilotTurnOutcome queued(CopilotSession session, JsonNode bundle, List<Map<String, Integer>> pending,
      boolean queue, CopilotTurn turn) {
    if (queue) {
      try {
        caseService.queueGeneration(session, bundle, pending);
      } catch (RuntimeException rejected) {
        LOG.warn("Turno {} del copiloto: no se encoló la generación de casos ({})", turn.id(),
            rejected.getClass().getSimpleName());
      }
    }
    return CopilotTurnOutcome.APPLIED;
  }

  private ArrayNode quickOptions(List<String> options) {
    var out = mapper.createArrayNode();
    options.forEach(out::add);
    return out;
  }
}
