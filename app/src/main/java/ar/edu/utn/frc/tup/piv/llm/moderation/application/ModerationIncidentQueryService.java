package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationIncidentDetail;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationIncidentSummary;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.PagedResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationIncidentQueryUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationAppeal;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationIncident;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationAppealRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationIncidentRepositoryPort;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Servicio de aplicación para la consulta paginada de incidentes por parte del
 * docente (LLM-S12-H02 / T1). Implementa la minimización estricta de datos
 * (preview &lt;= 200 chars, sin historial completo). */
@Service
public class ModerationIncidentQueryService implements ModerationIncidentQueryUseCase {

  /** Tamaño máximo de página permitido, sin importar lo solicitado. */
  private static final int MAX_PAGE_SIZE = 50;
  /** Tamaño de página usado si no se pide uno explícito o es inválido. */
  private static final int DEFAULT_PAGE_SIZE = 20;
  /** Puerto de persistencia de incidentes. */
  private final ModerationIncidentRepositoryPort incidentRepository;
  /** Puerto de persistencia de apelaciones, usado para saber si un incidente
   * tiene apelación. */
  private final ModerationAppealRepositoryPort appealRepository;
  /** Puerto de persistencia de resoluciones, usado para el detalle del
   * incidente. */
  private final ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationResolutionRepositoryPort
      resolutionRepository;

  /** @param incidentRepositoryParam puerto de persistencia de incidentes
   * @param appealRepositoryParam puerto de persistencia de apelaciones */
  public ModerationIncidentQueryService(
      ModerationIncidentRepositoryPort incidentRepositoryParam,
      ModerationAppealRepositoryPort appealRepositoryParam) {
    this(incidentRepositoryParam, appealRepositoryParam, null);
  }

  /** @param incidentRepositoryParam puerto de persistencia de incidentes
   * @param appealRepositoryParam puerto de persistencia de apelaciones
   * @param resolutionRepositoryParam puerto de persistencia de resoluciones */
  @org.springframework.beans.factory.annotation.Autowired
  public ModerationIncidentQueryService(
      ModerationIncidentRepositoryPort incidentRepositoryParam,
      ModerationAppealRepositoryPort appealRepositoryParam,
      ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationResolutionRepositoryPort
          resolutionRepositoryParam) {
    this.incidentRepository = incidentRepositoryParam;
    this.appealRepository = appealRepositoryParam;
    this.resolutionRepository = resolutionRepositoryParam;
  }

  /** Consulta la página de incidentes minimizando datos (previews acotados).
   * @param courseId id de curso/cohorte por el que filtrar
   * @param status estado del incidente por el que filtrar
   * @param page número de página (base 0)
   * @param size tamaño de página solicitado
   * @return la página de resúmenes de incidentes que matchea el filtro */
  @Override
  @Transactional(readOnly = true)
  public PagedResult<ModerationIncidentSummary> getIncidents(
      String courseId, String status, int page, int size) {
    if (courseId == null || courseId.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "course_id es obligatorio");
    }

    int effectivePage = Math.max(0, page);
    int effectiveSize = size > 0 ? Math.min(size, MAX_PAGE_SIZE) : DEFAULT_PAGE_SIZE; // máx. 50 según CA1
    String effectiveStatus =
        (status != null && !status.isBlank()) ? status.trim() : "PENDING_REVIEW";

    int offset = effectivePage * effectiveSize;
    List<ModerationIncident> incidents =
        incidentRepository.findByCourseIdAndStatus(
            courseId.trim(), effectiveStatus, offset, effectiveSize);
    long total = incidentRepository.countByCourseIdAndStatus(courseId.trim(), effectiveStatus);

    List<ModerationIncidentSummary> summaries = new ArrayList<>();
    for (ModerationIncident incident : incidents) {
      Optional<ModerationAppeal> appealOpt = appealRepository.findByIncidentId(incident.getId());
      boolean hasAppeal = appealOpt.isPresent();
      String appealReason = appealOpt.map(ModerationAppeal::getAppealReason).orElse(null);

      summaries.add(
          ModerationIncidentSummary.of(
              new ModerationIncidentSummary.Identity(
                  incident.getId(), incident.getCreatedAt(), incident.getCourseId()),
              new ModerationIncidentSummary.PreviewSource(
                  incident.getMessagePreview(), incident.isPurged()),
              incident.getReasonCode(),
              incident.getStatus(),
              new ModerationIncidentSummary.Appeal(hasAppeal, appealReason)));
    }

    return PagedResult.of(summaries, effectivePage, effectiveSize, total);
  }

  /** Consulta el detalle completo de un incidente. No pensado para extensión.
   * @param incidentId id del incidente a consultar
   * @return el detalle del incidente, si existe */
  @Override
  @Transactional(readOnly = true)
  public Optional<ModerationIncidentDetail> getIncidentById(UUID incidentId) {
    if (incidentId == null) {
      return Optional.empty();
    }
    Optional<ModerationIncident> incidentOpt = incidentRepository.findById(incidentId);
    if (incidentOpt.isEmpty()) {
      return Optional.empty();
    }
    ModerationIncident incident = incidentOpt.get();
    Optional<ModerationAppeal> appealOpt = appealRepository.findByIncidentId(incident.getId());
    boolean hasAppeal = appealOpt.isPresent();
    String appealReason = appealOpt.map(ModerationAppeal::getAppealReason).orElse(null);

    String resolutionStr = null;
    if (resolutionRepository != null) {
      resolutionStr =
          resolutionRepository
              .findByIncidentId(incident.getId())
              .map(r -> r.getResolution().name())
              .orElse(null);
    }
    if (resolutionStr == null) {
      resolutionStr = incident.getStatus();
    }

    String content = incident.isPurged() ? "PURGED" : incident.getMessagePreview();

    return Optional.of(
        new ModerationIncidentDetail(
            incident.getId(),
            new ModerationIncident.IncidentContext(
                incident.getMessageId(), incident.getUserId(), incident.getCourseId()),
            new ModerationIncidentDetail.Classification(
                incident.getStatus(), incident.getReasonCode()),
            new ModerationIncidentDetail.Content(
                content, incident.getCreatedAt(), incident.getPurgedAt()),
            resolutionStr,
            new ModerationIncidentDetail.Appeal(hasAppeal, appealReason)));
  }
}
