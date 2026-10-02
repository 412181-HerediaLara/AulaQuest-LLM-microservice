package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationIncidentPageResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationIncidentResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationIncidentSummary;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.PagedResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationIncidentQueryUseCase;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Controlador REST para consultar la bandeja de incidentes de moderación
 * docente (LLM-S12-H02 / T1 / CA1 / CA2). Expone GET
 * ${app.api.private-path}/moderation/v1/incidents con paginación y preview
 * acotado. */
@RestController
// EP-08 E-7: circuito humano de chat; solo con human-loop.enabled (INT-06).
@ConditionalOnProperty(name = "llm.moderation.human-loop.enabled", havingValue = "true")
@Deprecated(since = "EP-08")
public class ModerationIncidentQueryController {

  /** Validador de pertenencia docente al curso. */
  private final ModerationCourseAuthorization courseAuthorization;
  /** Caso de uso de consulta de incidentes. */
  private final ModerationIncidentQueryUseCase queryUseCase;

  /** @param courseAuthorizationParam validador de pertenencia docente al curso
   * @param queryUseCaseParam caso de uso de consulta de incidentes */
  public ModerationIncidentQueryController(
      ModerationCourseAuthorization courseAuthorizationParam,
      ModerationIncidentQueryUseCase queryUseCaseParam) {
    this.courseAuthorization = courseAuthorizationParam;
    this.queryUseCase = queryUseCaseParam;
  }

  /** @param courseId id de curso/cohorte por el que filtrar
   * @param status estado del incidente por el que filtrar
   * @param page número de página (base 0)
   * @param size tamaño de página solicitado
   * @param headers headers HTTP de la solicitud, validados contra el curso
   * @return 200 OK con la página de incidentes */
  @GetMapping("${app.api.private-path:/api/llm}/moderation/v1/incidents")
  public ResponseEntity<ModerationIncidentPageResponse> getIncidents(
      @RequestParam(name = "course_id") String courseId,
      @RequestParam(name = "status", required = false, defaultValue = "PENDING_REVIEW")
          String status,
      @RequestParam(name = "page", required = false, defaultValue = "0") int page,
      @RequestParam(name = "size", required = false, defaultValue = "20") int size,
      @RequestHeader(required = false) MultiValueMap<String, String> headers) {

    // 1. Validar autorización de pertenencia al curso (CA_negativo_1 -> 403 Forbidden)
    courseAuthorization.requireTeacherCourse(courseId, headers);

    // 2. Consultar incidentes con preview seguro truncado a <= 200 chars (CA1, CA2)
    PagedResult<ModerationIncidentSummary> result =
        queryUseCase.getIncidents(courseId, status, page, size);

    // 3. Mapear a DTO de respuesta
    List<ModerationIncidentResponse> content =
        result.content().stream().map(this::toResponse).toList();

    return ResponseEntity.ok(
        new ModerationIncidentPageResponse(
            content, result.page(), result.size(), result.totalElements(), result.totalPages()));
  }

  private ModerationIncidentResponse toResponse(ModerationIncidentSummary summary) {
    return new ModerationIncidentResponse(
        new ModerationIncidentResponse.Identity(summary.incidentId(), summary.courseId()),
        new ModerationIncidentResponse.Detection(
            summary.messagePreview(),
            summary.reasonCode(),
            summary.decision(),
            summary.createdAt()),
        new ModerationIncidentResponse.State(
            summary.hasAppeal(), summary.appealReason(), summary.status()));
  }

  /** Consulta el detalle de un incidente, validando pertenencia docente si se
   * conoce. No pensado para extensión.
   * @param incidentId id del incidente a consultar
   * @param headers headers HTTP de la solicitud, validados contra el curso
   * @return 200 OK con el detalle del incidente */
  @GetMapping("${app.api.private-path:/api/llm}/moderation/v1/incidents/{incidentId}")
  public ResponseEntity<
          ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationIncidentDetailResponse>
      getIncidentById(
          @org.springframework.web.bind.annotation.PathVariable("incidentId")
              java.util.UUID incidentId,
          @RequestHeader(required = false) MultiValueMap<String, String> headers) {

    var detail =
        queryUseCase
            .getIncidentById(incidentId)
            .orElseThrow(
                () ->
                    new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND, "Incidente no encontrado"));

    if (detail.context().courseId() != null) {
      courseAuthorization.requireTeacherCourse(detail.context().courseId(), headers);
    }

    return ResponseEntity.ok(
        new ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationIncidentDetailResponse(
            new ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationIncidentDetailResponse.Identity(
                detail.incidentId(), detail.context().courseId()),
            new ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationIncidentDetailResponse.Classification(
                detail.classification().reasonCode(),
                detail.resolution(),
                detail.classification().status()),
            new ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationIncidentDetailResponse.Content(
                detail.content().createdAt(), detail.content().text(), detail.content().purgedAt()),
            new ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationIncidentDetailResponse.Appeal(
                detail.appeal().hasAppeal(), detail.appeal().appealReason())));
  }
}
