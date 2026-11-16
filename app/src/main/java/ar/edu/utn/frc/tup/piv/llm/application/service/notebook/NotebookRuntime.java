package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Dependencias del cuaderno que el chat del agente necesita: la búsqueda
 * combinada sobre el material del curso y las fuentes propias del alumno, y
 * las fuentes propias que ya están listas para responder. Es una sola pieza
 * para que el chat del agente no dependa de tres servicios del cuaderno. */
@Component
public class NotebookRuntime {
  /** Búsqueda combinada y política de respaldo vigente. */
  private final NotebookRetrieval retrieval;
  /** Fuentes propias del alumno y su estado. */
  private final NotebookSourceService sources;
  /** Política de respaldo que fija el ADMIN. */
  private final SupportPolicyPort policies;

  /** @param retrievalParam búsqueda combinada sobre ambos corpus
   * @param sourcesParam fuentes propias del alumno
   * @param policiesParam política de respaldo vigente */
  public NotebookRuntime(NotebookRetrieval retrievalParam, NotebookSourceService sourcesParam,
      SupportPolicyPort policiesParam) {
    this.retrieval = retrievalParam;
    this.sources = sourcesParam;
    this.policies = policiesParam;
  }

  /** Fragmentos recuperados para responder una pregunta del cuaderno.
   *
   * @param evidence fragmentos que respaldan la respuesta
   * @param nearby fragmentos cercanos cuando no hay respaldo suficiente */
  public record Retrieved(List<DocumentChunk> evidence, List<DocumentChunk> nearby) {
    /** Copia defensiva para que nadie altere el resultado. */
    public Retrieved {
      evidence = List.copyOf(evidence);
      nearby = List.copyOf(nearby);
    }
  }

  /**
   * Busca en las fuentes del curso elegidas y en las propias del alumno, con la
   * {@link ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy} vigente.
   *
   * @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param question texto de la consulta
   * @param courseDocuments documentos del curso permitidos
   * @param ownSources fuentes propias permitidas
   * @return fragmentos de evidencia o cercanos
   */
  public Retrieved retrieve(UUID courseCohortId, CallerIdentity student, String question,
      Set<UUID> courseDocuments, Set<UUID> ownSources) {
    var result = retrieval.retrieve(courseCohortId, student, question, courseDocuments, ownSources,
        policies.current());
    return new Retrieved(result.evidence(), result.nearby());
  }

  /**
   * @param courseCohortId cohorte
   * @param student alumno autenticado
   * @return identificadores de sus fuentes propias listas para responder
   */
  public Set<UUID> readySourceIds(UUID courseCohortId, CallerIdentity student) {
    return sources.readySourceIds(courseCohortId, student);
  }
}
