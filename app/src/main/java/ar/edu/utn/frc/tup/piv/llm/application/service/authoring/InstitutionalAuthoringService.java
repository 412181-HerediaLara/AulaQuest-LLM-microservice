package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricConfirmationLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PlatformGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PlatformAuthoringScope;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lo que arma el admin para toda la plataforma, en una transacción: plantilla
 * institucional publicada, golden set institucional preparado para ella y
 * corrida con el modelo candidato. El perfil institucional pasa a ese par
 * recién cuando la corrida termina bien. */
@Service
@DetailedPromptEnabled
public class InstitutionalAuthoringService {
  /** Número de la primera versión de una plantilla. */
  private static final int FIRST_VERSION = 1;
  /** Largo máximo del nombre de un golden set. */
  private static final int MAX_GOLDEN_SET_NAME = 160;
  /** Mensaje de una clave usada para otra cosa. */
  private static final String KEY_REUSED = "La clave ya se usó para otra corrida institucional";

  /** Plantillas institucionales. */
  private final InstitutionalRubricPort rubrics;
  /** Golden sets institucionales. */
  private final PlatformGoldenSetService goldenSets;
  /** Perfil y corridas institucionales. */
  private final InstitutionalCalibrationPort calibration;
  /** Serializa pedidos con la misma clave. */
  private final RubricConfirmationLookupPort keys;
  /** Bloqueo de pedidos asistidos. */
  private final AuthoringLockService locks;
  /** Reloj de la aprobación del prompt. */
  private final Clock clock;

  /** @param rubricsParam plantillas institucionales
   * @param goldenSetsParam golden sets institucionales
   * @param calibrationParam perfil y corridas
   * @param keysParam bloqueo por clave
   * @param locksParam bloqueo de pedidos asistidos
   * @param clockParam reloj del servicio */
  public InstitutionalAuthoringService(InstitutionalRubricPort rubricsParam, PlatformGoldenSetService goldenSetsParam,
      InstitutionalCalibrationPort calibrationParam, RubricConfirmationLookupPort keysParam,
      AuthoringLockService locksParam, Clock clockParam) {
    this.rubrics = rubricsParam;
    this.goldenSets = goldenSetsParam;
    this.calibration = calibrationParam;
    this.keys = keysParam;
    this.locks = locksParam;
    this.clock = clockParam;
  }

  /** La misma clave devuelve lo ya creado; si no, crea todo de una vez.
   * @param request origen, nombre, base, prompt, bundle y clave
   * @param deploymentId modelo elegido, o {@code null}: el global
   * @param actor admin, con su traza
   * @return plantilla, golden set y corrida; un bundle inválido no crea nada */
  @Transactional
  public RubricBundleConfirmationService.Confirmed confirmBundle(RubricBundleConfirmationService.Confirmation request,
      UUID deploymentId, CallerIdentity actor) {
    keys.lockKey(PlatformAuthoringScope.ID, request.idempotencyKey());
    var previous = calibration.findByKey(request.idempotencyKey());
    if (previous.isPresent()) {
      var again = RubricBundleConfirmationService.check(request);
      requireSameRequest(request.idempotencyKey(), previous.get(), bundleHash(request, again), deploymentId);
      return replay(previous.get(), again.bundle().keys(), isNewFamily(request.target()) ? again.name() : null);
    }
    if (RubricAuthoringOrigin.AI_ASSISTED.name().equals(request.origin())) {
      locks.requireUnblocked(new AuthoringJob.Owner(PlatformAuthoringScope.ID, actor.delegatedUserId()));
    }
    var checked = RubricBundleConfirmationService.check(request);
    calibration.requireCandidate(deploymentId);
    var bundle = checked.bundle();
    var detailed = detailed(request.origin(), checked);
    var content = new InstitutionalRubricPort.Content(checked.name(), checked.prompt(),
        BundleResources.pack(checked.name(), bundle).dimensions(), detailed);
    var saved = save(request.target(), content, actor);
    var run = calibrate(new Prepared(saved.id(), bundle.keys(), goldenSetName(saved),
        withModel(bundleHash(request, checked), deploymentId)),
        BundleResources.cases(bundle), new RunRequest(request.idempotencyKey(), deploymentId), actor);
    return new RubricBundleConfirmationService.Confirmed(saved.id(), run.goldenSetVersionId(), run.id(), run.state());
  }

  /** Repite lo creado con la misma clave, salvo otra plantilla.
   * @param run corrida que dejó la clave
   * @param requestedKeys claves de las dimensiones del pedido
   * @param requestedName nombre si crea una familia nueva; si no, null
   * @return lo creado la primera vez */
  private RubricBundleConfirmationService.Confirmed replay(InstitutionalCalibrationPort.StartedRun run,
      List<String> requestedKeys, String requestedName) {
    boolean sameKeys = rubrics.publishedKeys(run.rubricVersionId()).filter(requestedKeys::equals).isPresent();
    boolean sameName = requestedName == null
        || rubrics.publishedName(run.rubricVersionId()).filter(requestedName::equals).isPresent();
    if (!sameKeys || !sameName) {
      throw new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED, KEY_REUSED);
    }
    return new RubricBundleConfirmationService.Confirmed(run.rubricVersionId(), run.goldenSetVersionId(), run.id(),
        run.state());
  }

  /** Casos nuevos para la plantilla del perfil vigente o, si no se aprobó,
   * la de la última corrida.
   * @param request plantilla, origen, nombre, casos y clave
   * @param deploymentId modelo elegido, o {@code null}: el global
   * @param actor admin, con su traza
   * @return golden set y corrida; casos inválidos no crean nada */
  @Transactional
  public GoldenSetConfirmationService.Confirmed confirmGoldenSet(GoldenSetConfirmationService.Confirmation request,
      UUID deploymentId, CallerIdentity actor) {
    keys.lockKey(PlatformAuthoringScope.ID, request.idempotencyKey());
    String name = GoldenSetConfirmationService.checked(request);
    String baseHash = InstitutionalRequestFingerprint.of("cases", request.rubricVersionId(), request.origin(),
        name, request.goldenCases());
    var previous = calibration.findByKey(request.idempotencyKey());
    if (previous.isPresent()) {
      var run = previous.get();
      if (!request.rubricVersionId().equals(run.rubricVersionId())) {
        throw new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED, KEY_REUSED);
      }
      requireSameRequest(request.idempotencyKey(), run, baseHash, deploymentId);
      return new GoldenSetConfirmationService.Confirmed(run.goldenSetVersionId(), run.id(), run.state());
    }
    UUID current = calibration.profileRubric().orElse(null);
    UUID latest = calibration.latestRunRubric().orElse(null);
    if (!request.rubricVersionId().equals(current) && !request.rubricVersionId().equals(latest)) {
      UUID shown = current == null ? latest : current;
      throw new CodedException(CatalogCodes.LLM_INSTITUTIONAL_OFFER_STALE,
          "La plantilla no es la del perfil institucional vigente ni la de la última corrida; recargá antes de"
              + " confirmar",
          shown == null ? Map.of() : Map.<String, Object>of("rubric_version_id", shown));
    }
    List<String> dimensionKeys = rubrics.publishedKeys(request.rubricVersionId())
        .orElseThrow(() -> CatalogCodes.resourceConflict(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED,
            "Solo una plantilla institucional publicada puede recibir casos de prueba nuevos", "rubricTemplate"));
    var reader = new BundleReader();
    var cases = BundleCasesReader.read(reader, request.goldenCases(), dimensionKeys);
    if (!reader.clean()) {
      throw new InvalidRubricBundleException(InvalidRubricBundleException.INVALID, reader.violations());
    }
    calibration.requireCandidate(deploymentId);
    var run = calibrate(new Prepared(request.rubricVersionId(), dimensionKeys, name, withModel(baseHash, deploymentId)),
        BundleResources.cases(cases, dimensionKeys, GoldenSetConfirmationService.origin(request.origin()).name()),
        new RunRequest(request.idempotencyKey(), deploymentId),
        actor);
    return new GoldenSetConfirmationService.Confirmed(run.goldenSetVersionId(), run.id(), run.state());
  }

  private static String bundleHash(RubricBundleConfirmationService.Confirmation request,
      RubricBundleConfirmationService.Checked checked) {
    UUID base = request.target() == null ? null : request.target().baseRubricVersionId();
    return InstitutionalRequestFingerprint.of("bundle", request.origin(), base, checked.name(), checked.prompt(),
        request.bundle());
  }

  /** El modelo entra en la huella solo si vino.
   * @param hash huella del pedido sin el modelo
   * @param deploymentId modelo elegido, o {@code null}
   * @return la huella que identifica el pedido */
  private static String withModel(String hash, UUID deploymentId) {
    return deploymentId == null ? hash : InstitutionalRequestFingerprint.of("model", hash, deploymentId);
  }

  /** Clave reutilizada con otro modelo o contenido: 409. Sin modelo vuelve
   * la corrida original; las anteriores, sin huella, no se comparan.
   * @param key clave de idempotencia del pedido
   * @param run corrida que dejó la clave
   * @param baseHash huella del pedido actual, sin el modelo
   * @param deploymentId modelo del pedido, o {@code null} si no eligió uno */
  private void requireSameRequest(UUID key, InstitutionalCalibrationPort.StartedRun run, String baseHash,
      UUID deploymentId) {
    ConfirmationReplay.requireSameModel(keys, run.id(), deploymentId);
    String withRunModel = withModel(baseHash, keys.deploymentOf(run.id()).orElse(null));
    if (calibration.requestHash(key).filter(s -> !s.equals(baseHash) && !s.equals(withRunModel)).isPresent()) {
      throw new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED, KEY_REUSED);
    }
  }

  // La plantilla solo se informa si el texto es el suyo o si el bundle salió de un flujo asistido.
  private InstitutionalRubricPort.Detailed detailed(String requestOrigin, RubricBundleConfirmationService.Checked checked) {
    if (checked.prompt() == null) {
      return null;
    }
    String origin = BundlePromptApprover.origin(checked.prompt(), checked.bundle());
    boolean assisted = !RubricAuthoringOrigin.MANUAL.name().equals(requestOrigin);
    String generator = assisted || ApprovedDetailedPrompt.GENERATED.equals(origin)
        ? UserPromptBuilder.TEMPLATE_VERSION : null;
    return new InstitutionalRubricPort.Detailed(origin, generator, Instant.now(clock));
  }

  private static boolean isNewFamily(RubricBundleConfirmationService.Target target) {
    return target == null || target.baseRubricVersionId() == null;
  }

  private InstitutionalRubricPort.Saved save(RubricBundleConfirmationService.Target target,
      InstitutionalRubricPort.Content content, CallerIdentity actor) {
    UUID base = target == null ? null : target.baseRubricVersionId();
    if (base == null) {
      if (rubrics.nameTaken(content.name())) {
        throw new CodedException(CatalogCodes.LLM_RUBRIC_NAME_TAKEN,
            "Ya hay una plantilla institucional con ese nombre", Map.<String, Object>of("name", content.name()));
      }
      return rubrics.createPublished(content, actor.delegatedUserId());
    }
    var saved = rubrics.createNextPublished(base, content, actor.delegatedUserId())
        .orElseThrow(() -> CatalogCodes.resourceConflict(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED,
            "Solo una plantilla institucional publicada puede versionarse", "rubricTemplate"));
    if (content.name() != null && !content.name().equals(saved.name())) {
      throw CatalogCodes.unprocessable("La versión siguiente conserva el nombre de la plantilla", "rubric_name",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("name", saved.name()));
    }
    return saved;
  }

  private InstitutionalCalibrationPort.StartedRun calibrate(Prepared prepared, List<GoldenSetCaseInput> cases,
      RunRequest runRequest, CallerIdentity actor) {
    var goldenSet = goldenSets.createPreparedDraft(prepared.goldenSetName(), prepared.rubricVersionId(),
        prepared.keys(), actor);
    cases.forEach(c -> goldenSets.addPreparedCase(goldenSet.id(), prepared.keys(), c, actor));
    goldenSets.publish(goldenSet.id(), actor);
    return calibration.start(goldenSet.id(), prepared.rubricVersionId(), runRequest.key(), prepared.requestHash(),
        actor.delegatedUserId(), runRequest.deploymentId());
  }

  private static String goldenSetName(InstitutionalRubricPort.Saved saved) {
    if (saved.version() == FIRST_VERSION) {
      return saved.name();
    }
    String suffix = " · v" + saved.version();
    int room = MAX_GOLDEN_SET_NAME - suffix.length();
    String name = saved.name();
    return (name.length() > room ? name.substring(0, room) : name) + suffix;
  }

  /** @param key clave de idempotencia
   * @param deploymentId modelo elegido, o {@code null} */
  private record RunRequest(UUID key, UUID deploymentId) { }

  /** @param rubricVersionId plantilla para la que se preparan los casos
   * @param keys claves de la plantilla
   * @param goldenSetName nombre del golden set
   * @param requestHash huella del pedido que la origina */
  private record Prepared(UUID rubricVersionId, List<String> keys, String goldenSetName, String requestHash) { }
}
