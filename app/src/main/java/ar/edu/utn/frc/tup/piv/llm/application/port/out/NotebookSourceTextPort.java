package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookPageText;
import java.util.List;
import java.util.UUID;

/** Texto leído de las fuentes propias del cuaderno, acotado por curso y alumno. */
public interface NotebookSourceTextPort {

  /** @param sourceId fuente
   * @param courseCohortId curso
   * @param learnerId alumno dueño
   * @return sus fragmentos en orden de página y de índice */
  List<NotebookPageText> fragments(UUID sourceId, UUID courseCohortId, UUID learnerId);
}
