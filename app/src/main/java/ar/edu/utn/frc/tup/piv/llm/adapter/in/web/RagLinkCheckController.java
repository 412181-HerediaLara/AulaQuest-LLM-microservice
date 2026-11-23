package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagLinkCheckRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagLinkCheckResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RagGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagLinkCheckService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Prueba un enlace antes de cargarlo como material del curso (issue #557):
 * responde al momento si el tutor podrá leerlo, con el mismo motivo y pista
 * que daría el indexado. No guarda nada. */
@RestController
@RequestMapping("${app.api.private-path}/rag/links")
public class RagLinkCheckController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.rag.query";

  /** Identidad del llamador: docente humano o scope M2M propio de RAG. */
  private final RagGatewayAuthorization authorization;
  /** Verifica que el llamador pueda cargar material en la cohorte. */
  private final CourseAuthorization courseAuthorization;
  /** Prueba del enlace. */
  private final RagLinkCheckService links;

  /** @param authorizationParam identidad del llamador
   * @param courseAuthorizationParam permisos sobre la cohorte
   * @param linksParam prueba del enlace */
  public RagLinkCheckController(RagGatewayAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam, RagLinkCheckService linksParam) {
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.links = linksParam;
  }

  /** @param courseCohortId cohorte donde se cargaría el enlace
   * @param request enlace a probar
   * @return si se puede leer y, si no, por qué */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rag.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/check")
  public RagLinkCheckResponse check(
      @RequestParam("course_cohort_id") UUID courseCohortId,
      @Valid @RequestBody RagLinkCheckRequest request) {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    courseAuthorization.requireCourseMutation(courseCohortId, actor);
    return RagLinkCheckResponse.from(links.check(request.url()));
  }
}
