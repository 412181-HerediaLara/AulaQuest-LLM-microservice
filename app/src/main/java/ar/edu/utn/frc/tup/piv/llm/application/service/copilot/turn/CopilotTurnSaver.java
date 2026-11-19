package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyTurnResult;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotReply;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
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
 * Guarda la propuesta del copiloto: aplica el parche en el store y, si el
 * borrador acepta los pedidos de casos del chat, encola su generación.
 */
final class CopilotTurnSaver {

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

  // Si la revisión cambió mientras el modelo pensaba, reaplica el parche una
  // vez sobre la sesión nueva.
  /**
   * @param ref organización, curso y sesión leída al empezar
   * @param turn turno del docente que se responde
   * @param proposal propuesta validada del modelo
   * @return cómo terminó el turno
   */
  CopilotTurnOutcome save(Ref ref, CopilotTurn turn, CopilotProposal proposal) {
    CopilotSession session = ref.session();
    List<Map<String, Integer>> pending = pendingOf(session, proposal.applied());
    boolean queue = canQueue(session, proposal.applied().bundleDraft(), pending);
    ApplyOutcome outcome = store.applyTurnResult(
        applyCommand(ref, turn, proposal.reply(), proposal.applied(), queue));
    if (outcome instanceof ApplyOutcome.Applied) {
      return queued(session, proposal.applied().bundleDraft(), pending, queue, turn);
    }
    if (outcome instanceof ApplyOutcome.NotFound) {
      return CopilotTurnOutcome.failed(CopilotTurnTask.SESSION_CLOSED);
    }
    LOG.info("Turno {} del copiloto: la revisión cambió mientras pensaba; se reaplica el parche", turn.id());
    return reapply(ref, turn, proposal, pending);
  }

  private CopilotTurnOutcome reapply(Ref ref, CopilotTurn turn, CopilotProposal proposal,
      List<Map<String, Integer>> pending) {
    Optional<CopilotSession> current = store.find(ref.organization(), ref.course(), ref.session().id());
    if (current.isEmpty()) {
      return CopilotTurnOutcome.failed(CopilotTurnTask.SESSION_CLOSED);
    }
    var again = CopilotPatchApplier.apply(current.get().bundleDraft(),
        CopilotDraftJson.metaOf(current.get().draftMeta()), proposal.reply().ops(),
        new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, proposal.focus(), turn.turnNo() + 1,
            proposal.skillRules(), proposal.inherited()));
    if (!again.valid()) {
      return CopilotTurnOutcome.failed(CopilotTurnTask.REVISION_CONFLICT);
    }
    boolean queueAgain = canQueue(current.get(), again.bundleDraft(), pending);
    Ref latest = new Ref(ref.organization(), ref.course(), current.get());
    ApplyOutcome retried = store.applyTurnResult(applyCommand(latest, turn, proposal.reply(), again, queueAgain));
    if (retried instanceof ApplyOutcome.Applied) {
      return queued(current.get(), again.bundleDraft(), pending, queueAgain, turn);
    }
    return CopilotTurnOutcome.failed(CopilotTurnTask.REVISION_CONFLICT);
  }

  /**
   * Dónde se guarda: la organización, el curso y la sesión sobre la que se
   * aplica el parche (su revisión es la esperada).
   *
   * @param organization organización de la sesión
   * @param course curso de la sesión
   * @param session sesión sobre la que se aplica
   */
  record Ref(UUID organization, UUID course, CopilotSession session) {
  }

  // Cambio que se aplica en el store: respuesta del copiloto, borrador y
  // metadatos nuevos. Con clearPending, los pedidos de casos se encolan en este
  // mismo cambio y se quitan de pending_case_requests; si no, quedan pendientes.
  private ApplyTurnResult applyCommand(Ref ref, CopilotTurn turn, CopilotReply reply,
      CopilotPatchApplier.Result applied, boolean clearPending) {
    CopilotSession session = ref.session();
    Instant now = clock.instant();
    ObjectNode meta = CopilotCasesPolicy.keepCasesPolicy(clearPending
        ? CopilotDraftJson.toJson(applied.draftMeta(), null, List.of())
        : CopilotDraftJson.toJson(applied.draftMeta(), session.draftMeta(),
            applied.caseRequests().stream().map(CopilotPatchOp.CaseRequest::targets).toList()),
        session.draftMeta());
    CopilotTurn copilot = new CopilotTurn(UUID.randomUUID(), session.id(), ref.organization(), ref.course(), 0,
        CopilotAuthor.COPILOT, CopilotTurnKind.MESSAGE, reply.message(), CopilotDraftJson.opsToJson(reply.ops()),
        quickOptions(reply.quickOptions()), turn.focus(), CopilotTurnStatus.SUCCEEDED, null, null, null,
        reply.stageSuggestion() == null ? null : reply.stageSuggestion().name(), null, null, now, now);
    return new ApplyTurnResult(ref.organization(), ref.course(), session.id(), session.revision(), turn.id(),
        copilot, applied.bundleDraft(), meta, null, now);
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
