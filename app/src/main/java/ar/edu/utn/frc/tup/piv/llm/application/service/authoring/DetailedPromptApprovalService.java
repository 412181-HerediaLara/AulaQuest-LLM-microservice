package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricDetailedPromptPort;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PromptDraftResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * El docente aprueba o edita el prompt detallado de una rúbrica en borrador.
 * El origen lo decide el servidor: GENERATED solo si el texto es idéntico al
 * del borrador del asistente que cita; quién y cuándo, también.
 */
@Service
@DetailedPromptEnabled
public class DetailedPromptApprovalService {
  /** Tipo de recurso de los conflictos de borrador. */
  private static final String RUBRIC = "rubric";
  /** Prompts aprobados por versión. */
  private final RubricDetailedPromptPort prompts;
  /** Borradores del asistente, para saber el origen. */
  private final AuthoringJobStore jobs;
  /** Lector del borrador guardado. */
  private final ObjectMapper mapper;
  /** Reloj de la aprobación. */
  private final Clock clock;

  /** @param promptsParam prompts aprobados
   * @param jobsParam trabajos del asistente
   * @param mapperParam lector JSON */
  @Autowired
  public DetailedPromptApprovalService(RubricDetailedPromptPort promptsParam, AuthoringJobStore jobsParam,
      ObjectMapper mapperParam) {
    this(promptsParam, jobsParam, mapperParam, Clock.systemUTC());
  }

  /** @param promptsParam prompts aprobados
   * @param jobsParam trabajos del asistente
   * @param mapperParam lector JSON
   * @param clockParam reloj de la aprobación */
  DetailedPromptApprovalService(RubricDetailedPromptPort promptsParam, AuthoringJobStore jobsParam,
      ObjectMapper mapperParam, Clock clockParam) {
    this.prompts = promptsParam;
    this.jobs = jobsParam;
    this.mapper = mapperParam;
    this.clock = clockParam;
  }

  /** @param request versión, texto y borrador de origen
   * @param actor quien aprueba
   * @return lo aprobado, o vacío si la versión no es del curso
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException si la
   *     versión ya no está en borrador (409) o el prompt es inválido (422) */
  public Optional<ApprovedDetailedPrompt> approve(Approval request, CallerIdentity actor) {
    var state = prompts.stateOf(request.courseId(), request.versionId());
    if (state.isEmpty()) {
      return Optional.empty();
    }
    if (!"DRAFT".equals(state.get())) {
      throw CatalogCodes.resourceConflict(CatalogCodes.LLM_RESOURCE_NOT_DRAFT,
          "Solo se aprueba el prompt de una rúbrica en borrador", RUBRIC);
    }
    var source = draft(request.courseId(), request.sourceDraftId());
    String origin = source.filter(d -> d.detailedPrompt().equals(request.detailedPrompt())).isPresent()
        ? ApprovedDetailedPrompt.GENERATED : ApprovedDetailedPrompt.EDITED;
    ApprovedDetailedPrompt approved;
    try {
      approved = new ApprovedDetailedPrompt(request.versionId(), request.detailedPrompt(), origin,
          source.map(PromptDraftResult::generatorVersion).orElse(null),
          new ApprovedDetailedPrompt.Approval(actor.delegatedUserId(), Instant.now(clock)));
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable(invalid);
    }
    if (!prompts.approve(request.courseId(), approved)) {
      throw CatalogCodes.resourceConflict(CatalogCodes.LLM_RESOURCE_NOT_DRAFT,
          "La rúbrica dejó de estar en borrador", RUBRIC);
    }
    return Optional.of(approved);
  }

  /** @param courseId curso
   * @param versionId versión de rúbrica
   * @return el prompt aprobado, si lo hay */
  public Optional<ApprovedDetailedPrompt> find(UUID courseId, UUID versionId) {
    return prompts.find(courseId, versionId);
  }

  private Optional<PromptDraftResult> draft(UUID courseId, UUID draftId) {
    if (draftId == null) {
      return Optional.empty();
    }
    return jobs.find(courseId, AuthoringJobKind.PROMPT_DRAFT, draftId)
        .map(job -> job.payload().result())
        .map(this::read);
  }

  private PromptDraftResult read(String json) {
    try {
      return mapper.readValue(json, PromptDraftResult.class);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("El borrador guardado es ilegible", e);
    }
  }

  /** @param courseId curso
   * @param versionId versión de rúbrica en borrador
   * @param detailedPrompt texto que aprueba el docente
   * @param sourceDraftId borrador del asistente del que parte, o {@code null} */
  public record Approval(UUID courseId, UUID versionId, String detailedPrompt, UUID sourceDraftId) { }
}
