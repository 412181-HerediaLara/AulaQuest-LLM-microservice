package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationBundleDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Conflict;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.NotFound;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Validation;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Violation;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotCasesPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotBundleSkills;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStageRules;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.StageChecklist;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail.CaseItem;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContentRejected;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Entrega de la sesión del copiloto al servicio de calibración (operación 10).
 * Arma el bundle v2 desde el borrador, lo manda a
 * {@link CalibrationBundleDraftService#create} con una clave determinista,
 * escribe el ensayo de cada caso y deja la sesión en DONE con el id del
 * borrador. Todo va en una sola transacción: si algo falla no queda nada.
 */
@Service
public class CopilotHandoffService {

  /** Código de la sesión que ya no admite cambios (revisión vigente). */
  static final String REVISION_CONFLICT = "COPILOT_REVISION_CONFLICT";
  /** Código de la etapa incompleta. */
  static final String STAGE_INCOMPLETE = "COPILOT_STAGE_INCOMPLETE";
  /** Código del turno en curso. */
  static final String TURN_IN_PROGRESS = "COPILOT_TURN_IN_PROGRESS";
  /** Código de la sesión inexistente. */
  static final String SESSION_NOT_FOUND = "COPILOT_SESSION_NOT_FOUND";
  /** Campo de {@code draft_meta} con el borrador de calibración entregado. */
  public static final String CALIBRATION_DRAFT_ID = "calibration_draft_id";
  /** Prefijo de la clave de idempotencia de la entrega. */
  private static final String KEY_PREFIX = "copilot-handoff:";
  /** Procedencia de una nota que no declara la suya. */
  private static final String TEACHER = "TEACHER";
  /** Valor de {@code kind} de un bundle de desafío. */
  private static final String CHALLENGE = "CHALLENGE";
  /** Campo del bundle con la procedencia de las notas de un caso. */
  private static final String SCORE_SOURCE = "score_source";

  /** Sesiones del copiloto. */
  private final CopilotSessionService sessions;
  /** Persistencia de la sesión. */
  private final CopilotSessionStore store;
  /** Servicio B3: crea el borrador de calibración desde un bundle. */
  private final CalibrationBundleDraftService drafts;
  /** Golden sets del curso. */
  private final CourseGoldenSetService goldenSets;
  /** Reloj del sistema. */
  private final Clock clock;

  /**
   * @param sessionsParam sesiones del copiloto
   * @param storeParam persistencia de la sesión
   * @param draftsParam alta de borradores de calibración
   * @param goldenSetsParam golden sets del curso
   * @param clockParam reloj del sistema
   */
  public CopilotHandoffService(CopilotSessionService sessionsParam, CopilotSessionStore storeParam,
      CalibrationBundleDraftService draftsParam, CourseGoldenSetService goldenSetsParam, Clock clockParam) {
    this.sessions = sessionsParam;
    this.store = storeParam;
    this.drafts = draftsParam;
    this.goldenSets = goldenSetsParam;
    this.clock = clockParam;
  }

  /** Entrega la sesión; repetirla devuelve el mismo borrador.
   * @param courseId curso
   * @param sessionId sesión
   * @param revision revisión que vio el docente
   * @param actor docente
   * @return borrador de calibración creado */
  @Transactional
  public UUID handoff(UUID courseId, UUID sessionId, Long revision, CallerIdentity actor) {
    CopilotSession session = sessions.owned(courseId, sessionId, actor);
    if (session.stage() == CopilotStage.DONE) {
      return deliveredDraft(session);
    }
    if (session.stage() == CopilotStage.ABANDONED) {
      throw new NotFound(SESSION_NOT_FOUND, "La sesión fue abandonada");
    }
    if (session.isExpired(clock.instant())) {
      throw new CopilotException.Expired("La sesión venció");
    }
    requireRevision(session, revision);
    if (store.hasInFlightTurn(session.id())) {
      throw new Conflict(TURN_IN_PROGRESS, "Ya hay un turno en curso en la sesión");
    }
    requireComplete(session);
    JsonNode bundle = bundleOf(session);
    UUID key = UUID.nameUUIDFromBytes((KEY_PREFIX + session.id() + ":" + session.revision())
        .getBytes(StandardCharsets.UTF_8));
    var created = createDraft(courseId, key, bundle, actor);
    writeRehearsals(courseId, created.goldenSetVersionId(), session, actor);
    markDone(session, created.draftId());
    return created.draftId();
  }

  // Todo rechazo de B3 sale como bundle inválido (422 con la ruta). Los de
  // las skills, que B3 lanza con otras excepciones, quedan en /skills. Pasan
  // tal cual los 422 que B3 ya arma con su ruta (skill de catálogo sin
  // versión publicada) y la clave reutilizada (409).
  private CalibrationBundleDraftService.Created createDraft(UUID courseId, UUID key, JsonNode bundle,
      CallerIdentity actor) {
    try {
      return drafts.create(courseId, key, bundle, actor);
    } catch (SkillContentRejected rejected) {
      throw skillRejected(rejected.code(), "El contenido de una skill no es admitido (" + rejected.ruleCode() + ")",
          rejected);
    } catch (SkillManagementService.SkillRequestInvalidException invalid) {
      throw skillRejected("SKILL_REQUEST_INVALID", "Los datos de una skill no son válidos", invalid);
    } catch (SkillManagementService.SkillVersionConflictException conflict) {
      throw skillRejected("SKILL_VERSION_CONFLICT", "La skill ya existe", conflict);
    }
  }

  private static InvalidRubricBundleException skillRejected(String code, String message, RuntimeException cause) {
    InvalidRubricBundleException invalid = new InvalidRubricBundleException(InvalidRubricBundleException.INVALID,
        List.of(new BundleViolation("/skills", code, message)));
    invalid.initCause(cause);
    return invalid;
  }

  // Una sesión de desafío, por el alcance del borrador (set_scope puede
  // haberlo cambiado respecto del de la sesión).
  private static boolean isChallenge(CopilotSession session) {
    return CHALLENGE.equals(session.bundleDraft().path("kind").asText(null));
  }

  private static UUID deliveredDraft(CopilotSession session) {
    String id = session.draftMeta().path(CALIBRATION_DRAFT_ID).asText(null);
    if (id == null) {
      throw new IllegalStateException("La sesión " + session.id() + " está en DONE sin borrador de calibración");
    }
    return UUID.fromString(id);
  }

  private static void requireRevision(CopilotSession session, Long revision) {
    if (revision == null) {
      throw new Validation("Falta la revisión", "revision", "REQUIRED");
    }
    if (revision != session.revision()) {
      throw new Conflict(REVISION_CONFLICT, "La revisión cambió", session.revision());
    }
  }

  // La entrega exige la etapa SUMMARY con todo el checklist completo. Si falta
  // algo, la respuesta lleva los ítems que faltan, por etapa.
  private static void requireComplete(CopilotSession session) {
    boolean bundleValid = CopilotBundleCheck.check(session.bundleDraft()).valid();
    List<StageChecklist> checklist = CopilotStageRules.withPending(CopilotStageRules.evaluate(session.bundleDraft(),
        CopilotDraftJson.metaOf(session.draftMeta()), bundleValid,
        CopilotCasesPolicy.newCasesPolicy(session.draftMeta())), session.draftMeta());
    List<Violation> missing = new ArrayList<>();
    for (StageChecklist stage : checklist) {
      stage.items().stream().filter(item -> !item.done())
          .forEach(item -> missing.add(new Violation(stage.stage().name(), item.code().name())));
    }
    if (session.stage() != CopilotStage.SUMMARY || !missing.isEmpty()) {
      throw new Conflict(STAGE_INCOMPLETE, "La sesión no está lista para entregar", missing);
    }
  }

  // INHERIT solo existe en desafío: en un curso es un error de programación y
  // no se entrega nada.
  private static SkillsDecision skillsDecisionOf(CopilotSession session) {
    SkillsDecision decision = CopilotDraftJson.metaOf(session.draftMeta()).skillsDecision();
    if (decision == SkillsDecision.INHERIT && !isChallenge(session)) {
      throw new IllegalStateException("La sesión " + session.id()
          + " de curso tiene la decisión de skills INHERIT, que solo existe en desafío");
    }
    return decision;
  }

  // Bundle v2 del borrador. Skills según la decisión (INHERIT: la clave
  // ausente, rigen las del curso; USE: la lista elegida, que las reemplaza;
  // SKIP: ninguna). Un desafío que hereda la rúbrica va SIN dimensions: B3 toma
  // la de la calibración activa del curso (el borrador las lleva solo para
  // trabajar los casos). Cada caso lleva la procedencia de todas sus notas:
  // TARGET si es generado y nadie lo tocó, TEACHER si el docente la cambió (el
  // parche set_case_note la deja escrita); la que falte se toma como TEACHER.
  private static JsonNode bundleOf(CopilotSession session) {
    ObjectNode bundle = CopilotBundleSkills.forBundle(session.bundleDraft(), skillsDecisionOf(session));
    if (isChallenge(session) && !CopilotDraftJson.metaOf(session.draftMeta()).ownRubric()) {
      bundle.remove("dimensions");
      bundle.remove("teacher_prompt");
    }
    for (JsonNode golden : bundle.path("golden_cases")) {
      if (golden instanceof ObjectNode item) {
        ObjectNode sources = item.get(SCORE_SOURCE) instanceof ObjectNode existing
            ? existing : item.putObject(SCORE_SOURCE);
        item.path("reference_scores").fieldNames().forEachRemaining(key -> {
          if (!sources.hasNonNull(key)) {
            sources.put(key, TEACHER);
          }
        });
      }
    }
    return bundle;
  }

  // El bundle v2 no admite el ensayo: se escribe aparte, caso por caso, sobre
  // el golden set que acaba de crear B3. Solo el ensayo vigente (DONE). El resto
  // del caso se reenvía tal como quedó, para que la actualización no lo cambie.
  private void writeRehearsals(UUID courseId, UUID goldenSetVersionId, CopilotSession session,
      CallerIdentity actor) {
    Map<Integer, CaseStatus> rehearsals = new TreeMap<>();
    for (CaseStatus status : CopilotDraftJson.metaOf(session.draftMeta()).caseStatus()) {
      if (status.rehearsal() == RehearsalState.DONE && status.rehearsalScores() != null) {
        rehearsals.put(status.index(), status);
      }
    }
    if (rehearsals.isEmpty()) {
      return;
    }
    List<CaseItem> stored = goldenSets.get(courseId, goldenSetVersionId).cases().stream()
        .sorted(Comparator.comparingInt(CaseItem::order)).toList();
    rehearsals.forEach((index, status) -> {
      if (index >= 0 && index < stored.size()) {
        CaseItem item = stored.get(index);
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        new TreeMap<>(status.rehearsalScores()).forEach(node::put);
        goldenSets.updateCase(courseId, goldenSetVersionId, item.id(),
            new GoldenSetCaseInput(item.transcript(), item.challengeContext(), item.metadata(), item.author(),
                item.referenceScores(), item.scoreJustifications(), item.scoreSources(), node,
                status.teamRehearsal()), actor);
      }
    });
  }

  // Etapa DONE, borrador entregado en draft_meta y revisión + 1, juntos.
  private void markDone(CopilotSession session, UUID draftId) {
    ObjectNode meta = session.draftMeta().deepCopy();
    meta.put(CALIBRATION_DRAFT_ID, draftId.toString());
    var outcome = store.applyTurnResult(new CopilotSessionStore.ApplyTurnResult(session.organizationId(),
        session.courseCohortId(), session.id(), session.revision(), null, null, null, meta, CopilotStage.DONE,
        clock.instant()));
    if (outcome instanceof CopilotSessionStore.ApplyOutcome.RevisionConflict conflict) {
      throw new Conflict(REVISION_CONFLICT, "La revisión cambió", conflict.currentRevision());
    }
    if (outcome instanceof CopilotSessionStore.ApplyOutcome.NotFound) {
      throw new NotFound(SESSION_NOT_FOUND, "La sesión ya no existe");
    }
  }
}
