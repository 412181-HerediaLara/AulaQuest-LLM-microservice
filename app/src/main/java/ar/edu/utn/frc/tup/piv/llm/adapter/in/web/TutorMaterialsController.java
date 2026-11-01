package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorMaterials;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Consulta del material disponible para el tutor. */
@RestController
@RequestMapping("${app.api.private-path}/tutor/materials")
public class TutorMaterialsController {
  /** Scope de servicio que acepta esta ruta. */
  private static final String SERVICE_SCOPE = "llm.tutor.interact";

  /** Consulta del material disponible. */
  private final TutorMaterials materials;
  /** Autorización del alumno. */
  private final TutorGatewayAuthorization authorization;

  /** @param materialsParam consulta de material
   * @param authorizationParam autorización del alumno */
  public TutorMaterialsController(TutorMaterials materialsParam, TutorGatewayAuthorization authorizationParam) {
    this.materials = materialsParam;
    this.authorization = authorizationParam;
  }

  /** @param items materiales disponibles */
  public record Response(List<Item> items) { }

  /** @param id identificador del documento, el que acepta {@code document_ids}
   * @param name nombre visible */
  public record Item(UUID id, String name) { }

  /** @param course cohorte obligatoria
   * @param section sección opcional
   * @param learner alumno opcional
   * @return materiales disponibles */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.read",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public Response list(@RequestParam("course_cohort_id") UUID course,
      @RequestParam(value = "course_section_id", required = false) UUID section,
      @RequestParam(value = "learner_id", required = false) UUID learner) {
    authorization.requireLearner(learner);
    return new Response(materials.list(course, section).stream()
        .map(item -> new Item(item.id(), item.name())).toList());
  }
}
