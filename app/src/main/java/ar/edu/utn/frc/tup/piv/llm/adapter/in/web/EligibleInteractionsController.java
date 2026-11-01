package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.EligibleInteractionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.EligibleInteractionsService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Lista interacciones elegibles para evaluación y previsualiza su anonimización. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/eligible-interactions")
public class EligibleInteractionsController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";

  /** Localiza interacciones elegibles para golden set y genera su vista previa
   * anonimizada. */
  private final EligibleInteractionsService service;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** @param serviceParam servicio de interacciones elegibles.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre */
  public EligibleInteractionsController(
      EligibleInteractionsService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** Lista las interacciones del curso elegibles para incorporar a un golden
   * set.
   * @param courseId curso a consultar.
   * @return página con las interacciones elegibles. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.golden-set.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public EligibleInteractionPage list(
      @PathVariable UUID courseId) {
    var actor = authorize();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return new EligibleInteractionPage(
        service.listEligible(courseId).stream()
            .map(EligibleInteractionResponse::from)
            .toList());
  }

  /** Genera vista previa anonimizada de una interacción, antes de copiarla.
   * @param courseId curso propietario de la interacción.
   * @param interactionId interacción a previsualizar.
   * @return la vista previa anonimizada.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     404 si no existe o no es elegible */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.golden-set.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{interactionId}/anonymize-preview")
  public ResponseEntity<JsonNode> preview(
      @PathVariable UUID courseId,
      @PathVariable UUID interactionId) {
    var actor = authorize();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return service
        .anonymizePreview(courseId, interactionId)
        .map(ResponseEntity::ok)
        .orElseThrow(
            () ->
                LlmErrorCode.LLM_ELIGIBLE_INTERACTION_NOT_FOUND.exception(
                    "Interacción elegible no encontrada",
                    Map.of("interactionId", interactionId.toString())));
  }

  private ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity authorize() {
    return authorization.requirePermittedUserOrService();
  }

  /** @param items interacciones elegibles del curso. */
  public record EligibleInteractionPage(List<EligibleInteractionResponse> items) { }
}
