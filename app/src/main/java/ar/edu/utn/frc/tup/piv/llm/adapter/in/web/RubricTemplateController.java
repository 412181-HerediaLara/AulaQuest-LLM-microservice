package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricTemplateService;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Global academic configuration. Authorization is intentionally separate from
 * teacher endpoints. */
@RestController
@RequestMapping("${app.api.private-path}/admin/rubric-templates")
public class RubricTemplateController {
  /** Plantillas institucionales de rúbrica. */
  private final RubricTemplateService templates;

  /** Resuelve la identidad del llamador y exige rol de gestor de plantillas. */
  private final GoldenSetAuthorization authorization;

  /** @param templatesParam servicio de plantillas de rúbrica.
   * @param authorizationParam resolución de identidad y autorización */
  public RubricTemplateController(
      RubricTemplateService templatesParam, GoldenSetAuthorization authorizationParam) {
    this.templates = templatesParam;
    this.authorization = authorizationParam;
  }

  /** Lista todas las plantillas de rúbrica, publicadas o no.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con todas las plantillas. */
  @GetMapping
  public TemplatePage list(@RequestHeader MultiValueMap<String, String> headers) {
    authorization.requireTemplateManager(headers);
    return new TemplatePage(templates.list());
  }

  /** Obtiene una plantilla de rúbrica puntual.
   * @param id plantilla a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return la plantilla solicitada. */
  @GetMapping("/{id}")
  public RubricDraftService.RubricVersion get(
      @PathVariable UUID id, @RequestHeader MultiValueMap<String, String> headers) {
    authorization.requireTemplateManager(headers);
    return templates.get(id);
  }

  /** Crea una nueva plantilla de rúbrica institucional.
   * @param input contenido de la plantilla.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 201 Created con la plantilla creada. */
  @PostMapping
  public ResponseEntity<RubricDraftService.RubricVersion> create(
      @RequestBody RubricDraftService.RubricInput input, @RequestHeader MultiValueMap<String, String> headers) {
    var created = templates.create(input, authorization.requireTemplateManager(headers));
    return ResponseEntity.created(URI.create("/api/llm/admin/rubric-templates/" + created.id()))
        .body(created);
  }

  /** Actualiza una plantilla de rúbrica en borrador, validando la revisión.
   * @param id plantilla a modificar.
   * @param revision revisión esperada (control de concurrencia optimista
   * @param input contenido actualizado de la plantilla.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return la plantilla actualizada. */
  @PatchMapping("/{id}")
  public RubricDraftService.RubricVersion update(
      @PathVariable UUID id,
      @RequestHeader("If-Match") long revision,
      @RequestBody RubricDraftService.RubricInput input,
      @RequestHeader MultiValueMap<String, String> headers) {
    authorization.requireTemplateManager(headers);
    return templates.update(id, revision, input);
  }

  /** Publica una plantilla de rúbrica como vigente.
   * @param id plantilla a publicar.
   * @param headers cabeceras HTTP con la identidad del llamador. */
  @PostMapping("/{id}/publish")
  public void publish(@PathVariable UUID id, @RequestHeader MultiValueMap<String, String> headers) {
    authorization.requireTemplateManager(headers);
    templates.publish(id);
  }

  /** Crea una nueva versión de plantilla a partir de una publicada.
   * @param id plantilla publicada de la que se parte.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 201 Created con la nueva versión. */
  @PostMapping("/{id}/next-version")
  public ResponseEntity<RubricDraftService.RubricVersion> next(
      @PathVariable UUID id, @RequestHeader MultiValueMap<String, String> headers) {
    var created = templates.next(id, authorization.requireTemplateManager(headers));
    return ResponseEntity.created(URI.create("/api/llm/admin/rubric-templates/" + created.id()))
        .body(created);
  }

  /** @param items plantillas de rúbrica. */
  public record TemplatePage(List<RubricDraftService.RubricVersion> items) { }
}
