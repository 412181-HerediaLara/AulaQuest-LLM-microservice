package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.EligibleInteractionsService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Lista interacciones elegibles para evaluación y previsualiza su anonimización. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/eligible-interactions")
public class EligibleInteractionsController {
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
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con las interacciones elegibles. */
  @GetMapping
  public EligibleInteractionPage list(
      @PathVariable UUID courseId, @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    return new EligibleInteractionPage(service.listEligible(courseId));
  }

  /** Genera vista previa anonimizada de una interacción, antes de copiarla.
   * @param courseId curso propietario de la interacción.
   * @param interactionId interacción a previsualizar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return la vista previa anonimizada.
   * @throws ResponseStatusException 404 si no existe o no es elegible */
  @PostMapping("/{interactionId}/anonymize-preview")
  public ResponseEntity<JsonNode> preview(
      @PathVariable UUID courseId,
      @PathVariable UUID interactionId,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    return service
        .anonymizePreview(courseId, interactionId)
        .map(ResponseEntity::ok)
        .orElseThrow(
            () ->
                new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Interacción elegible no encontrada"));
  }

  /** @param items interacciones elegibles del curso. */
  public record EligibleInteractionPage(
      List<EligibleInteractionsService.EligibleInteractionSummary> items) { }
}
