package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort.Trace;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NoteFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookNote;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import java.util.Optional;
import java.util.UUID;

/** Notas propias de los alumnos: la fuente y el texto que escribieron. Todo se
 * acota por curso y alumno, como las demás fuentes del cuaderno. */
public interface NotebookNotePort {

  // Una nota nueva y su trazabilidad. `//` y no Javadoc: PMD CommentSize topa
  // el Javadoc en 6 líneas.
  // - courseCohortId: curso; learnerId: alumno dueño.
  // - name: título, que es el nombre de la fuente.
  // - format: formato en que está escrita.
  // - body: texto de la nota; hash: huella SHA-256 del texto.
  // - trace: identificadores del pedido.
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

  /** @param courseCohortId curso
   * @param learnerId alumno dueño
   * @param messageId resumen del agente
   * @return la nota que se guardó desde ese resumen, si hay una */
  Optional<NotebookSource> findGenerated(UUID courseCohortId, UUID learnerId, UUID messageId);

  /** Serializa hasta el fin de la transacción a quienes guardan el mismo
   * resumen: el segundo espera y después encuentra la nota del primero.
   * @param messageId resumen del agente */
  void lockSummary(UUID messageId);

  /** Recuerda de qué resumen salió la nota, si no lo sabía ya.
   * @param sourceId nota
   * @param messageId resumen del agente */
  void markGenerated(UUID sourceId, UUID messageId);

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
