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
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Casos de prueba nuevos para un pack publicado: crea el golden set preparado
 * para sus claves, lo publica y lanza la calibración en una transacción. Los
 * casos vienen a mano, de la IA de la plataforma o de una IA externa. */
@Service
@DetailedPromptEnabled
public class GoldenSetConfirmationService {
  /** Línea de base del borrador: la operación distingue la clave de la de un bundle. */
  static final String BASELINE = "{\"source\":\"rubric-authoring\",\"operation\":\"golden-set\"}";
  /** Largo máximo del nombre, el del golden set. */
  private static final int MAX_NAME = 160;
  /** Orígenes que admite la confirmación, para el mensaje de rechazo. */
  private static final String ALLOWED_ORIGINS = "MANUAL, AI_ASSISTED, EXTERNAL_AI";

  /** Packs de rúbrica del curso. */
  private final CourseRubricPackService packs;
  /** Golden sets del curso. */
  private final CourseGoldenSetService goldenSets;
  /** Borradores y corridas de calibración. */
  private final CalibrationDraftService calibrations;
  /** Confirmaciones anteriores por clave. */
  private final RubricConfirmationLookupPort confirmations;
  /** Si el curso puede gastar IA en calibrar. */
  private final CourseAiGuard aiGuard;

  /** Crea el servicio.
   * @param packsParam packs
   * @param goldenSetsParam golden sets
   * @param calibrationsParam calibración
   * @param confirmationsParam confirmaciones anteriores
   * @param aiGuardParam guarda de IA */
  public GoldenSetConfirmationService(CourseRubricPackService packsParam, CourseGoldenSetService goldenSetsParam,
      CalibrationDraftService calibrationsParam, RubricConfirmationLookupPort confirmationsParam,
      CourseAiGuard aiGuardParam) {
    this.packs = packsParam;
    this.goldenSets = goldenSetsParam;
    this.calibrations = calibrationsParam;
    this.confirmations = confirmationsParam;
    this.aiGuard = aiGuardParam;
  }

  /** La misma clave devuelve lo ya creado para el mismo pack.
   * @param request curso, pack, origen, nombre, casos y clave
   * @param actor docente, con su traza
   * @return golden set publicado y corrida; casos inválidos no crean nada */
  @Transactional
  public Confirmed confirm(Confirmation request, CallerIdentity actor) {
    return confirm(request, null, actor);
  }

  /** Igual que {@link #confirm(Confirmation, CallerIdentity)}, calibrando con el modelo elegido.
   * @param request curso, pack, origen, nombre, casos y clave
   * @param deploymentId modelo candidato elegido, o {@code null} para el del curso
   * @param actor docente, con su traza
   * @return golden set publicado y corrida; un modelo inválido no crea nada */
  @Transactional
  public Confirmed confirm(Confirmation request, UUID deploymentId, CallerIdentity actor) {
    UUID courseId = request.courseId();
    confirmations.lockKey(courseId, request.idempotencyKey());
    var previous = confirmations.findByIdempotencyKey(courseId, request.idempotencyKey());
    if (previous.isPresent()) {
      var run = previous.get();
      if (!run.goldenSetOnly() || !request.rubricVersionId().equals(run.rubricVersionId())) {
        throw new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED,
            "La clave ya se usó para otra corrida de calibración del curso");
      }
      ConfirmationReplay.requireSameModel(confirmations, run.runId(), deploymentId);
      return new Confirmed(run.goldenSetVersionId(), run.runId(), run.state());
    }
    if (deploymentId != null) {
      calibrations.requireCandidate(deploymentId);
    }
    String name = checkedForCourse(request);
    var pack = packs.get(courseId, request.rubricVersionId());
    if (!"PUBLISHED".equals(pack.state())) {
      throw CatalogCodes.resourceConflict(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED,
          "Solo una rúbrica publicada puede recibir casos de prueba nuevos", "rubricPack");
    }
    List<String> keys = pack.dimensions().stream().map(DimensionCustomInput::key).toList();
    var reader = new BundleReader();
    var cases = BundleCasesReader.read(reader, request.goldenCases(), keys);
    if (!reader.clean()) {
      throw new InvalidRubricBundleException(InvalidRubricBundleException.INVALID, reader.violations());
    }
    aiGuard.requireCalibration(courseId, AiCallDomain.PLATFORM);
    var goldenSet = goldenSets.createPreparedDraft(courseId, name,
        new CourseGoldenSetService.PreparedFor(pack.id(), keys), actor);
    BundleResources.cases(cases, keys, origin(request.origin()).name())
        .forEach(c -> goldenSets.addCase(courseId, goldenSet.id(), c, actor));
    goldenSets.publish(courseId, goldenSet.id(), actor);
    var draft = calibrations.create(courseId, null, BASELINE,
        new ResourceSelection(pack.id(), goldenSet.id(), null, List.of()), actor);
    var run = calibrations.startRun(courseId, draft.draftId(), request.idempotencyKey(), actor, deploymentId);
    return new Confirmed(goldenSet.id(), run.id(), run.state());
  }

  static RubricAuthoringOrigin origin(String value) {
    for (RubricAuthoringOrigin known : RubricAuthoringOrigin.values()) {
      if (known.name().equals(value)) {
        return known;
      }
    }
    throw CatalogCodes.unprocessable("El origen de los casos de prueba no es válido", "origin",
        CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("allowed", ALLOWED_ORIGINS));
  }

  // El curso admite los tres orígenes; el nombre se valida igual en ambos flujos.
  private static String checkedForCourse(Confirmation request) {
    origin(request.origin());
    return named(request);
  }

  // La plantilla institucional del admin admite los mismos tres orígenes.
  static String checked(Confirmation request) {
    return checkedForCourse(request);
  }

  private static String named(Confirmation request) {
    String name = request.name() == null ? "" : request.name().trim();
    if (name.isEmpty() || name.length() > MAX_NAME) {
      throw CatalogCodes.unprocessable("El nombre de los casos de prueba es obligatorio", "name",
          name.isEmpty() ? CatalogCodes.VALIDATION_REQUIRED : CatalogCodes.VALIDATION_TOO_LONG,
          Map.of("max", MAX_NAME));
    }
    return name;
  }

  /** @param courseId curso, de la ruta
   * @param rubricVersionId pack publicado, de la ruta
   * @param origin MANUAL, AI_ASSISTED o EXTERNAL_AI
   * @param name nombre del golden set
   * @param goldenCases casos sin validar
   * @param idempotencyKey clave del pedido */
  public record Confirmation(UUID courseId, UUID rubricVersionId, String origin, String name, JsonNode goldenCases,
      UUID idempotencyKey) { }

  /** Lo que dejó la confirmación.
   * @param goldenSetVersionId golden set publicado
   * @param calibrationRunId corrida encolada
   * @param state estado de la corrida */
  public record Confirmed(UUID goldenSetVersionId, UUID calibrationRunId, String state) { }
}
