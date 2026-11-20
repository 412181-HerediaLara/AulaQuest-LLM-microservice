package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionLimits;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSelectionService;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceSelection;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Selección de fuentes de cada conversación del cuaderno, guardada en el
 * servidor. {@code default} es la conversación por defecto, la implícita.
 * Solo el alumno activo del curso, por sí mismo. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook/conversations/{conversationId}/sources")
public class NotebookSelectionController {
  /** Permiso para leer la selección. */
  private static final String READ = "llm.conversation.read";
  /** Permiso para cambiar la selección. */
  private static final String WRITE = "llm.conversation.write";
  /** La conversación por defecto en la ruta. */
  private static final String DEFAULT_CONVERSATION = "default";
  /** Fuentes propias que admite una pregunta. */
  private static final int MAX_OWN_SOURCES = 10;

  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Selección de fuentes de cada conversación. */
  private final NotebookSelectionService selections;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param selectionsParam selección de fuentes de cada conversación */
  public NotebookSelectionController(NotebookAccess accessParam, NotebookSelectionService selectionsParam) {
    this.access = accessParam;
    this.selections = selectionsParam;
  }

  /** @param courseId cohorte
   * @param conversationId conversación, o {@code default}
   * @return lo que usa la conversación, sin lo que ya no existe */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping
  public SelectionView get(@PathVariable UUID courseId, @PathVariable String conversationId) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    return SelectionView.of(selections.get(courseId, student, conversation(conversationId)));
  }

  /** @param courseId cohorte
   * @param conversationId conversación, o {@code default}
   * @param request fuentes que usa la conversación
   * @return lo guardado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PutMapping
  public SelectionView save(@PathVariable UUID courseId, @PathVariable String conversationId,
      @Valid @RequestBody SelectionRequest request) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var saved = selections.save(courseId, student, conversation(conversationId),
        new NotebookSourceSelection(request.documentIds(), request.ownSourceIds()));
    return SelectionView.of(saved);
  }

  // default (obsoleto) es la conversación más reciente; lo que no es default ni
  // una id es una conversación que no existe.
  private static UUID conversation(String value) {
    if (DEFAULT_CONVERSATION.equals(value)) {
      return null;
    }
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException notAnId) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Conversación no encontrada", notAnId);
    }
  }

  /** @param documentIds documentos del curso; {@code null} para todo el material
   * @param ownSourceIds fuentes propias */
  public record SelectionRequest(
      @JsonProperty("document_ids")
      @Size(max = AgentMentionLimits.CHAT_MAX_SOURCES,
          message = "document_ids admite hasta " + AgentMentionLimits.CHAT_MAX_SOURCES + " fuentes")
      List<@NotNull UUID> documentIds,
      @JsonProperty("own_source_ids")
      @NotNull(message = "own_source_ids es obligatorio")
      @Size(max = MAX_OWN_SOURCES, message = "own_source_ids admite hasta " + MAX_OWN_SOURCES + " fuentes")
      List<@NotNull UUID> ownSourceIds) { }

  /** @param documentIds documentos del curso; {@code null} para todo el material
   * @param ownSourceIds fuentes propias */
  public record SelectionView(@JsonProperty("document_ids") List<UUID> documentIds,
      @JsonProperty("own_source_ids") List<UUID> ownSourceIds) {
    /** @param selection selección del servicio
     * @return cómo se ve */
    static SelectionView of(NotebookSourceSelection selection) {
      return new SelectionView(selection.documentIds(), selection.ownSourceIds());
    }
  }
}
