package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GeneratorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationMaterialService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * EP-11: el docente consulta los documentos del curso-cohorte sobre los que
 * puede pedir una generación. Solo docentes del curso-cohorte.
 */
@RestController
@GenerationJobsEnabled
@RequestMapping("${app.api.private-path}/v1/courses/{courseCohortId}/generation-material")
public class GenerationMaterialController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.generator.manage";

  /** Casos de uso del material elegible. */
  private final GenerationMaterialService service;
  /** Resuelve la identidad autenticada a partir de los headers del Gateway. */
  private final GeneratorGatewayAuthorization authorization;
  /** Verifica que el actor sea docente del curso-cohorte. */
  private final CourseAuthorization courses;

  /**
   * Crea el controller.
   *
   * @param serviceParam casos de uso del material elegible
   * @param authorizationParam resolución de identidad desde los headers
   * @param coursesParam verificación de rol docente sobre el curso-cohorte
   */
  public GenerationMaterialController(
      GenerationMaterialService serviceParam,
      GeneratorGatewayAuthorization authorizationParam,
      CourseAuthorization coursesParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /**
   * Documentos activos sobre los que se puede generar.
   *
   * @param courseCohortId curso-cohorte
   * @return los documentos, ordenados por nombre
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.generation.read",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/documents")
  public Page list(@PathVariable UUID courseCohortId) {
    CallerIdentity actor = authorization.require();
    courses.requireGenerationTeacher(courseCohortId, actor);
    return new Page(
        service.list(courseCohortId).stream()
            .map(document -> new Item(document.id(), document.name(), document.pageCount()))
            .toList());
  }

  // Documento elegible, en snake_case.
  public record Item(UUID id, String name, @JsonProperty("page_count") int pageCount) { }

  // Listado de documentos elegibles.
  public record Page(List<Item> items) { }
}
