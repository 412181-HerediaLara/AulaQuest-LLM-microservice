package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringTask;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCases;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContextAssembler;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// Trabajo COPILOT_TURN de la cola (diseno-copiloto-k1.md §4 y §9). El modelo
// propone y CopilotChatDrafter valida (con un reintento); CopilotTurnSaver
// guarda. Sin propuesta válida el turno queda FAILED y el borrador no cambia.
// Nunca deja el turno en RUNNING: cada falla se cierra como FAILED con su
// código, sin reintento de la cola (gasta cuota; reintenta el docente con la
// misma clave). Solo registra ids, códigos y duraciones, nunca el prompt.
/**
 * Responde un turno de la sesión del copiloto de calibración. Los turnos de
 * casos (GENERATE_CASES y REHEARSE) los corre {@code CopilotCaseRunner}.
 */
public class CopilotTurnTask implements AuthoringTask {

  /** Código: el borrador no admite una respuesta válida tras el reintento. */
  public static final String INVALID_RESPONSE = "COPILOT_INVALID_RESPONSE";
  /** Código: la revisión cambió y el parche no se puede reaplicar. */
  public static final String REVISION_CONFLICT = "COPILOT_REVISION_CONFLICT";
  /** Código: presupuesto de IA agotado. */
  public static final String QUOTA_EXCEEDED = "COPILOT_QUOTA_EXCEEDED";
  /** Código: el curso no tiene IA habilitada. */
  public static final String AI_DISABLED = "COPILOT_AI_DISABLED";
  /** Código: el proveedor no respondió, venció, agotó el límite o vino vacío. */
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

  /** Registro de la clase, sin prompts ni texto del docente. */
  private static final Logger LOG = LoggerFactory.getLogger(CopilotTurnTask.class);

  /** Sesiones y turnos. */
  private final CopilotSessionStore store;
  /** Serializador JSON. */
  private final ObjectMapper mapper;
  /** Reloj del sistema. */
  private final Clock clock;
  /** Pide y valida la propuesta del modelo. */
  private final CopilotChatDrafter drafter;
  /** Guarda la propuesta y encola los casos del chat. */
  private final CopilotTurnSaver saver;
  /** Corre los turnos de casos; nulo solo en los tests de chat. */
  private final CopilotCaseRunner caseRunner;

  /**
   * @param modelParam modelo de la función CALIBRATION_COPILOT
   * @param storeParam sesiones y turnos
   * @param assemblerParam contexto del curso de cada turno
   * @param settingsParam topes del prompt y de salida
   * @param runtimeParam serializador JSON y reloj
   * @param casesParam casos; nulo en tests de chat
   */
  public CopilotTurnTask(EvaluatorAuthoringModelPort modelParam, CopilotSessionStore storeParam,
      CopilotContextAssembler assemblerParam, CopilotTurnSettings settingsParam, CopilotTurnRuntime runtimeParam,
      CopilotCases casesParam) {
    this.store = storeParam;
    this.mapper = runtimeParam.mapper();
    this.clock = runtimeParam.clock();
    this.drafter = new CopilotChatDrafter(modelParam, storeParam, assemblerParam, settingsParam,
        runtimeParam.rubrics());
    this.saver = new CopilotTurnSaver(storeParam, mapper, clock, serviceOf(casesParam));
    this.caseRunner = runnerOf(casesParam);
  }

  private static CopilotCaseRunner runnerOf(CopilotCases cases) {
    return cases == null ? null : cases.runner();
  }

  private static CopilotCaseService serviceOf(CopilotCases cases) {
    return cases == null ? null : cases.service();
  }

  /** {@inheritDoc} */
  @Override
  public AuthoringJobKind kind() {
    return AuthoringJobKind.COPILOT_TURN;
  }

  /** {@inheritDoc} El consumo es del copiloto, no del generador. */
  @Override
  public AiCallDomain domain() {
    return AiCallDomain.CALIBRATION_COPILOT;
  }

  // Entrada del trabajo: la sesión y el turno del docente que se responde.
  /**
   * @param sessionId sesión del copiloto
   * @param turnId turno del docente que se responde
   */
  record Payload(UUID sessionId, UUID turnId) {
  }

  // El runner ya fijó la organización y el curso (los de la atribución).
  /**
   * @param input JSON {@code {session_id, turn_id}}
   * @return JSON con {@code status} y el código si falló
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
    // El turno se guarda antes de encolar: si falta, la sesión se borró.
    if (session.isEmpty() || turn.isEmpty() || !turn.get().status().isInFlight()) {
      LOG.info("Turno {} del copiloto sin trabajo: ya terminó o no existe", payload.turnId());
      return result(STATUS_SKIPPED, payload.turnId(), null);
    }
    CopilotTurn current = turn.get();
    if (session.get().stage().isTerminal()) {
      return fail(current, SESSION_CLOSED, started);
    }
    try {
      return process(new CopilotTurnSaver.Ref(organization, course, session.get()), current, started);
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

  // Marca el turno en RUNNING y lo corre: casos por el ejecutor, chat por el
  // modelo. El resultado cierra el turno.
  private String process(CopilotTurnSaver.Ref ref, CopilotTurn turn, long started) {
    if (!store.markRunning(turn.id(), PHASE_READING_CONTEXT, null)) {
      return result(STATUS_SKIPPED, turn.id(), null);
    }
    CopilotTurnOutcome outcome = turn.kind() == CopilotTurnKind.GENERATE_CASES
        || turn.kind() == CopilotTurnKind.REHEARSE ? cases(ref.session(), turn) : chat(ref, turn);
    if (outcome.errorCode() != null) {
      return fail(turn, outcome.errorCode(), started);
    }
    return succeeded(turn, started);
  }

  private CopilotTurnOutcome cases(CopilotSession session, CopilotTurn turn) {
    CopilotCaseRunner.Outcome outcome = caseRunner.run(session, turn);
    return outcome.succeeded() ? CopilotTurnOutcome.APPLIED : CopilotTurnOutcome.failed(outcome.errorCode());
  }

  private CopilotTurnOutcome chat(CopilotTurnSaver.Ref ref, CopilotTurn turn) {
    return drafter.draft(ref.organization(), ref.course(), ref.session(), turn)
        .map(proposal -> saver.save(ref, turn, proposal))
        .orElseGet(() -> CopilotTurnOutcome.failed(INVALID_RESPONSE));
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
      JsonNode node = mapper.readTree(input);
      return new Payload(uuidOf(node, "session_id"), uuidOf(node, "turn_id"));
    } catch (JsonProcessingException | IllegalArgumentException e) {
      throw new IllegalArgumentException("La entrada del turno del copiloto no es válida", e);
    }
  }

  // Los campos del cable van en snake_case; el valor ausente queda en null.
  private static UUID uuidOf(JsonNode node, String field) {
    JsonNode value = node == null ? null : node.get(field);
    return value == null || value.isNull() ? null : UUID.fromString(value.asText());
  }
}
