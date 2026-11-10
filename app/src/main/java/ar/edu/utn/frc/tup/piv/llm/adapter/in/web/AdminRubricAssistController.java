package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAssistDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAssistDtos.AssistRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAssistDtos.JobResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAssistDtos.LockResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationCandidateChoice;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.RubricAssistService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.UserPromptBuilder;
import ar.edu.utn.frc.tup.piv.llm.application.service.platform.PlatformAiBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PlatformAuthoringScope;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringInput;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Modo A del armado institucional: validación previa, propuesta y bloqueo,
 * a cargo del presupuesto de IA de la plataforma. Solo ADMIN; cada admin ve
 * solo sus trabajos. */
@RestController
@DetailedPromptEnabled
@RequestMapping("${app.api.private-path}/admin/rubric-authoring")
public class AdminRubricAssistController {
  /** Cabecera de idempotencia. */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  /** Trabajo ajeno o inexistente. */
  private static final String NOT_FOUND = "El pedido no existe";

  /** Modo A. */
  private final RubricAssistService service;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Presupuesto de IA de la plataforma. */
  private final PlatformAiBudget budget;
  /** Lector de los resultados guardados. */
  private final ObjectMapper mapper;
  /** Candidatos vigentes de la plataforma, los de la calibración institucional. */
  private final ProviderCredentialRepository deployments;

  /** @param serviceParam modo A
   * @param authorizationParam identidad del llamador
   * @param budgetParam presupuesto de la plataforma
   * @param mapperParam lector JSON
   * @param deploymentsParam candidatos de la plataforma */
  public AdminRubricAssistController(RubricAssistService serviceParam, GoldenSetAuthorization authorizationParam,
      PlatformAiBudget budgetParam, ObjectMapper mapperParam, ProviderCredentialRepository deploymentsParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.budget = budgetParam;
    this.mapper = mapperParam;
    this.deployments = deploymentsParam;
  }

  /** @param idempotencyKey clave opcional
   * @param request user prompt y dimensiones
   * @return 202 con la validación previa encolada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AdminRubricAuthoringController.TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @PostMapping("/preflights")
  public ResponseEntity<JobResponse> requestPreflight(
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
      @RequestBody AssistRequest request) {
    var actor = authorization.requireHumanAdminOrInstitutionalManager();
    var input = input(request);
    requireRoomUnlessReplay(AuthoringJobKind.RUBRIC_PREFLIGHT, idempotencyKey, actor);
    var job = service.requestPreflight(new RubricAssistService.Request(PlatformAuthoringScope.ID, input,
        idempotencyKey), actor);
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(JobResponse.from(job, mapper));
  }

  /** @param preflightId validación previa
   * @return su estado y, si terminó, si alcanza y qué falta */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AdminRubricAuthoringController.TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @GetMapping("/preflights/{preflightId}")
  public JobResponse preflight(@PathVariable UUID preflightId) {
    return read(AuthoringJobKind.RUBRIC_PREFLIGHT, preflightId);
  }

  /** @param idempotencyKey clave opcional
   * @param request user prompt, dimensiones, casos y validación previa
   * @return 202 con la propuesta encolada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AdminRubricAuthoringController.TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @PostMapping("/proposals")
  public ResponseEntity<JobResponse> requestProposal(
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
      @RequestBody AssistRequest request) {
    var actor = authorization.requireHumanAdminOrInstitutionalManager();
    if (request.preflightId() == null) {
      throw CatalogCodes.unprocessable("Falta la validación previa", "preflight_id",
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    var input = input(request);
    requireRoomUnlessReplay(AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL, idempotencyKey, actor);
    var job = service.requestProposal(new RubricAssistService.Request(PlatformAuthoringScope.ID, input,
        idempotencyKey), request.preflightId(), actor);
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(JobResponse.from(job, mapper));
  }

  /** @param proposalId propuesta
   * @return su estado y, si terminó, el bundle propuesto */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AdminRubricAuthoringController.TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @GetMapping("/proposals/{proposalId}")
  public JobResponse proposal(@PathVariable UUID proposalId) {
    return read(AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL, proposalId);
  }

  /** @return si el admin está bloqueado, hasta cuándo e intentos usados */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AdminRubricAuthoringController.TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @GetMapping("/lock")
  public LockResponse lock() {
    var actor = authorization.requireHumanAdminOrInstitutionalManager();
    return RubricAssistDtos.lock(service.lock(PlatformAuthoringScope.ID, actor));
  }

  /** Repetir una clave devuelve el trabajo ya encolado: no gasta presupuesto.
   * @param kind validación previa o propuesta
   * @param key clave del pedido, o {@code null}
   * @param actor admin */
  private void requireRoomUnlessReplay(AuthoringJobKind kind, UUID key, CallerIdentity actor) {
    if (!service.isReplay(PlatformAuthoringScope.ID, kind, key, actor)) {
      budget.requireRoom();
    }
  }

  private JobResponse read(AuthoringJobKind kind, UUID id) {
    var actor = authorization.requireHumanAdminOrInstitutionalManager();
    return service.find(PlatformAuthoringScope.ID, kind, id, actor).map(job -> JobResponse.from(job, mapper))
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND));
  }

  private List<UUID> candidateIds() {
    return deployments.deployments().stream().map(ProviderCredentialRepository.Deployment::id).toList();
  }

  private RubricAuthoringInput input(AssistRequest request) {
    var dimensions = RubricAuthoringDtos.drafts(request.dimensions());
    UUID deployment = CalibrationCandidateChoice.of(this::candidateIds, request.deploymentId()).orElse(null);
    try {
      int cases = UserPromptBuilder.requireCaseCount(
          request.caseCount() == null ? service.defaultCaseCount() : request.caseCount());
      return new RubricAuthoringInput(UserPromptBuilder.accepted(request.userPrompt()), dimensions, cases,
          deployment);
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable(invalid);
    }
  }
}
