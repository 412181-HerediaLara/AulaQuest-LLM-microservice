package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricConfirmationLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Confirma un bundle (modos A, C y a mano): crea y publica golden set y
 * rúbrica (nueva o versión siguiente), aprueba el user prompt si hay y lanza la
 * calibración, todo en una transacción. Si algo falla no queda nada a medias. */
@Service
@DetailedPromptEnabled
public class RubricBundleConfirmationService {
  /** Línea de base mínima del borrador de calibración: la selección va aparte. */
  static final String BASELINE = "{\"source\":\"rubric-authoring\"}";
  /** Largo máximo del nombre, el del pack. */
  private static final int MAX_NAME = 30;

  /** Packs de rúbrica del curso. */
  private final CourseRubricPackService packs;
  /** Golden sets del curso. */
  private final CourseGoldenSetService goldenSets;
  /** Aprobación del user prompt como prompt detallado. */
  private final BundlePromptApprover prompts;
  /** Borradores y corridas de calibración. */
  private final CalibrationDraftService calibrations;
  /** Confirmaciones anteriores por clave. */
  private final RubricConfirmationLookupPort confirmations;
  /** Bloqueo de pedidos asistidos. */
  private final AuthoringLockService locks;
  /** Si el curso puede gastar IA en calibrar. */
  private final CourseAiGuard aiGuard;

  /** @param packsParam packs
   * @param goldenSetsParam golden sets
   * @param promptsParam aprobación del prompt
   * @param calibrationsParam calibración
   * @param confirmationsParam confirmaciones anteriores
   * @param guards guardas de IA y bloqueo */
  public RubricBundleConfirmationService(CourseRubricPackService packsParam, CourseGoldenSetService goldenSetsParam,
      BundlePromptApprover promptsParam, CalibrationDraftService calibrationsParam,
      RubricConfirmationLookupPort confirmationsParam, Guards guards) {
    this.packs = packsParam;
    this.goldenSets = goldenSetsParam;
    this.prompts = promptsParam;
    this.calibrations = calibrationsParam;
    this.confirmations = confirmationsParam;
    this.aiGuard = guards.aiGuard();
    this.locks = guards.locks();
  }

  /** La misma clave devuelve lo que ya se creó; si no, crea todo de una vez.
   * Pedidos simultáneos con la misma clave se atienden de a uno.
   * @param request curso, origen, nombre, prompt, bundle y clave
   * @param actor docente, con su traza
   * @return rúbrica, golden set y corrida; un bundle inválido no crea nada */
  @Transactional
  public Confirmed confirm(Confirmation request, CallerIdentity actor) {
    return confirm(request, null, actor);
  }

  /** Igual que {@link #confirm(Confirmation, CallerIdentity)}, calibrando con el modelo elegido.
   * @param request curso, origen, nombre, prompt, bundle y clave
   * @param deploymentId modelo candidato elegido, o {@code null} para el del curso
   * @param actor docente, con su traza
   * @return rúbrica, golden set y corrida; un modelo inválido no crea nada */
  @Transactional
  public Confirmed confirm(Confirmation request, UUID deploymentId, CallerIdentity actor) {
    confirmations.lockKey(request.courseId(), request.idempotencyKey());
    var previous = confirmations.findByIdempotencyKey(request.courseId(), request.idempotencyKey());
    if (previous.isPresent()) {
      var run = previous.get();
      if (!run.fromConfirmation() || run.goldenSetOnly()) {
        throw new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED,
            "La clave ya se usó para otra corrida de calibración del curso");
      }
      return new Confirmed(run.rubricVersionId(), run.goldenSetVersionId(), run.runId(), run.state());
    }
    if (deploymentId != null) {
      calibrations.requireCandidate(deploymentId);
    }
    if (RubricAuthoringOrigin.AI_ASSISTED.name().equals(request.origin())) {
      locks.requireUnblocked(new AuthoringJob.Owner(request.courseId(), actor.delegatedUserId()));
    }
    Checked checked = check(request);
    aiGuard.requireCalibration(request.courseId(), AiCallDomain.PLATFORM);
    UUID courseId = request.courseId();
    RubricBundle bundle = checked.bundle();
    var saved = BundlePacks.save(new BundlePacks.Stores(packs, goldenSets), courseId,
        new BundlePacks.Content(checked.name(), request.target().baseRubricVersionId(), bundle), actor);
    var pack = saved.pack();
    var goldenSet = goldenSets.createPreparedDraft(courseId, saved.goldenSetName(),
        new CourseGoldenSetService.PreparedFor(pack.id(), bundle.keys()), actor);
    BundleResources.cases(bundle).forEach(c -> goldenSets.addCase(courseId, goldenSet.id(), c, actor));
    goldenSets.publish(courseId, goldenSet.id(), actor);
    if (checked.prompt() != null) {
      prompts.approve(courseId, pack.id(), checked.prompt(), bundle, actor);
    }
    packs.publish(courseId, pack.id(), goldenSet.id(), actor);
    var draft = calibrations.create(courseId, null, BASELINE,
        new ResourceSelection(pack.id(), goldenSet.id(), null, List.of()), actor);
    var run = calibrations.startRun(courseId, draft.draftId(), request.idempotencyKey(), actor, deploymentId);
    return new Confirmed(pack.id(), goldenSet.id(), run.id(), run.state());
  }

  /** Guardas que se revisan antes de confirmar.
   * @param aiGuard guarda de IA
   * @param locks bloqueo de pedidos asistidos */
  @org.springframework.stereotype.Component
  @DetailedPromptEnabled
  public record Guards(CourseAiGuard aiGuard, AuthoringLockService locks) { }

  static Checked check(Confirmation request) {
    RubricAuthoringOrigin origin;
    String name;
    String prompt;
    try {
      origin = RubricAuthoringOrigin.valueOf(request.origin() == null ? "" : request.origin());
      name = name(request.target());
      prompt = prompt(origin, request.userPrompt());
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable(invalid);
    }
    String generator = origin == RubricAuthoringOrigin.MANUAL ? null : UserPromptBuilder.TEMPLATE_VERSION;
    RubricBundle bundle = RubricBundleValidator.validate(request.bundle(),
        new RubricBundle.Provenance(origin, generator, null));
    return new Checked(name, prompt, bundle);
  }

  // Con base el nombre es optativo: queda el de la familia.
  private static String name(Target target) {
    String name = target == null || target.rubricName() == null ? "" : target.rubricName().trim();
    if (name.isEmpty() && target != null && target.baseRubricVersionId() != null) {
      return null;
    }
    boolean isNewFamily = target == null || target.baseRubricVersionId() == null;
    if (name.isEmpty() || isNewFamily && name.length() > MAX_NAME) {
      throw new IllegalArgumentException("rubric_name must have 1 to 30 characters");
    }
    return name;
  }

  // A mano el user prompt es optativo; sin él no se aprueba prompt detallado.
  private static String prompt(RubricAuthoringOrigin origin, String prompt) {
    if (origin == RubricAuthoringOrigin.MANUAL && (prompt == null || prompt.isBlank())) {
      return null;
    }
    return UserPromptBuilder.accepted(prompt);
  }

  /** @param courseId curso, de la ruta
   * @param origin AI_ASSISTED, EXTERNAL_AI o MANUAL
   * @param target nombre y versión base
   * @param userPrompt user prompt aceptado; optativo a mano
   * @param bundle bundle revisado, sin validar
   * @param idempotencyKey clave del pedido */
  public record Confirmation(UUID courseId, String origin, Target target, String userPrompt, JsonNode bundle,
      UUID idempotencyKey) { }

  /** Dónde se guarda la rúbrica: familia nueva o versión siguiente.
   * @param rubricName nombre de la rúbrica nueva; optativo con base
   * @param baseRubricVersionId versión publicada de la que sale la siguiente */
  public record Target(String rubricName, UUID baseRubricVersionId) { }

  /** Lo que dejó la confirmación.
   * @param rubricVersionId rúbrica publicada
   * @param goldenSetVersionId golden set publicado
   * @param calibrationRunId corrida encolada
   * @param state estado de la corrida */
  public record Confirmed(UUID rubricVersionId, UUID goldenSetVersionId, UUID calibrationRunId, String state) { }

  /** @param name nombre recortado, o {@code null} con base
   * @param prompt user prompt aceptado, o {@code null}
   * @param bundle bundle validado */
  record Checked(String name, String prompt, RubricBundle bundle) { }
}
