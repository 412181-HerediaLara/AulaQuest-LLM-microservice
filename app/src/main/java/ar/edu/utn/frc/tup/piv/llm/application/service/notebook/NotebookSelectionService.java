package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSelectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatSources;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceSelection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Selección de fuentes de cada conversación del cuaderno. Guardar valida que
 * las ids sean del alumno en el curso, sin decir cuál falló; leer descarta lo
 * que ya no existe (una fuente propia borrada, un documento retirado o fuera
 * de su alcance) sin borrar nada de lo guardado. */
@Service
public class NotebookSelectionService {
  /** Persistencia de las selecciones. */
  private final NotebookSelectionPort selections;
  /** Dueño de cada conversación. */
  private final NotebookConversationService conversations;
  /** Documentos del curso que el alumno puede elegir. */
  private final AgentChatSources courseSources;
  /** Fuentes propias del alumno. */
  private final NotebookSourceService ownSources;

  /** @param selectionsParam persistencia de las selecciones
   * @param conversationsParam dueño de cada conversación
   * @param courseSourcesParam documentos del curso que el alumno puede elegir
   * @param ownSourcesParam fuentes propias del alumno */
  public NotebookSelectionService(NotebookSelectionPort selectionsParam,
      NotebookConversationService conversationsParam, AgentChatSources courseSourcesParam,
      NotebookSourceService ownSourcesParam) {
    this.selections = selectionsParam;
    this.conversations = conversationsParam;
    this.courseSources = courseSourcesParam;
    this.ownSources = ownSourcesParam;
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación, o {@code null} para la de por defecto
   * @return lo que eligió, sin lo que ya no existe; todo el material si no eligió nada */
  public NotebookSourceSelection get(UUID courseCohortId, CallerIdentity student, UUID conversationId) {
    conversations.requireOwned(courseCohortId, student, conversationId);
    var stored = selections.find(courseCohortId, student.delegatedUserId(), conversationId);
    return stored.map(selection -> alive(courseCohortId, student, selection)).orElse(NotebookSourceSelection.ALL);
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación, o {@code null} para la de por defecto
   * @param requested lo que quiere usar la conversación
   * @return lo guardado; 404 si alguna fuente no es del alumno en el curso */
  public NotebookSourceSelection save(UUID courseCohortId, CallerIdentity student, UUID conversationId,
      NotebookSourceSelection requested) {
    conversations.requireOwned(courseCohortId, student, conversationId);
    Set<UUID> documents = courseDocuments(courseCohortId, student);
    Set<UUID> own = ownIds(courseCohortId, student);
    boolean unknownDocument = requested.documentIds() != null && !documents.containsAll(requested.documentIds());
    if (unknownDocument || !own.containsAll(requested.ownSourceIds())) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Fuente no encontrada");
    }
    selections.save(courseCohortId, student.delegatedUserId(), conversationId, requested);
    return requested;
  }

  private NotebookSourceSelection alive(UUID courseCohortId, CallerIdentity student,
      NotebookSourceSelection selection) {
    Set<UUID> documents = courseDocuments(courseCohortId, student);
    Set<UUID> own = ownIds(courseCohortId, student);
    List<UUID> keptDocuments = selection.documentIds() == null ? null
        : selection.documentIds().stream().filter(documents::contains).toList();
    return new NotebookSourceSelection(keptDocuments, selection.ownSourceIds().stream().filter(own::contains).toList());
  }

  private Set<UUID> courseDocuments(UUID courseCohortId, CallerIdentity student) {
    return courseSources.list(courseCohortId, student).stream().map(AgentChatSources.Source::id)
        .collect(Collectors.toSet());
  }

  private Set<UUID> ownIds(UUID courseCohortId, CallerIdentity student) {
    return ownSources.list(courseCohortId, student).stream().map(NotebookSource::id).collect(Collectors.toSet());
  }
}
