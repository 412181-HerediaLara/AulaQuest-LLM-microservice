package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Contexto del material del curso para el tutor (EP-05), con la misma regla
 * de respaldo que el chat RAG (LLM-EP09-H04, #3961): los fragmentos que lo
 * respaldan, sus citas y el veredicto de la {@code SupportPolicy}. Lo usa la
 * capa 3 del tutor (#4398), apagada por defecto. */
public interface TutorRagContextPort {
  /** @param courseCohortId cohorte del alumno (partición obligatoria)
   * @param question pregunta o mensaje del alumno
   * @return el contexto; sin material o sin respaldo, fragmentos y citas vacíos
   *     y un {@link SupportAssessment.InsufficientSupport} */
  RagContext contextFor(UUID courseCohortId, String question);

  /** Contexto acotado por orden de unidad de la sección (HU 11990).
   * @param courseCohortId cohorte del alumno (partición obligatoria)
   * @param courseSectionId sección del desafío, o {@code null}
   * @param question pregunta o mensaje del alumno
   * @return contexto resuelto para el tutor */
  default RagContext contextFor(UUID courseCohortId, UUID courseSectionId, String question) {
    return contextFor(courseCohortId, question);
  }

  /** Igual que {@link #contextFor(UUID, String)}, buscando solo en algunos
   * documentos de la cohorte (el agente en lugares públicos).
   * @param courseCohortId cohorte del alumno (partición obligatoria)
   * @param question pregunta o mensaje del alumno
   * @param allowedDocuments documentos permitidos; vacía no deja ninguno
   * @return el contexto sobre esos documentos */
  RagContext contextFor(UUID courseCohortId, String question, Set<UUID> allowedDocuments);

  /** @param fragments fragmentos que respaldan la respuesta (vacía sin respaldo)
   * @param citations fuente y página de cada fragmento, en el mismo orden
   * @param support veredicto de la política de respaldo vigente
   * @param materialFound si un fragmento de la cohorte alcanzó el umbral de puntaje
   * @param nearby sin respaldo, lo recuperado por puntaje; no es fuente */
  record RagContext(
      List<DocumentChunk> fragments,
      List<Citation> citations,
      SupportAssessment support,
      boolean materialFound,
      List<DocumentChunk> nearby) {
    /** Copia defensivamente las listas. */
    public RagContext {
      fragments = List.copyOf(fragments);
      citations = List.copyOf(citations);
      nearby = List.copyOf(nearby);
    }

    /** Sin fragmentos cercanos, como antes de que el agente los usara.
     * @param fragmentsParam fragmentos que respaldan la respuesta
     * @param citationsParam fuente y página de cada fragmento
     * @param supportParam veredicto de la política de respaldo vigente
     * @param materialFoundParam si un fragmento alcanzó el umbral de puntaje */
    public RagContext(
        List<DocumentChunk> fragmentsParam,
        List<Citation> citationsParam,
        SupportAssessment supportParam,
        boolean materialFoundParam) {
      this(fragmentsParam, citationsParam, supportParam, materialFoundParam, List.of());
    }

    /** Sin el dato de la búsqueda: asume que hubo material, como antes.
     * @param fragmentsParam fragmentos que respaldan la respuesta
     * @param citationsParam fuente y página de cada fragmento
     * @param supportParam veredicto de la política de respaldo vigente */
    public RagContext(
        List<DocumentChunk> fragmentsParam,
        List<Citation> citationsParam,
        SupportAssessment supportParam) {
      this(fragmentsParam, citationsParam, supportParam, true);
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
