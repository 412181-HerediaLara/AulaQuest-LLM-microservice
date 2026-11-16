package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookNotePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookNotePort.Edit;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookNotePort.NewNote;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort.Trace;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NoteFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookNote;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookUploads;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Las notas que el alumno escribe en el cuaderno: las crea, las lee y las
 * edita. Una nota es una fuente propia más, así que cuenta para el tope, se
 * renombra, se etiqueta y se borra por las rutas de las demás fuentes. Es
 * privada de él y escribirla no gasta créditos ni preguntas: la lectura la
 * hace el worker con el modelo de embeddings de la cohorte. */
@Service
public class NotebookNoteService {
  /** Notas propias. */
  private final NotebookNotePort notes;
  /** Fuentes propias: tope y duplicados. */
  private final NotebookSourcePort sources;
  /** Límites del cuaderno. */
  private final NotebookSettings settings;

  /** Resultado de editar una nota.
   * @param source la fuente, con su estado
   * @param reindexed si el texto o el formato cambiaron y la nota volvió a la cola */
  public record Edited(NotebookSource source, boolean reindexed) { }

  /** @param notesParam notas propias
   * @param sourcesParam fuentes propias
   * @param settingsParam límites del cuaderno */
  public NotebookNoteService(NotebookNotePort notesParam, NotebookSourcePort sourcesParam,
      NotebookSettings settingsParam) {
    this.notes = notesParam;
    this.sources = sourcesParam;
    this.settings = settingsParam;
  }

  /** Título, texto y formato de una nota, tal como los escribe el alumno.
   * @param title título, que es el nombre de la fuente
   * @param content texto de la nota
   * @param formatName {@code txt}, {@code md} o {@code html} */
  public record NoteDraft(String title, String content, String formatName) { }

  /** Suma una nota; el mismo texto dos veces devuelve la fuente que ya está.
   * @param courseCohortId curso
   * @param student alumno autenticado
   * @param draft título, texto y formato
   * @return la fuente, en cola para leerse */
  @Transactional
  public NotebookSource create(UUID courseCohortId, CallerIdentity student, NoteDraft draft) {
    String title = draft.title();
    String content = draft.content();
    String formatName = draft.formatName();
    NoteFormat format = validated(content, formatName);
    String hash = NotebookNote.hashOf(content);
    UUID learner = student.delegatedUserId();
    // Con el lock, dos altas a la vez no pasan juntas el tope ni el duplicado.
    sources.lockOwner(courseCohortId, learner);
    var existing = sources.findByHash(courseCohortId, learner, hash);
    if (existing.isPresent()) {
      return existing.get();
    }
    if (sources.count(courseCohortId, learner) >= settings.maxOwnSources()) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_LIMIT_REACHED,
          "Ya tenés el máximo de fuentes propias", Map.of("maxOwnSources", settings.maxOwnSources()));
    }
    try {
      return notes.insert(new NewNote(courseCohortId, learner, NotebookUploads.displayName(title), format,
          content, hash, new Trace(student.requestId(), student.traceparent())));
    } catch (DuplicateKeyException concurrent) {
      // Dos pedidos iguales a la vez: gana uno y el otro devuelve esa misma fuente.
      return sources.findByHash(courseCohortId, learner, hash).orElseThrow(() -> concurrent);
    }
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @param sourceId fuente
   * @return la nota; 404 si no existe, es de otro alumno o no es una nota */
  public NotebookNote get(UUID courseCohortId, CallerIdentity student, UUID sourceId) {
    return notes.find(sourceId, courseCohortId, student.delegatedUserId())
        .orElseThrow(() -> notFound(sourceId));
  }

  /** Reemplaza la nota; si cambian texto o formato la reencola, si no solo renombra.
   * @param courseCohortId curso
   * @param student alumno autenticado
   * @param sourceId nota
   * @param draft título, texto y formato nuevos
   * @return la fuente, y si volvió a la cola */
  public Edited update(UUID courseCohortId, CallerIdentity student, UUID sourceId, NoteDraft draft) {
    String title = draft.title();
    String content = draft.content();
    String formatName = draft.formatName();
    UUID learner = student.delegatedUserId();
    NotebookNote current = get(courseCohortId, student, sourceId);
    NoteFormat format = validated(content, formatName);
    String name = NotebookUploads.displayName(title);
    if (current.content().equals(content) && current.format() == format) {
      if (!current.source().name().equals(name)) {
        sources.rename(sourceId, courseCohortId, learner, name);
      }
      return new Edited(find(courseCohortId, student, sourceId), false);
    }
    String hash = NotebookNote.hashOf(content);
    var sameContent = sources.findByHash(courseCohortId, learner, hash);
    if (sameContent.isPresent() && !sameContent.get().id().equals(sourceId)) {
      throw duplicate();
    }
    try {
      if (!notes.update(sourceId, courseCohortId, learner, new Edit(name, format, content, hash))) {
        throw notFound(sourceId);
      }
    } catch (DuplicateKeyException concurrent) {
      // Otra nota con el mismo contenido ganó la carrera: se conserva la causa.
      throw duplicate(concurrent);
    }
    return new Edited(find(courseCohortId, student, sourceId), true);
  }

  private NoteFormat validated(String content, String formatName) {
    NoteFormat format = NoteFormat.parse(formatName).orElseThrow(
        () -> unsupported("El formato de la nota debe ser txt, md o html"));
    if (content != null && content.length() > settings.maxNoteChars()) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_FILE_TOO_LARGE, "La nota supera el largo máximo",
          Map.of("maxNoteChars", settings.maxNoteChars()));
    }
    if (NotebookNote.tooShort(content)) {
      throw unsupported("La nota tiene muy poco texto: escribí al menos " + NotebookUploads.MIN_TEXT_CHARS
          + " caracteres");
    }
    return format;
  }

  private NotebookSource find(UUID courseCohortId, CallerIdentity student, UUID sourceId) {
    return get(courseCohortId, student, sourceId).source();
  }

  private static CodedException duplicate() {
    return unsupported("Ya tenés una fuente con ese mismo contenido");
  }

  private static CodedException duplicate(Throwable cause) {
    return new CodedException(CatalogCodes.LLM_NOTEBOOK_UNSUPPORTED_SOURCE,
        "Ya tenés una fuente con ese mismo contenido", cause);
  }

  private static CodedException unsupported(String detail) {
    return new CodedException(CatalogCodes.LLM_NOTEBOOK_UNSUPPORTED_SOURCE, detail);
  }

  private static CodedException notFound(UUID sourceId) {
    return new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Fuente no encontrada",
        Map.of("sourceId", sourceId.toString()));
  }
}
