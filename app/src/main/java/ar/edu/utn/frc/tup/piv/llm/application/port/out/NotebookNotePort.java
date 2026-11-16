package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort.Trace;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NoteFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookNote;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import java.util.Optional;
import java.util.UUID;

/** Notas propias de los alumnos: la fuente y el texto que escribieron. Todo se
 * acota por curso y alumno, como las demás fuentes del cuaderno. */
@SuppressWarnings("PMD.CommentSize")
public interface NotebookNotePort {

  /** Una nota nueva y su trazabilidad.
   * @param courseCohortId curso
   * @param learnerId alumno dueño
   * @param name título, que es el nombre de la fuente
   * @param format formato en que está escrita
   * @param body texto de la nota
   * @param hash huella SHA-256 del texto
   * @param trace identificadores del pedido */
  record NewNote(UUID courseCohortId, UUID learnerId, String name, NoteFormat format, String body, String hash,
      Trace trace) { }

  /** Nuevo título, formato y texto de una nota ya guardada.
   * @param name título
   * @param format formato
   * @param body texto
   * @param hash huella SHA-256 del texto */
  record Edit(String name, NoteFormat format, String body, String hash) { }

  /** @param note nota nueva
   * @return la fuente guardada, en cola para leerse */
  NotebookSource insert(NewNote note);

  /** @param id fuente
   * @param courseCohortId curso
   * @param learnerId alumno
   * @return la nota, si es de ese alumno en ese curso y es una nota */
  Optional<NotebookNote> find(UUID id, UUID courseCohortId, UUID learnerId);

  /** Reemplaza el texto, descarta lo leído y reencola; anula el reclamo del worker.
   * @param id fuente
   * @param courseCohortId curso
   * @param learnerId alumno
   * @param edit título, formato y texto nuevos
   * @return si la nota existía y se actualizó */
  boolean update(UUID id, UUID courseCohortId, UUID learnerId, Edit edit);
}
