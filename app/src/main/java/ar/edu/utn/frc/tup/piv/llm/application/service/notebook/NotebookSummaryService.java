package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookNotePort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSummary;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Guarda un resumen del agente como nota propia (SDD 19, F10): toma el texto
 * del mensaje guardado, nunca uno que mande el cliente, y lo suma como una
 * nota Markdown con sus fuentes al final. Es una nota más: mismo tope, mismos
 * límites y misma lectura. Guardar dos veces el mismo resumen devuelve la
 * misma nota. */
@Service
public class NotebookSummaryService {
  /** Formato de la nota que se guarda. */
  private static final String NOTE_FORMAT = "md";

  /** Historial del chat del agente. */
  private final AgentChatPort chats;
  /** Notas y su procedencia. */
  private final NotebookNotePort notes;
  /** Alta de notas, con su tope y sus límites. */
  private final NotebookNoteService noteService;

  /** @param chatsParam historial del chat del agente
   * @param notesParam notas y su procedencia
   * @param noteServiceParam alta de notas */
  public NotebookSummaryService(AgentChatPort chatsParam, NotebookNotePort notesParam,
      NotebookNoteService noteServiceParam) {
    this.chats = chatsParam;
    this.notes = notesParam;
    this.noteService = noteServiceParam;
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @param messageId resumen del agente
   * @param title título de la nota, o {@code null} para usar el del resumen
   * @return la nota, en cola si es nueva; 404 si el mensaje no es un resumen suyo */
  @Transactional
  public NotebookSource saveAsNote(UUID courseCohortId, CallerIdentity student, UUID messageId, String title) {
    UUID learner = student.delegatedUserId();
    var summary = chats.agentMessage(courseCohortId, learner, messageId)
        .filter(message -> NotebookSummary.isSummary(message.kind()))
        .orElseThrow(() -> new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND,
            "Resumen no encontrado", Map.of("messageId", messageId.toString())));
    // Dos guardados a la vez del mismo resumen: el segundo espera acá y
    // encuentra la nota del primero, en vez de chocar con el índice único.
    notes.lockSummary(messageId);
    var saved = notes.findGenerated(courseCohortId, learner, messageId);
    if (saved.isPresent()) {
      return saved.get();
    }
    var cited = summary.citations().stream()
        .map(citation -> new NotebookSummary.Cited(citation.documentName(), citation.pageNumber())).toList();
    String name = title == null || title.isBlank() ? NotebookSummary.title(summary.content()) : title.strip();
    var source = noteService.create(courseCohortId, student, new NotebookNoteService.NoteDraft(name,
        NotebookSummary.noteBody(summary.content(), cited), NOTE_FORMAT));
    notes.markGenerated(source.id(), messageId);
    return source.generated() ? source : withGenerated(source);
  }

  private static NotebookSource withGenerated(NotebookSource source) {
    return new NotebookSource(source.id(), source.courseCohortId(), source.learnerId(), source.kind(),
        source.name(), source.sourceUrl(), source.state(), source.failureCode(), source.createdAt(), true);
  }
}
