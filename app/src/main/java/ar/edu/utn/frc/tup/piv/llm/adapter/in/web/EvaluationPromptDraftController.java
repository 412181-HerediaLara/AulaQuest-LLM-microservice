package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.EvaluationPromptDraftRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.EvaluationPromptDraftResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricRules;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricRejectedException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PromptDraftInput;
import com.fasterxml.jackson.databind.ObjectMapper;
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

/** Prompt detallado del evaluador del tutor: el docente lo pide (202) y lo
 * consulta por id. Solo propone; nada se activa sin su aprobación. */
@RestController
@DetailedPromptEnabled
@RequestMapping("${app.api.private-path}/courses/{courseId}/evaluation-prompt-drafts")
public class EvaluationPromptDraftController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";

  /** Encola y lee los trabajos del asistente. */
  private final EvaluatorAuthoringService service;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Docente del curso con permiso de escritura. */
  private final CourseAuthorization courseAuthorization;
  /** Lector del resultado guardado. */
  private final ObjectMapper mapper;

  /** @param serviceParam trabajos del asistente
   * @param authorizationParam identidad del llamador
   * @param courseAuthorizationParam autorización docente del curso
   * @param mapperParam lector JSON */
  public EvaluationPromptDraftController(EvaluatorAuthoringService serviceParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization courseAuthorizationParam,
      ObjectMapper mapperParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.mapper = mapperParam;
  }

  /** @param courseId curso
   * @param idempotencyKey clave para no duplicar el pedido, opcional
   * @param request prompt del docente y rúbrica 1..N
   * @return 202 con el id del pedido */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping
  public ResponseEntity<EvaluationPromptDraftResponse> request(
      @PathVariable UUID courseId,
      @RequestHeader(value = "Idempotency-Key", required = false) UUID idempotencyKey,
      @RequestBody EvaluationPromptDraftRequest request) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    var job = service.submit(new EvaluatorAuthoringService.Submission(
        courseId, AuthoringJobKind.PROMPT_DRAFT, input(request), idempotencyKey), actor);
    return ResponseEntity.accepted().body(EvaluationPromptDraftResponse.from(job, mapper));
  }

  private static PromptDraftInput input(EvaluationPromptDraftRequest request) {
    try {
      return request.toDomain();
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable(invalid);
    } catch (RubricRejectedException rejected) {
      throw RubricRules.coded(rejected);
    }
  }

  /** @param courseId curso
   * @param draftId pedido
   * @return estado y, si terminó, el prompt propuesto */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{draftId}")
  public EvaluationPromptDraftResponse get(@PathVariable UUID courseId, @PathVariable UUID draftId) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return service.find(courseId, AuthoringJobKind.PROMPT_DRAFT, draftId)
        .map(job -> EvaluationPromptDraftResponse.from(job, mapper))
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "El pedido no existe"));
  }
}
