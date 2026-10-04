package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import java.util.List;
import java.util.UUID;

/** Contexto del material del curso para el tutor (EP-05), con la misma regla
 * de respaldo que el chat RAG (LLM-EP09-H04, #3961): los fragmentos que lo
 * respaldan, sus citas y el veredicto de la {@code SupportPolicy}. Todavía no
 * lo usa el tutor: cablearlo cambia lo que recibe Tema 05 y se decide aparte. */
public interface TutorRagContextPort {
  /** @param courseCohortId cohorte del alumno (partición obligatoria)
   * @param question pregunta o mensaje del alumno
   * @return el contexto; sin material o sin respaldo, fragmentos y citas vacíos
   *     y un {@link SupportAssessment.InsufficientSupport} */
  RagContext contextFor(UUID courseCohortId, String question);

  /** @param fragments fragmentos que respaldan la respuesta (vacía sin respaldo)
   * @param citations fuente y página de cada fragmento, en el mismo orden
   * @param support veredicto de la política de respaldo vigente */
  record RagContext(
      List<DocumentChunk> fragments, List<Citation> citations, SupportAssessment support) {
    /** Copia defensivamente las listas. */
    public RagContext {
      fragments = List.copyOf(fragments);
      citations = List.copyOf(citations);
    }
  }

  /** @param documentId documento citado
   * @param documentName nombre del documento
   * @param pageNumber página del fragmento
   * @param chunkIndex índice del fragmento en el documento
   * @param score similitud con la pregunta */
  record Citation(
      UUID documentId, String documentName, int pageNumber, int chunkIndex, double score) { }
}
