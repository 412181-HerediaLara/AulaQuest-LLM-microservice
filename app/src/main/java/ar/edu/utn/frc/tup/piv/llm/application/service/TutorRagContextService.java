package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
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

  /** Delimitación opcional de documentos por unidad (HU 11990). Puede ser null. */
  private final TutorUnitScope unitScope;

  /** @param ragQueryParam recuperación aislada por cohorte
   * @param supportPoliciesParam política de respaldo vigente
   * @param unitScopeParam delimitación opcional de documentos por unidad */
  @Autowired
  public TutorRagContextService(
      RagQueryService ragQueryParam,
      SupportPolicyPort supportPoliciesParam,
      @Nullable TutorUnitScope unitScopeParam) {
    this.ragQuery = ragQueryParam;
    this.supportPolicies = supportPoliciesParam;
    this.unitScope = unitScopeParam;
  }

  /** Sin alcance por unidad.
   * @param ragQueryParam recuperación aislada por cohorte
   * @param supportPoliciesParam política de respaldo vigente */
  public TutorRagContextService(
      RagQueryService ragQueryParam, SupportPolicyPort supportPoliciesParam) {
    this(ragQueryParam, supportPoliciesParam, null);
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
    RagQueryService.Ranked retrieved =
        ragQuery.rankedCohortContextWithNearby(
            courseCohortId, question, policy, supportPolicies.excludeSuspectChunks(),
            allowedDocuments);
    return buildContext(policy, retrieved);
  }

  /** Variante con sección del desafío para acotar el material por unidad (HU 11990).
   *
   * @param courseCohortId cohorte del alumno (partición obligatoria)
   * @param courseSectionId sección del desafío cuyo orden de unidad se resuelve
   * @param question pregunta o mensaje del alumno
   * @return el contexto recuperado */
  @Override
  public RagContext contextFor(UUID courseCohortId, UUID courseSectionId, String question) {
    if (courseSectionId == null || unitScope == null) {
      return contextFor(courseCohortId, question);
    }
    Optional<Set<UUID>> allowed = unitScope.documentsFor(courseCohortId, courseSectionId);
    if (allowed.isEmpty()) {
      return contextFor(courseCohortId, question);
    }
    return contextFor(courseCohortId, question, allowed.get());
  }

  private static RagContext buildContext(SupportPolicy policy, RagQueryService.Ranked retrieved) {
    SupportAssessment support = policy.evaluate(retrieved.selected());
    boolean materialFound = !retrieved.selected().isEmpty();
    return switch (support) {
      case SupportAssessment.Supported supported ->
          new RagContext(supported.evidence(), citations(supported.evidence()), support, true);
      case SupportAssessment.InsufficientSupport insufficient ->
          new RagContext(List.of(), List.of(), insufficient, materialFound, byScore(retrieved));
    };
  }

  // Lo recuperado sin respaldo, incluido lo que no llegó al umbral, de mayor a
  // menor puntaje (sin NaN), para que el agente sepa de qué trata el curso.
  private static List<DocumentChunk> byScore(RagQueryService.Ranked retrieved) {
    return Stream.concat(
            retrieved.selected().stream(), retrieved.belowThreshold().stream())
        .filter(chunk -> !Double.isNaN(chunk.similarityScore()))
        .sorted(Comparator.comparingDouble(DocumentChunk::similarityScore).reversed())
        .toList();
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
