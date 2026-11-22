package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourceTextPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookPageText;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookTextJoiner;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** El texto que se leyó de una fuente propia, para que el alumno la vea. Sirve
 * también para las fuentes sin original guardado y para links y notas. */
@Service
public class NotebookSourceTextService {
  /** Fuentes propias: valida que la fuente sea del alumno. */
  private final NotebookSourceService sources;
  /** Fragmentos leídos. */
  private final NotebookSourceTextPort texts;
  /** Solapamiento con que se partieron los fragmentos. */
  private final int overlap;

  /** @param sourcesParam fuentes propias
   * @param textsParam fragmentos leídos
   * @param chunkerParam partición con que se leyeron */
  public NotebookSourceTextService(NotebookSourceService sourcesParam, NotebookSourceTextPort textsParam,
      TextChunker chunkerParam) {
    this.sources = sourcesParam;
    this.texts = textsParam;
    this.overlap = chunkerParam.chunkOverlap();
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @param sourceId fuente propia
   * @return la fuente con su texto por página; sin páginas si no está lista */
  public SourceText read(UUID courseCohortId, CallerIdentity student, UUID sourceId) {
    NotebookSource source = sources.get(courseCohortId, student, sourceId);
    if (source.state() != NotebookSourceState.READY) {
      return new SourceText(source, List.of());
    }
    return new SourceText(source, NotebookTextJoiner.join(
        texts.fragments(sourceId, courseCohortId, student.delegatedUserId()), overlap));
  }

  /** @param source fuente propia
   * @param pages texto leído, por página */
  public record SourceText(NotebookSource source, List<NotebookPageText> pages) { }
}
