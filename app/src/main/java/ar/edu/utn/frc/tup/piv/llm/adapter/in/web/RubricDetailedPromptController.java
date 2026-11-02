package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptApprovalService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Prompt detallado aprobado de una versión de rúbrica: el docente lo aprueba
 * o edita mientras la versión está en borrador y se publica con ella. */
@RestController
@DetailedPromptEnabled
@RequestMapping("${app.api.private-path}/courses/{courseId}/rubrics/{versionId}/detailed-prompt")
public class RubricDetailedPromptController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";

  /** Mensaje de la versión ajena o inexistente. */
  private static final String NOT_FOUND = "La rúbrica no existe o no tiene prompt aprobado";

  /** Aprobación y lectura del prompt. */
  private final DetailedPromptApprovalService service;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** @param serviceParam aprobación del prompt detallado
   * @param authorizationParam identidad del llamador
   * @param courseAuthorizationParam autorización docente del curso */
  public RubricDetailedPromptController(DetailedPromptApprovalService serviceParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization courseAuthorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** @param courseId curso
   * @param versionId versión de rúbrica en borrador
   * @param request texto aprobado y borrador de origen
   * @return lo aprobado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PutMapping
  public DetailedPromptResponse approve(@PathVariable UUID courseId, @PathVariable UUID versionId,
      @RequestBody ApproveRequest request) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return service.approve(new DetailedPromptApprovalService.Approval(courseId, versionId,
            request.detailedPrompt(), request.sourceDraftId()), actor)
        .map(DetailedPromptResponse::from)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND));
  }

  /** @param courseId curso
   * @param versionId versión de rúbrica
   * @return el prompt aprobado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public DetailedPromptResponse get(@PathVariable UUID courseId, @PathVariable UUID versionId) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return service.find(courseId, versionId).map(DetailedPromptResponse::from)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND));
  }

  /** @param detailedPrompt texto que aprueba el docente
   * @param sourceDraftId borrador del asistente del que parte, opcional */
  public record ApproveRequest(
      @JsonProperty("detailed_prompt") String detailedPrompt,
      @JsonProperty("source_draft_id") UUID sourceDraftId) { }

  /** @param rubricVersionId versión de rúbrica
   * @param detailedPrompt texto aprobado
   * @param origin GENERATED o EDITED
   * @param generatorVersion plantilla del borrador de origen, o {@code null}
   * @param approvedBy quién lo aprobó, o {@code null}
   * @param approvedAt cuándo */
  public record DetailedPromptResponse(
      @JsonProperty("rubric_version_id") UUID rubricVersionId,
      @JsonProperty("detailed_prompt") String detailedPrompt,
      String origin,
      @JsonProperty("generator_version") String generatorVersion,
      @JsonProperty("approved_by_user_id") UUID approvedBy,
      @JsonProperty("approved_at") Instant approvedAt) {

    static DetailedPromptResponse from(ApprovedDetailedPrompt prompt) {
      return new DetailedPromptResponse(prompt.rubricVersionId(), prompt.detailedPrompt(), prompt.origin(),
          prompt.generatorVersion(), prompt.approval().approvedBy(), prompt.approval().approvedAt());
    }
  }
}
