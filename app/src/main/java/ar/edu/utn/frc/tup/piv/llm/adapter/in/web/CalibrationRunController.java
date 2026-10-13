package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.CalibrationRunResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.StabilityGroupResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.Run;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.StabilityGroup;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRunService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints de consulta y disparo de corridas de calibración del curso. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/calibrations")
public class CalibrationRunController {
  /** Orquesta la creación y consulta de corridas de calibración. */
  private final CalibrationRunService service;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** Fuente del modelo candidato asignado para calibrar. */
  private final ProviderCredentialRepository deployments;

  /** @param serviceParam servicio de corridas de calibración.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre el curso.
   * @param deploymentsParam repositorio del que se obtiene el modelo */
  public CalibrationRunController(
      CalibrationRunService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      ProviderCredentialRepository deploymentsParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.deployments = deploymentsParam;
  }

  /** Lista las corridas de calibración del curso.
   * @param courseId curso a consultar.
   * @return página con las corridas del curso. */
  @GetMapping
  public CalibrationPage list(@PathVariable UUID courseId) {
    authorize(courseId);
    return new CalibrationPage(toRunResponses(service.list(courseId)));
  }

  /** Lista los grupos de estabilidad de las corridas del curso.
   * @param courseId curso a consultar.
   * @return página con los grupos de estabilidad. */
  @GetMapping("/stability-groups")
  public StabilityPage groups(@PathVariable UUID courseId) {
    authorize(courseId);
    return new StabilityPage(toStabilityGroupResponses(service.stabilityGroups(courseId)));
  }

  /** @param courseId curso propietario de la corrida.
   * @param request rúbrica y golden set a calibrar.
   * @param idempotencyKey clave de idempotencia para evitar corridas
   * @return 202 Accepted con la corrida encolada.
   * @throws IllegalStateException si el curso no tiene modelo candidato */
  @PostMapping
  public ResponseEntity<CalibrationRunResponse> create(
      @PathVariable UUID courseId,
      @RequestBody Request request,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
    var actor = authorize(courseId);
    UUID target =
        deployments
            .calibrationTarget()
            .map(ProviderCredentialRepository.Deployment::id)
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "El administrador debe seleccionar un modelo candidato para calibrar"));
    return ResponseEntity.accepted()
        .body(
            toRunResponse(
                service.enqueue(
                    new CalibrationRunService.EnqueueRequest(
                        courseId,
                        request.rubricVersionId(),
                        request.goldenSetVersionId(),
                        target,
                        idempotencyKey,
                        actor))));
  }

  /** Obtiene una corrida de calibración puntual.
   * @param courseId curso propietario de la corrida.
   * @param runId corrida a consultar.
   * @return la corrida solicitada. */
  @GetMapping("/{runId}")
  public CalibrationRunResponse get(
      @PathVariable UUID courseId, @PathVariable UUID runId) {
    authorize(courseId);
    return toRunResponse(service.get(courseId, runId));
  }

  private CallerIdentity authorize(UUID courseId) {
    var actor = authorization.require();
    courseAuthorization.requireTeacher(courseId, actor);
    return actor;
  }

  private static CalibrationRunResponse toRunResponse(Run run) {
    return new CalibrationRunResponse(
        run.id(),
        run.courseId(),
        run.stage(),
        run.state(),
        run.progress(),
        run.rubricVersionId(),
        run.goldenSetVersionId(),
        run.modelDeploymentId(),
        run.maeFinal(),
        run.maxIndividualError(),
        run.reason(),
        run.createdAt(),
        run.finishedAt(),
        run.failureCode(),
        run.failureDetail(),
        run.expirationReason());
  }

  private static List<CalibrationRunResponse> toRunResponses(List<Run> runs) {
    return runs.stream().map(CalibrationRunController::toRunResponse).toList();
  }

  private static StabilityGroupResponse toStabilityGroupResponse(StabilityGroup group) {
    return new StabilityGroupResponse(
        group.id(),
        group.state(),
        group.maeSpread(),
        group.createdAt(),
        group.finishedAt(),
        toRunResponses(group.runs()));
  }

  private static List<StabilityGroupResponse> toStabilityGroupResponses(
      List<StabilityGroup> groups) {
    return groups.stream().map(CalibrationRunController::toStabilityGroupResponse).toList();
  }

  /** The candidate deployment is server-selected; callers cannot override it.
   * @param rubricVersionId versión de rúbrica a calibrar.
   * @param goldenSetVersionId versión del golden set a calibrar. */
  public record Request(
      @JsonProperty("rubric_version_id") UUID rubricVersionId,
      @JsonProperty("golden_set_version_id") UUID goldenSetVersionId) { }

  /** @param items corridas del curso. */
  public record CalibrationPage(List<CalibrationRunResponse> items) { }

  /** @param items grupos de estabilidad del curso. */
  public record StabilityPage(List<StabilityGroupResponse> items) { }
}
