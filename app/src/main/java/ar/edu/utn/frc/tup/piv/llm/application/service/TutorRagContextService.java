package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** {@link TutorRagContextPort} sobre la recuperación por cohorte que ya existe
 * ({@link RagQueryService}) y la política de respaldo editable por ADMIN: el
 * tutor y el chat RAG deciden igual cuándo el material alcanza (#3961). */
@Service
public class TutorRagContextService implements TutorRagContextPort {
  /** Recuperación aislada por cohorte, sin el umbral propio del agente. */
  private final RagQueryService ragQuery;

  /** Política de respaldo vigente. */
  private final SupportPolicyPort supportPolicies;

  /** @param ragQueryParam recuperación aislada por cohorte
   * @param supportPoliciesParam política de respaldo vigente */
  public TutorRagContextService(
      RagQueryService ragQueryParam, SupportPolicyPort supportPoliciesParam) {
    this.ragQuery = ragQueryParam;
    this.supportPolicies = supportPoliciesParam;
  }

  /** Recupera el contexto de la cohorte y lo evalúa contra la política de
   * respaldo vigente; si no alcanza, devuelve contexto vacío con la abstención.
   *
   * @param courseCohortId cohorte cuyo material se consulta
   * @param question pregunta del alumno
   * @return evidencia y citas, o la evaluación de respaldo insuficiente */
  @Override
  public RagContext contextFor(UUID courseCohortId, String question) {
    return contextFor(courseCohortId, question, null);
  }

  /** Recupera el contexto solo de los documentos permitidos de la cohorte.
   *
   * @param courseCohortId cohorte cuyo material se consulta
   * @param question pregunta del alumno
   * @param allowedDocuments documentos permitidos, o {@code null} para todos
   * @return evidencia y citas, o la evaluación de respaldo insuficiente */
  @Override
  public RagContext contextFor(UUID courseCohortId, String question, Set<UUID> allowedDocuments) {
    SupportPolicy policy = supportPolicies.current();
    List<DocumentChunk> retrieved =
        ragQuery.retrieveCohortContext(
            courseCohortId, question, policy.topK(), supportPolicies.excludeSuspectChunks(),
            allowedDocuments);
    SupportAssessment support = policy.evaluate(retrieved);
    return switch (support) {
      case SupportAssessment.Supported supported ->
          new RagContext(supported.evidence(), citations(supported.evidence()), support, true);
      case SupportAssessment.InsufficientSupport insufficient ->
          new RagContext(List.of(), List.of(), insufficient, !retrieved.isEmpty());
    };
  }

  private static List<Citation> citations(List<DocumentChunk> evidence) {
    return evidence.stream()
        .map(
            chunk ->
                new Citation(
                    chunk.documentId(),
                    chunk.documentName(),
                    chunk.pageNumber(),
                    chunk.chunkIndex(),
                    chunk.similarityScore()))
        .toList();
  }
}
