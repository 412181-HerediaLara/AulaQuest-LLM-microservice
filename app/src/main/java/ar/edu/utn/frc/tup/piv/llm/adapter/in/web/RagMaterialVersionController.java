package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagMaterialVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RagGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialVersionQueryService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Versiones de un material para la UI docente (#3987). */
@RestController
@RequestMapping("${app.api.private-path}/rag/materials")
public class RagMaterialVersionController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.rag.query";

  /** Largo máximo de {@code content_id} (columna VARCHAR(255)). */
  static final int CONTENT_ID_MAX_LENGTH = 255;

  /** Resuelve la identidad del llamador: docente humano o scope M2M propio de RAG. */
  private final RagGatewayAuthorization authorization;
  /** Verifica que el llamador sea docente de la cohorte. */
  private final CourseAuthorization courseAuthorization;
  /** Lectura de versiones con su última activación. */
  private final RagMaterialVersionQueryService versions;

  /** @param authorizationParam identidad del llamador
   * @param courseAuthorizationParam rol docente sobre la cohorte
   * @param versionsParam lectura de versiones de material */
  public RagMaterialVersionController(
      RagGatewayAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      RagMaterialVersionQueryService versionsParam) {
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.versions = versionsParam;
  }

  /** @param contentId material en Tema 02
   * @param courseCohortId cohorte propietaria
   * @return las versiones del material, de la más nueva a la más vieja */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rag.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{content_id}/versions")
  public List<RagMaterialVersionResponse> listVersions(
      @PathVariable("content_id") String contentId,
      @RequestParam("course_cohort_id") UUID courseCohortId) {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    if (contentId.isBlank() || contentId.length() > CONTENT_ID_MAX_LENGTH) {
      throw ProblemDetailsFactory.invalidFields(
          "content_id debe tener entre 1 y 255 caracteres",
          List.of(
              ProblemDetailsFactory.validationError(
                  "content_id",
                  LlmErrorCode.VALIDATION_OUT_OF_RANGE,
                  Map.of("min", 1, "max", CONTENT_ID_MAX_LENGTH))));
    }
    courseAuthorization.requireCourseTeacher(courseCohortId, actor);
    return versions.listVersions(courseCohortId, contentId).stream()
        .map(RagMaterialVersionResponse::from)
        .toList();
  }
}
