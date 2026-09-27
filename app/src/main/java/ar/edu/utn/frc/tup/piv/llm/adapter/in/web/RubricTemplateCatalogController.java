package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricTemplateService;
import java.util.List;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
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
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con las plantillas publicadas. */
  @GetMapping
  public TemplatePage list(@RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    return new TemplatePage(
        templates.list().stream().filter(item -> "PUBLISHED".equals(item.state())).toList());
  }

  /** @param items plantillas de rúbrica publicadas. */
  public record TemplatePage(List<RubricDraftService.RubricVersion> items) { }
}
