package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationResolutionResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ResolveModerationIncidentRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationResolutionResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ResolveIncidentCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationIncidentResolveUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationIncident;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationIncidentRepositoryPort;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Controlador REST para la resolución de incidentes de moderación por parte del
 * docente (LLM-S12-H02 / T2 / CA3 / CA4). Expone POST
 * ${app.api.private-path}/moderation/v1/incidents/{incidentId}/resolve. */
@RestController
// EP-08 E-7: circuito humano de chat; solo con human-loop.enabled (INT-06).
@ConditionalOnProperty(name = "llm.moderation.human-loop.enabled", havingValue = "true")
@Deprecated(since = "EP-08")
public class ModerationIncidentResolveController {

  /** Longitud mínima permitida para el motivo de resolución. */
  private static final int MIN_REASON_LENGTH = 20;
  /** Longitud máxima permitida para el motivo de resolución. */
  private static final int MAX_REASON_LENGTH = 500;
  /** Validador de pertenencia docente al curso. */
  private final ModerationCourseAuthorization courseAuthorization;
  /** Puerto de persistencia de incidentes, usado para validar el curso del
   * incidente. */
  private final ModerationIncidentRepositoryPort incidentRepository;
  /** Caso de uso de resolución de incidentes. */
  private final ModerationIncidentResolveUseCase resolveUseCase;

  /** @param courseAuthorizationParam validador de pertenencia docente al curso
   * @param incidentRepositoryParam puerto de persistencia de incidentes
   * @param resolveUseCaseParam caso de uso de resolución de incidentes */
  public ModerationIncidentResolveController(
      ModerationCourseAuthorization courseAuthorizationParam,
      ModerationIncidentRepositoryPort incidentRepositoryParam,
      ModerationIncidentResolveUseCase resolveUseCaseParam) {
    this.courseAuthorization = courseAuthorizationParam;
    this.incidentRepository = incidentRepositoryParam;
    this.resolveUseCase = resolveUseCaseParam;
  }

  /** Resuelve un incidente validando identidad docente, motivo y pertenencia al
   * curso. No pensado para extensión: subclases deben preservar el orden.
   * @param incidentId id del incidente a resolver
   * @param request payload con el tipo de resolución y motivo
   * @param headers headers HTTP, de donde se resuelve el docente autenticado
   * @return 200 OK con el resultado de la resolución */
  @PostMapping("${app.api.private-path:/api/llm}/moderation/v1/incidents/{incidentId}/resolve")
  public ResponseEntity<ModerationResolutionResponse> resolveIncident(
      @PathVariable UUID incidentId,
      @Valid @RequestBody ResolveModerationIncidentRequest request,
      @RequestHeader(required = false) MultiValueMap<String, String> headers) {

    // 1. Resolver identidad del docente (401 si no autenticado)
    String teacherUserId = courseAuthorization.resolveUserId(headers);
    if (teacherUserId == null || teacherUserId.isBlank()) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuario no autenticado");
    }

    // 2. Validación de motivo obligatorio (20 a 500 caracteres, CA_negativo_2)
    String reason = request.effectiveReason();
    if (reason == null
        || reason.trim().length() < MIN_REASON_LENGTH
        || reason.trim().length() > MAX_REASON_LENGTH) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "must be between 20 and 500 characters");
    }

    // 3. Buscar incidente para validar pertenencia al curso
    ModerationIncident incident =
        incidentRepository
            .findById(incidentId)
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Incidente no encontrado: " + incidentId));

    // 4. Validar autorización de pertenencia al curso (CA_negativo_1 -> 403 Forbidden)
    courseAuthorization.requireTeacherCourse(incident.getCourseId(), headers);

    // 5. Ejecutar caso de uso de resolución con auditoría inmutable
    ResolveIncidentCommand command =
        new ResolveIncidentCommand(incidentId, request.resolution(), reason.trim(), teacherUserId);
    ModerationResolutionResult result = resolveUseCase.resolve(command);

    return ResponseEntity.ok(
        new ModerationResolutionResponse(
            result.incidentId(),
            result.resolution(),
            result.resolvedBy(),
            result.resolutionReason(),
            result.resolvedAt(),
            result.status()));
  }
}
