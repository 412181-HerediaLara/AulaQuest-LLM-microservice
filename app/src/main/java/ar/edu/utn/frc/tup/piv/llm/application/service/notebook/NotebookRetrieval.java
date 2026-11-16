package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookChunkSearchPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagReranker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.StructuralNoiseFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/** Recuperación combinada sobre las fuentes del curso y las propias
 * del alumno. */
@Service
public class NotebookRetrieval {

  /** Plazo de la vectorización de la pregunta. */
  private static final Duration TIMEOUT = Duration.ofSeconds(15);
  /** Múltiplo de candidatos que se piden por cada fragmento que se quiere. */
  private static final int CANDIDATE_FACTOR = 3;
  /** Mínimo de candidatos que se piden al corpus. */
  private static final int MIN_CANDIDATES = 10;
  /** Consulta sobre el material del curso. */
  private final RagQueryService courseQuery;
  /** Búsqueda sobre las fuentes propias del alumno. */
  private final NotebookChunkSearchPort ownSearch;
  /** Vectorización de la pregunta. */
  private final EmbeddingInvocationService embeddings;

  /** @param courseQueryParam consulta sobre el material del curso
   * @param ownSearchParam búsqueda sobre fuentes propias
   * @param embeddingsParam servicio de embeddings */
  public NotebookRetrieval(
      RagQueryService courseQueryParam,
      NotebookChunkSearchPort ownSearchParam,
      EmbeddingInvocationService embeddingsParam) {
    this.courseQuery = courseQueryParam;
    this.ownSearch = ownSearchParam;
    this.embeddings = embeddingsParam;
  }

  /** Resultado de la recuperación combinada.
   *
   * @param evidence fragmentos que respaldan la respuesta
   * @param nearby fragmentos cercanos si no hay respaldo suficiente */
  public record Result(List<DocumentChunk> evidence, List<DocumentChunk> nearby) {
    /** Copia defensiva. */
    public Result {
      evidence = List.copyOf(evidence);
      nearby = List.copyOf(nearby);
    }
  }

  /** @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param question texto de la consulta
   * @param courseDocuments documentos del curso permitidos
   * @param ownSources fuentes propias permitidas */
  public record Query(UUID courseCohortId, CallerIdentity student, String question,
      Set<UUID> courseDocuments, Set<UUID> ownSources) { }

  /** @param query pregunta y material habilitado
   * @param policy política de respaldo vigente
   * @return resultado con evidencia o fragmentos cercanos */
  public Result retrieve(Query query, SupportPolicy policy) {
    UUID courseCohortId = query.courseCohortId();
    CallerIdentity student = query.student();
    String question = query.question();
    Set<UUID> courseDocuments = query.courseDocuments();
    Set<UUID> ownSources = query.ownSources();
    List<DocumentChunk> candidates = new ArrayList<>();

    if (courseDocuments != null && !courseDocuments.isEmpty()) {
      candidates.addAll(courseQuery.retrieveCohortContext(
          courseCohortId, question, candidateLimit(policy.topK()), true, courseDocuments));
    }

    if (ownSources != null && !ownSources.isEmpty()) {
      var current = AiCallScope.current();
      var attribution = courseCohortId.equals(current.courseCohortId()) ? current
          : new AiCallAttribution(AiCallDomain.AGENT, courseCohortId, student.delegatedUserId());
      EmbeddingResult embeddingResult = AiCallScope.with(attribution, () -> embeddings.embed(question, TIMEOUT));
      String currentModel = embeddingResult.model();
      candidates.addAll(ownSearch.search(new NotebookChunkSearchPort.Query(courseCohortId,
          student.delegatedUserId(), embeddingResult.vector(), candidateLimit(policy.topK()),
          ownSources, currentModel)));
    }

    if (candidates.isEmpty()) {
      return new Result(List.of(), List.of());
    }

    List<DocumentChunk> clean = candidates.stream()
        .filter(c -> !StructuralNoiseFilter.isStructuralNoise(c))
        .toList();
    if (clean.isEmpty()) {
      return new Result(List.of(), List.of());
    }

    List<DocumentChunk> reranked = RagReranker.rerank(clean, question);
    List<DocumentChunk> sufficient = reranked.stream()
        .filter(c -> c.similarityScore() >= policy.minScore())
        .limit(policy.topK())
        .toList();

    SupportAssessment support = policy.evaluate(sufficient);
    if (support instanceof SupportAssessment.Supported supported) {
      return new Result(supported.evidence(), List.of());
    }

    List<DocumentChunk> nearby = Stream.concat(sufficient.stream(),
            reranked.stream().filter(c -> c.similarityScore() < policy.minScore()))
        .filter(c -> !Double.isNaN(c.similarityScore()))
        .sorted(Comparator.comparingDouble(DocumentChunk::similarityScore).reversed())
        .toList();
    return new Result(List.of(), nearby);
  }

  private static int candidateLimit(int topK) {
    return Math.max(topK * CANDIDATE_FACTOR, MIN_CANDIDATES);
  }
}
