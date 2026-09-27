package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationResolutionResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ResolveIncidentCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationIncidentResolveUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationAppeal;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationIncident;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationResolution;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationResolutionDomainEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationResolutionType;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationAppealRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationIncidentRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationResolutionRepositoryPort;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Servicio de aplicación que implementa el caso de uso de resolución de
 * incidentes por el docente (LLM-S12-H02 / T2 / T4). Garantiza auditoría
 * inmutable (409 Conflict ante re-resolución), validación de motivo (20-500
 * chars) y emisión de eventos de dominio ante falsos positivos (REVERSED). */
@Service
public class ModerationIncidentResolveService implements ModerationIncidentResolveUseCase {

  /** Longitud mínima permitida para el motivo de resolución. */
  private static final int MIN_REASON_LENGTH = 20;
  /** Longitud máxima permitida para el motivo de resolución. */
  private static final int MAX_REASON_LENGTH = 500;
  /** Puerto de persistencia de incidentes. */
  private final ModerationIncidentRepositoryPort incidentRepository;
  /** Puerto de persistencia de resoluciones. */
  private final ModerationResolutionRepositoryPort resolutionRepository;
  /** Puerto de persistencia de apelaciones, actualizado si el incidente tiene
   * una. */
  private final ModerationAppealRepositoryPort appealRepository;
  /** Puerto de publicación de eventos (desbloqueo ante reversión). */
  private final ModerationEventPublisherPort eventPublisher;

  /** @param incidentRepositoryParam puerto de persistencia de incidentes
   * @param resolutionRepositoryParam puerto de persistencia de resoluciones
   * @param appealRepositoryParam puerto de persistencia de apelaciones
   * @param eventPublisherParam puerto de publicación de eventos de dominio */
  public ModerationIncidentResolveService(
      ModerationIncidentRepositoryPort incidentRepositoryParam,
      ModerationResolutionRepositoryPort resolutionRepositoryParam,
      ModerationAppealRepositoryPort appealRepositoryParam,
      ModerationEventPublisherPort eventPublisherParam) {
    this.incidentRepository = incidentRepositoryParam;
    this.resolutionRepository = resolutionRepositoryParam;
    this.appealRepository = appealRepositoryParam;
    this.eventPublisher = eventPublisherParam;
  }

  /** Valida, persiste la resolución de forma inmutable (rechaza re-resolución
   * con 409), actualiza el incidente/apelación y publica el evento de
   * desbloqueo si corresponde. No pensado para extensión: subclases deben
   * preservar el orden de validación y la inmutabilidad de la auditoría.
   * @param command datos de la resolución a aplicar
   * @return el resultado de la resolución aplicada */
  @Override
  @Transactional
  public ModerationResolutionResult resolve(ResolveIncidentCommand command) {
    Objects.requireNonNull(command, "command no puede ser nulo.");
    validateActor(command);
    ModerationResolutionType resolutionType = validateAndParseResolutionType(command);
    ModerationIncident incident = loadImmutableIncident(command);

    // 5. Persistencia de la resolución en auditoría inmutable
    ModerationResolution resolution =
        ModerationResolution.create(
            command.incidentId(),
            command.resolvedBy().trim(),
            resolutionType,
            command.resolutionReason().trim());
    resolutionRepository.save(resolution);

    // 6. Actualización del estado del incidente
    ModerationIncident updatedIncident = incident.resolve(resolutionType.name());
    incidentRepository.save(updatedIncident);

    updateAppealIfPresent(command.incidentId(), resolutionType);
    publishUnblockEventIfReversed(incident, resolutionType, command);

    return new ModerationResolutionResult(
        resolution.getIncidentId(),
        resolution.getResolution().name(),
        resolution.getResolvedBy(),
        resolution.getResolutionReason(),
        resolution.getResolvedAt(),
        updatedIncident.getStatus());
  }

  /**
   * Verifica que el comando contenga el incidente y actor requeridos.
   *
   * @param command datos de resolución a validar
   */
  private void validateActor(ResolveIncidentCommand command) {
    if (command.incidentId() == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "incident_id es obligatorio");
    }
    if (command.resolvedBy() == null || command.resolvedBy().isBlank()) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuario no autenticado");
    }
  }

  /**
   * Valida motivo (20-500 chars, CA_negativo_2) y tipo de resolución.
   *
   * @param command datos de resolución a validar
   * @return el tipo de resolución válido
   */
  private ModerationResolutionType validateAndParseResolutionType(ResolveIncidentCommand command) {
    if (command.resolutionReason() == null
        || command.resolutionReason().trim().length() < MIN_REASON_LENGTH
        || command.resolutionReason().trim().length() > MAX_REASON_LENGTH) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "must be between 20 and 500 characters");
    }

    if (command.resolution() == null || command.resolution().isBlank()) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "resolution es obligatorio (CONFIRMED o REVERSED)");
    }
    try {
      return ModerationResolutionType.valueOf(
          command.resolution().trim().toUpperCase(java.util.Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "resolution debe ser CONFIRMED o REVERSED", e);
    }
  }

  /**
   * Busca un incidente pendiente de resolución.
   *
   * @param command datos que identifican el incidente
   * @return el incidente que aún no fue resuelto
   */
  private ModerationIncident loadImmutableIncident(ResolveIncidentCommand command) {
    ModerationIncident incident =
        incidentRepository
            .findById(command.incidentId())
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Incidente no encontrado: " + command.incidentId()));

    if (incident.isResolved() || resolutionRepository.existsByIncidentId(command.incidentId())) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "El incidente ya fue resuelto previamente y es inmutable");
    }
    return incident;
  }

  /**
   * Actualiza la apelación asociada, cuando existe.
   *
   * @param incidentId identificador del incidente
   * @param resolutionType resolución aplicada al incidente
   */
  private void updateAppealIfPresent(UUID incidentId, ModerationResolutionType resolutionType) {
    Optional<ModerationAppeal> appealOpt = appealRepository.findByIncidentId(incidentId);
    if (appealOpt.isEmpty()) {
      return;
    }
    ModerationAppeal appeal = appealOpt.get();
    if (resolutionType == ModerationResolutionType.CONFIRMED) {
      appealRepository.save(appeal.confirm());
    } else {
      appealRepository.save(appeal.reverse());
    }
  }

  /**
   * Si es REVERSED (falso positivo), publica el evento de desbloqueo (CA5 / T4).
   *
   * @param incident incidente que originó la resolución
   * @param resolutionType resolución aplicada
   * @param command datos que identifican al actor y el motivo
   */
  private void publishUnblockEventIfReversed(
      ModerationIncident incident,
      ModerationResolutionType resolutionType,
      ResolveIncidentCommand command) {
    if (resolutionType != ModerationResolutionType.REVERSED) {
      return;
    }
    ModerationResolutionDomainEvent event =
        ModerationResolutionDomainEvent.ofReversed(
            new ModerationResolutionDomainEvent.MessageContext(
                incident.getMessageId(),
                incident.getId(),
                incident.getCourseId(),
                incident.getUserId()),
            command.resolvedBy().trim(),
            command.resolutionReason().trim());
    eventPublisher.publishMessageUnblocked(event);
  }
}
