package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricConfirmationLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricDetailedPromptPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Confirma un bundle (modos A y C): crea y publica golden set y rúbrica,
 * aprueba el user prompt como prompt detallado y lanza la calibración, todo en
 * una transacción. Si algo falla no queda nada a medias. */
@Service
@DetailedPromptEnabled
public class RubricBundleConfirmationService {
  /** Línea de base mínima del borrador de calibración: la selección va aparte. */
  static final String BASELINE = "{\"source\":\"rubric-authoring\"}";
  /** Largo máximo del nombre, el del pack. */
  private static final int MAX_NAME = 160;

  /** Packs de rúbrica del curso. */
  private final CourseRubricPackService packs;
  /** Golden sets del curso. */
  private final CourseGoldenSetService goldenSets;
  /** Prompt detallado del pack en borrador. */
  private final RubricDetailedPromptPort prompts;
  /** Borradores y corridas de calibración. */
  private final CalibrationDraftService calibrations;
  /** Confirmaciones anteriores por clave. */
  private final RubricConfirmationLookupPort confirmations;
  /** Si el curso puede gastar IA en calibrar. */
  private final CourseAiGuard aiGuard;

  /** @param packsParam packs de rúbrica
   * @param goldenSetsParam golden sets
   * @param promptsParam prompt detallado
   * @param calibrationsParam calibración del curso
   * @param confirmationsParam confirmaciones anteriores
   * @param aiGuardParam guarda de IA del curso */
  public RubricBundleConfirmationService(CourseRubricPackService packsParam, CourseGoldenSetService goldenSetsParam,
      RubricDetailedPromptPort promptsParam, CalibrationDraftService calibrationsParam,
      RubricConfirmationLookupPort confirmationsParam, CourseAiGuard aiGuardParam) {
    this.packs = packsParam;
    this.goldenSets = goldenSetsParam;
    this.prompts = promptsParam;
    this.calibrations = calibrationsParam;
    this.confirmations = confirmationsParam;
    this.aiGuard = aiGuardParam;
  }

  /** La misma clave devuelve lo que ya se creó; si no, crea todo de una vez.
   * @param request curso, origen, nombre, prompt, bundle y clave
   * @param actor docente, con su traza
   * @return rúbrica, golden set y corrida; un bundle inválido no crea nada */
  @Transactional
  public Confirmed confirm(Confirmation request, CallerIdentity actor) {
    var previous = confirmations.findByIdempotencyKey(request.courseId(), request.idempotencyKey());
    if (previous.isPresent()) {
      var run = previous.get();
      return new Confirmed(run.rubricVersionId(), run.goldenSetVersionId(), run.runId(), run.state());
    }
    Checked checked = check(request);
    aiGuard.requireCalibration(request.courseId(), AiCallDomain.PLATFORM);
    UUID courseId = request.courseId();
    RubricBundle bundle = checked.bundle();
    var pack = packs.create(courseId, BundleResources.pack(checked.name(), bundle), actor);
    var goldenSet = goldenSets.createPreparedDraft(courseId, checked.name(),
        new CourseGoldenSetService.PreparedFor(pack.id(), bundle.keys()), actor);
    BundleResources.cases(bundle).forEach(c -> goldenSets.addCase(courseId, goldenSet.id(), c, actor));
    goldenSets.publish(courseId, goldenSet.id(), actor);
    approvePrompt(courseId, pack.id(), checked, actor);
    packs.publish(courseId, pack.id(), goldenSet.id(), actor);
    var draft = calibrations.create(courseId, null, BASELINE,
        new ResourceSelection(pack.id(), goldenSet.id(), null, List.of()), actor);
    var run = calibrations.startRun(courseId, draft.draftId(), request.idempotencyKey(), actor);
    return new Confirmed(pack.id(), goldenSet.id(), run.id(), run.state());
  }

  private static Checked check(Confirmation request) {
    RubricAuthoringOrigin origin;
    String name;
    String prompt;
    try {
      origin = RubricAuthoringOrigin.valueOf(request.origin() == null ? "" : request.origin());
      name = request.rubricName() == null ? "" : request.rubricName().trim();
      if (name.isEmpty() || name.length() > MAX_NAME) {
        throw new IllegalArgumentException("rubric_name must have 1 to 160 characters");
      }
      prompt = UserPromptBuilder.accepted(request.userPrompt());
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable(invalid);
    }
    RubricBundle bundle = RubricBundleValidator.validate(request.bundle(),
        new RubricBundle.Provenance(origin, UserPromptBuilder.TEMPLATE_VERSION, null));
    return new Checked(name, prompt, bundle);
  }

  private void approvePrompt(UUID courseId, UUID packId, Checked checked, CallerIdentity actor) {
    List<DimensionDraft> drafts = checked.bundle().dimensions().stream()
        .map(d -> new DimensionDraft(d.key(), d.name(), d.weight(), d.description())).toList();
    String origin = UserPromptBuilder.untouched(checked.prompt(), drafts, checked.bundle().goldenCases().size())
        ? ApprovedDetailedPrompt.GENERATED : ApprovedDetailedPrompt.EDITED;
    var approved = new ApprovedDetailedPrompt(packId, checked.prompt(), origin, UserPromptBuilder.TEMPLATE_VERSION,
        new ApprovedDetailedPrompt.Approval(actor.delegatedUserId(), Instant.now()));
    if (!prompts.approve(courseId, approved)) {
      throw CatalogCodes.resourceConflict(CatalogCodes.LLM_RESOURCE_NOT_DRAFT,
          "La rúbrica dejó de estar en borrador", "rubric");
    }
  }

  /** @param courseId curso, de la ruta
   * @param origin AI_ASSISTED o EXTERNAL_AI
   * @param rubricName nombre de la rúbrica y del golden set
   * @param userPrompt user prompt aceptado
   * @param bundle bundle revisado, sin validar
   * @param idempotencyKey clave del pedido */
  public record Confirmation(UUID courseId, String origin, String rubricName, String userPrompt, JsonNode bundle,
      UUID idempotencyKey) { }

  /** @param rubricVersionId rúbrica publicada
   * @param goldenSetVersionId golden set publicado
   * @param calibrationRunId corrida encolada
   * @param state estado de la corrida */
  public record Confirmed(UUID rubricVersionId, UUID goldenSetVersionId, UUID calibrationRunId, String state) { }

  /** @param name nombre recortado
   * @param prompt user prompt aceptado
   * @param bundle bundle validado */
  private record Checked(String name, String prompt, RubricBundle bundle) { }
}
