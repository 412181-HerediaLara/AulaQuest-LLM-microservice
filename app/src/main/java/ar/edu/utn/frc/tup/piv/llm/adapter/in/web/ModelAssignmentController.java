package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelAssignmentService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelCandidateRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Locale;
import java.util.UUID;
import java.util.List;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Consulta y edición de qué modelo atiende a cada función de IA. */
@RestController
@RequestMapping("${app.api.private-path}/model-assignments")
public final class ModelAssignmentController {
  /** Modelo asignado a cada función del gateway (tutor, evaluador, etc.). */
  private final FunctionModelCandidateRepository candidateRepository;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final ModelAssignmentService assignments;
  /** Trusted administrative service identifier. */
  private final String trustedService;
  /** Required authorization scope. */
  private final String requiredScope;

  /** @param candidatesParam candidate repository.
   * @param assignmentsParam assignment service.
   * @param trustedServiceParam trusted service id.
   * @param requiredScopeParam required scope. */
  public ModelAssignmentController(FunctionModelCandidateRepository candidatesParam,
      ModelAssignmentService assignmentsParam,
      @Value("${llm.gateway.trusted-service}") String trustedServiceParam,
      @Value("${llm.gateway.model-assignment-required-scope}") String requiredScopeParam) {
    this.candidateRepository = candidatesParam;
    this.assignments = assignmentsParam;
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
  }

  /** Obtiene el modelo asignado a una función del gateway.
   * @param function nombre de la función (p. ej. "tutor", "evaluator").
   * @return la asignación vigente para la función.
   * @throws IllegalStateException si la función no tiene modelo asignado.
   * @throws IllegalArgumentException si {@code function} no es una función */
  @GetMapping("/{function}")
  public Assignment get(@PathVariable String function) {
    authorize();
    var chain = candidateRepository.loadRuntime(parse(function));
    return new Assignment(chain.candidates().getFirst().deployment().id());
  }

  /** @param function nombre de la función a asignar.
   * @param body modelo a asignar.
   * @param idempotencyKey clave de idempotencia para evitar asignaciones
   * @return la asignación aplicada.
   * @throws IllegalArgumentException si {@code function} no es una función */
  @PutMapping("/{function}")
  public Assignment put(
      @PathVariable String function,
      @RequestBody Assignment body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
    var actor = authorize();
    if (body.modelDeploymentId() == null) {
      throw new IllegalArgumentException("modelDeploymentId es obligatorio");
    }
    assignments.replaceSingle(parse(function), body.modelDeploymentId(), actor);
    return body;
  }

  /** @param function function path value.
   * @return TUTOR candidate configuration. */
  @GetMapping("/{function}/candidates")
  public CandidateResponse candidates(@PathVariable String function) {
    authorize();
    ModelFunction parsed = tutorOnly(parse(function));
    var chain = candidateRepository.loadRuntime(parsed);
    var principal = chain.candidates().getFirst();
    return new CandidateResponse(parsed.name(), chain.enabled(), principal.deployment().id(),
        chain.candidates().stream().skip(1).map(candidate -> new BackupEntry(candidate.deployment().id(),
            candidate.priority())).toList());
  }

  /** @param function function path value.
   * @param body candidate chain.
   * @param idempotencyKey request key.
   * @return persisted TUTOR candidate configuration. */
  @PutMapping("/{function}/candidates")
  public CandidateResponse putCandidates(@PathVariable String function, @Valid @RequestBody CandidatePutRequest body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
    var actor = authorize();
    ModelFunction parsed = tutorOnly(parse(function));
    var result = assignments.replaceCandidates(parsed, body.principalModelDeploymentId(),
        body.backups().stream().map(value -> new ModelAssignmentService.Backup(value.modelDeploymentId(),
            value.priority())).toList(), actor);
    return new CandidateResponse(result.function().name(), result.enabled(), result.principalModelDeploymentId(),
        result.backups().stream().map(value -> new BackupEntry(value.modelDeploymentId(), value.priority())).toList());
  }

  /** @param exception persistence error.
   * @param request current HTTP request.
   * @return safe administrative failure response. */
  @ExceptionHandler(DataAccessException.class)
  ProblemDetail dataAccess(DataAccessException exception, HttpServletRequest request) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
        "No se pudo administrar la configuración de modelos");
    problem.setProperty("requestId", request.getHeader("X-Request-Id"));
    return problem;
  }

  private ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity authorize() {
    return GatewayIdentitySupport.requireAdminAndScope(trustedService, requiredScope);
  }

  private static ModelFunction tutorOnly(ModelFunction function) {
    if (function != ModelFunction.TUTOR) {
      throw new IllegalArgumentException("La cadena de candidatos solo está disponible para TUTOR");
    }
    return function;
  }

  private ModelFunction parse(String raw) {
    String normalized = raw.toUpperCase(Locale.ROOT);
    return java.util.Arrays.stream(ModelFunction.values())
        .filter(function -> function.name().equals(normalized))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Función desconocida: " + raw));
  }

  public record Assignment(UUID modelDeploymentId) { }

  public record BackupEntry(@NotNull UUID modelDeploymentId, @NotNull Integer priority) { }

  public record CandidatePutRequest(@NotNull UUID principalModelDeploymentId,
      @NotNull List<@Valid BackupEntry> backups) { }

  public record CandidateResponse(String function, boolean enabled, UUID principalModelDeploymentId,
                                  List<BackupEntry> backups) { }
}
