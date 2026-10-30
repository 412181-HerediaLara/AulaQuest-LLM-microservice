package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricTemplateService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only catalogue teachers use when starting a course rubric. */
@RestController
@RequestMapping("${app.api.private-path}/rubric-templates")
public class RubricTemplateCatalogController {
  /** Plantillas institucionales de rúbrica. */
  private final RubricTemplateService templates;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** @param templatesParam servicio de plantillas de rúbrica.
   * @param authorizationParam resolución de identidad del llamador. */
  public RubricTemplateCatalogController(
      RubricTemplateService templatesParam, GoldenSetAuthorization authorizationParam) {
    this.templates = templatesParam;
    this.authorization = authorizationParam;
  }

  /** Lista las plantillas de rúbrica publicadas, disponibles para iniciar una
   * rúbrica de curso.
   * @return página con las plantillas publicadas. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public TemplatePage list() {
    authorization.requirePermittedUser();
    return new TemplatePage(
        templates.list().stream()
            .filter(item -> "PUBLISHED".equals(item.state()))
            .map(RubricVersionResponse::from)
            .toList());
  }

  /** @param items plantillas de rúbrica publicadas. */
  public record TemplatePage(List<RubricVersionResponse> items) { }
}
