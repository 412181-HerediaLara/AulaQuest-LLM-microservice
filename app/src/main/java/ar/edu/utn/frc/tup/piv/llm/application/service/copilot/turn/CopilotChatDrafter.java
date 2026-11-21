package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotBundleCheck;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotCourseRubric;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotDelimiter;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotDraftAnchors;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContextAssembler;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotPromptBuilder;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotPromptBuilder.HistoryTurn;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotPromptLimits;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotReplyParser;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStageRules;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.StageChecklist;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotFocus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotInheritedRubric;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchApplier;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchOp;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotSkillRules;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pide la propuesta al modelo: arma contexto y prompt, valida y aplica el
 * parche, y con errores reintenta una vez con ellos en el prompt.
 */
final class CopilotChatDrafter {

  /** Intentos al modelo por turno: el primero y hasta dos reintentos con los errores. */
  static final int MAX_ATTEMPTS = 3;

  /** Etapas que abren con una propuesta: sin parche, la apertura es una violación. */
  private static final Set<CopilotStage> ANNOUNCES_PROPOSAL =
      EnumSet.of(CopilotStage.FOCUS, CopilotStage.CRITERIA, CopilotStage.SKILLS);

  /** Prefijo del foco que pide rehacer una propuesta pendiente. */
  private static final String PROPOSAL_FOCUS = "proposal:";

  /** Registro de la clase, sin prompts ni texto del docente. */
  private static final Logger LOG = LoggerFactory.getLogger(CopilotChatDrafter.class);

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
  /** Rúbrica que un desafío hereda del curso; nulo si no se administra. */
  private final CopilotCourseRubric courseRubric;

  /**
   * @param modelParam modelo de la función del copiloto
   * @param storeParam sesiones y turnos
   * @param assemblerParam contexto del curso
   * @param settingsParam topes del prompt y de la salida
   */
  CopilotChatDrafter(EvaluatorAuthoringModelPort modelParam, CopilotSessionStore storeParam,
      CopilotContextAssembler assemblerParam, CopilotTurnSettings settingsParam) {
    this(modelParam, storeParam, assemblerParam, settingsParam, null);
  }

  /**
   * @param modelParam modelo de la función del copiloto
   * @param storeParam sesiones y turnos
   * @param assemblerParam contexto del curso
   * @param settingsParam topes del prompt y de la salida
   * @param courseRubricParam rúbrica que un desafío hereda del curso, o nulo
   */
  CopilotChatDrafter(EvaluatorAuthoringModelPort modelParam, CopilotSessionStore storeParam,
      CopilotContextAssembler assemblerParam, CopilotTurnSettings settingsParam,
      CopilotCourseRubric courseRubricParam) {
    this.courseRubric = courseRubricParam;
    this.model = modelParam;
    this.store = storeParam;
    this.assembler = assemblerParam;
    this.prompts = new CopilotPromptBuilder(settingsParam.limits());
    this.limits = settingsParam.limits();
    this.maxOutputTokens = settingsParam.maxOutputTokens();
  }

  /**
   * @param organization organización de la sesión
   * @param course curso de la sesión
   * @param session sesión tal como se leyó
   * @param turn turno del docente que se responde
   * @return la propuesta válida, o vacío si el modelo no dio una en dos
   *     intentos
   */
  Optional<CopilotProposal> draft(UUID organization, UUID course, CopilotSession session, CopilotTurn turn) {
    CopilotContext context = assembler.assemble(course, session.challengeId(), session.ownerUserId(), turn.text(),
        session.bundleDraft());
    CopilotSkillRules skillRules = assembler.skillRules(session.ownerUserId());
    CopilotInheritedRubric inherited = courseRubric == null ? null : courseRubric.inheritable(course);
    Attempt attempt = new Attempt(session, turn, context, skillRules, inherited,
        history(organization, course, session, turn));
    List<CopilotPatchViolation> previousErrors = List.of();
    for (int number = 1; number <= MAX_ATTEMPTS; number++) {
      Step step = attempt.run(number, previousErrors);
      if (step.proposal() != null) {
        return Optional.of(step.proposal());
      }
      previousErrors = step.errors();
    }
    return Optional.empty();
  }

  // Misma regla que POST /stage, con las propuestas pendientes.
  private static boolean stageComplete(CopilotSession session, CopilotDraftMeta meta) {
    boolean bundleValid = CopilotBundleCheck.check(session.bundleDraft()).valid();
    List<StageChecklist> checklist = CopilotStageRules.withPending(CopilotStageRules.evaluate(
        session.bundleDraft(), meta, bundleValid, CopilotCasesPolicy.newCasesPolicy(session.draftMeta())),
        session.draftMeta());
    return checklist.stream().anyMatch(item -> item.stage() == session.stage() && item.complete());
  }

  /**
   * Resultado de un intento.
   * @param proposal la propuesta, o nulo
   * @param errors errores que se le dan al modelo en el reintento
   */
  private record Step(CopilotProposal proposal, List<CopilotPatchViolation> errors) {
  }

  /** Un turno en marcha: lo fijo de la sesión y del turno por intento. */
  private final class Attempt {
    /** Sesión leída. */
    private final CopilotSession session;
    /** Turno que se responde. */
    private final CopilotTurn turn;
    /** Contexto del curso. */
    private final CopilotContext context;
    /** Reglas con que se validan las skills del parche. */
    private final CopilotSkillRules skillRules;
    /** Rúbrica heredable del curso, o nulo. */
    private final CopilotInheritedRubric inherited;
    /** Si el desafío de la sesión tiene su calibración congelada. */
    private final boolean frozen;
    /** Turnos previos para el prompt. */
    private final List<HistoryTurn> history;
    /** Metadatos del borrador. */
    private final CopilotDraftMeta meta;
    /** Foco del turno, o nulo. */
    private final CopilotFocus focus;
    /** Claves de las dimensiones del borrador. */
    private final Set<String> dimensionKeys;
    /** Si el checklist da por completa la etapa (lo que habilita Continuar). */
    private final boolean stageComplete;

    Attempt(CopilotSession sessionParam, CopilotTurn turnParam, CopilotContext contextParam,
        CopilotSkillRules skillRulesParam, CopilotInheritedRubric inheritedParam, List<HistoryTurn> historyParam) {
      this.inherited = inheritedParam;
      this.frozen = courseRubric != null && sessionParam.challengeId() != null
          && courseRubric.frozen(sessionParam.courseCohortId(), sessionParam.challengeId());
      this.session = sessionParam;
      this.turn = turnParam;
      this.context = contextParam;
      this.skillRules = skillRulesParam;
      this.history = historyParam;
      this.meta = CopilotDraftJson.metaOf(sessionParam.draftMeta());
      this.focus = focusOf(turnParam);
      this.dimensionKeys = dimensionKeys(sessionParam.bundleDraft());
      this.stageComplete = stageComplete(sessionParam, this.meta);
    }

    Step run(int number, List<CopilotPatchViolation> previousErrors) {
      store.markRunning(turn.id(), CopilotTurnTask.PHASE_DRAFTING, null);
      String prompt = prompts.build(new CopilotPromptBuilder.Input(session.stage(), turn.focus(),
          session.bundleDraft(), meta, history, context, turn.text(), previousErrors, frozen, stageComplete));
      prompt += rehacer();
      ModelInvocationResult reply = model.ask(CopilotPromptBuilder.systemPrompt(), prompt, maxOutputTokens);
      if (reply == null || reply.text() == null || reply.text().isBlank()) {
        throw new InvalidModelResponseException("La respuesta del copiloto llegó vacía");
      }
      store.markRunning(turn.id(), CopilotTurnTask.PHASE_VALIDATING, null);
      var parsed = CopilotReplyParser.parse(reply.text(), dimensionKeys,
          CopilotDraftAnchors.of(session.bundleDraft()));
      if (!parsed.valid()) {
        return rejected(number, "respuesta inválida", parsed.violations());
      }
      List<CopilotPatchViolation> opening = openingViolations(parsed.reply().ops());
      if (!opening.isEmpty()) {
        return rejected(number, "apertura sin propuesta", opening);
      }
      var applied = CopilotPatchApplier.apply(session.bundleDraft(), meta, parsed.reply().ops(),
          new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, focus, turn.turnNo() + 1, skillRules, inherited));
      if (!applied.valid()) {
        return rejected(number, "el parche no se aplica", applied.violations());
      }
      // Lo que aplica directo se valida solo: lo de enfoque, criterios y skills
      // queda pendiente y no cambia el borrador.
      var direct = CopilotPatchApplier.apply(session.bundleDraft(), meta,
          CopilotPendingOps.direct(parsed.reply().ops(), session.stage()),
          new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, focus, turn.turnNo() + 1, skillRules, inherited));
      if (!direct.valid()) {
        return rejected(number, "el parche directo no se aplica", direct.violations());
      }
      return new Step(new CopilotProposal(parsed.reply(), applied, focus, skillRules, inherited), List.of());
    }

    // Registra el intento fallido con sus códigos y rutas (nunca el texto del
    // docente, el prompt ni la respuesta cruda) y devuelve el paso con los errores.
    private Step rejected(int number, String what, List<CopilotPatchViolation> violations) {
      LOG.info("Turno {} del copiloto: {} en el intento {} ({} errores: {})", turn.id(), what, number,
          violations.size(), codesOf(violations));
      return new Step(null, violations);
    }

    // Apertura de una etapa de enfoque, criterios o skills: anuncia una
    // propuesta, así que sin parche no alcanza, salvo que ya haya una pendiente
    // o la etapa esté completa.
    private List<CopilotPatchViolation> openingViolations(List<CopilotPatchOp> ops) {
      boolean opening = turn.kind() == CopilotTurnKind.STAGE_CHANGE;
      if (!opening || !ops.isEmpty() || !ANNOUNCES_PROPOSAL.contains(session.stage()) || stageComplete
          || hasPendingProposal(session)) {
        return List.of();
      }
      return List.of(new CopilotPatchViolation("/patch", CopilotPatchViolation.OPENING_WITHOUT_PROPOSAL,
          "La apertura de la etapa no trae la propuesta"));
    }

    private boolean hasPendingProposal(CopilotSession current) {
      for (JsonNode proposal : current.draftMeta().path(CopilotDraftJson.PENDING_PROPOSALS)) {
        if (current.stage().name().equals(proposal.path("stage").asText())
            && "PENDING".equals(proposal.path("status").asText())) {
          return true;
        }
      }
      return false;
    }

    // Con foco en una propuesta, el modelo ve cuál debe rehacer.
    private String rehacer() {
      if (turn.focus() == null || !turn.focus().startsWith(PROPOSAL_FOCUS)) {
        return "";
      }
      String id = turn.focus().substring(PROPOSAL_FOCUS.length());
      for (JsonNode pending : session.draftMeta().path(CopilotDraftJson.PENDING_PROPOSALS)) {
        if (id.equals(pending.path("id").asText()) && "PENDING".equals(pending.path("status").asText())) {
          return "\n" + CopilotDelimiter.block("propuesta_a_rehacer", pending.path("ops").toString());
        }
      }
      return "";
    }
  }

  // Solo los códigos y las rutas: nunca el texto, el prompt ni la respuesta.
  static String codesOf(List<CopilotPatchViolation> violations) {
    return violations.stream().map(v -> v.path() + " " + v.code()).collect(Collectors.joining(", "));
  }

  private List<HistoryTurn> history(UUID organization, UUID course, CopilotSession session, CopilotTurn current) {
    return store.recentTurns(organization, course, session.id(), limits.historyTurns() + 1).stream()
        .filter(previous -> !previous.id().equals(current.id()) && previous.text() != null)
        .map(previous -> new HistoryTurn(previous.author().name(), previous.text()))
        .toList();
  }

  private static CopilotFocus focusOf(CopilotTurn turn) {
    if (turn.focus() == null || turn.focus().startsWith(PROPOSAL_FOCUS)) {
      return null;
    }
    return CopilotFocus.parse(turn.focus());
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
}
