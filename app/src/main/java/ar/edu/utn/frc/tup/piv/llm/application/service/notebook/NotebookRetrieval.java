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
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceBalancedSelection;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.StructuralNoiseFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Recuperación combinada sobre las fuentes del curso y las propias
 * del alumno. Cada fuente elegida con material sobre el umbral llega al
 * modelo con un mínimo de fragmentos (SDD 23). */
@Service
public class NotebookRetrieval {

  /** Trazas de la recuperación: solo ids y conteos, nunca contenido. */
  private static final Logger LOG = LoggerFactory.getLogger(NotebookRetrieval.class);
  /** Fragmentos mínimos por fuente, por defecto. */
  static final int DEFAULT_PER_SOURCE_FLOOR = 2;
  /** Candidatos que se piden a cada fuente, por defecto. */
  static final int DEFAULT_PER_SOURCE_CANDIDATES = 12;
  /** Tope de la evidencia con varias fuentes, por defecto. */
  static final int DEFAULT_MAX_EVIDENCE = 16;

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
  /** Cupo por fuente y tope de la evidencia. */
  private final SourceBalancedSelection.Limits limits;
  /** Candidatos que se piden a cada fuente cuando hay más de una. */
  private final int perSourceCandidates;

  /** @param courseQueryParam consulta sobre el material del curso
   * @param ownSearchParam búsqueda sobre fuentes propias
   * @param embeddingsParam servicio de embeddings */
  public NotebookRetrieval(
      RagQueryService courseQueryParam,
      NotebookChunkSearchPort ownSearchParam,
      EmbeddingInvocationService embeddingsParam) {
    this(courseQueryParam, ownSearchParam, embeddingsParam, new Balance(
        DEFAULT_PER_SOURCE_FLOOR, DEFAULT_PER_SOURCE_CANDIDATES, DEFAULT_MAX_EVIDENCE));
  }

  /** @param courseQueryParam consulta sobre el material del curso
   * @param ownSearchParam búsqueda sobre fuentes propias
   * @param embeddingsParam servicio de embeddings
   * @param floor fragmentos mínimos por fuente con material
   * @param perSourceCandidatesParam candidatos que se piden a cada fuente
   * @param maxEvidence tope de la evidencia con varias fuentes */
  @Autowired
  public NotebookRetrieval(
      RagQueryService courseQueryParam,
      NotebookChunkSearchPort ownSearchParam,
      EmbeddingInvocationService embeddingsParam,
      @Value("${llm.agent.notebook.retrieval.per-source-floor:2}") int floor,
      @Value("${llm.agent.notebook.retrieval.per-source-candidates:12}") int perSourceCandidatesParam,
      @Value("${llm.agent.notebook.retrieval.max-evidence:16}") int maxEvidence) {
    this(courseQueryParam, ownSearchParam, embeddingsParam,
        new Balance(floor, perSourceCandidatesParam, maxEvidence));
  }

  /** @param courseQueryParam consulta sobre el material del curso
   * @param ownSearchParam búsqueda sobre fuentes propias
   * @param embeddingsParam servicio de embeddings
   * @param balance reparto de la evidencia entre las fuentes */
  public NotebookRetrieval(
      RagQueryService courseQueryParam,
      NotebookChunkSearchPort ownSearchParam,
      EmbeddingInvocationService embeddingsParam,
      Balance balance) {
    this.courseQuery = courseQueryParam;
    this.ownSearch = ownSearchParam;
    this.embeddings = embeddingsParam;
    this.limits = new SourceBalancedSelection.Limits(balance.floor(), balance.maxEvidence());
    this.perSourceCandidates = Math.max(0, balance.perSourceCandidates());
  }

  /** Reparto de la evidencia entre las fuentes elegidas
   * ({@code llm.agent.notebook.retrieval.*}).
   *
   * @param floor fragmentos mínimos por fuente con material
   * @param perSourceCandidates candidatos que se piden a cada fuente
   * @param maxEvidence tope de la evidencia con varias fuentes */
  public record Balance(int floor, int perSourceCandidates, int maxEvidence) { }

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
    String question = query.question();
    Set<UUID> courseDocuments = query.courseDocuments();
    Set<UUID> ownSources = query.ownSources();
    List<DocumentChunk> candidates = new ArrayList<>();

    if (courseDocuments != null && !courseDocuments.isEmpty()) {
      candidates.addAll(courseQuery.retrieveCohortContextBalanced(new RagQueryService.BalancedQuery(
          courseCohortId, question, candidateLimit(policy.topK()), perSourceCandidates, true, courseDocuments)));
    }

    if (ownSources != null && !ownSources.isEmpty()) {
      candidates.addAll(ownCandidates(query, candidateLimit(policy.topK())));
    }

    if (candidates.isEmpty()) {
      return logged(courseCohortId, 0, null, new Result(List.of(), List.of()), false);
    }

    List<DocumentChunk> clean = candidates.stream()
        .filter(c -> !StructuralNoiseFilter.isStructuralNoise(c))
        .toList();
    if (clean.isEmpty()) {
      return logged(courseCohortId, candidates.size(), null, new Result(List.of(), List.of()), false);
    }

    List<DocumentChunk> reranked = RagReranker.rerank(clean, question);
    SourceBalancedSelection.Selection selection = SourceBalancedSelection.select(reranked, policy, limits);

    SupportAssessment support = selection.policyFor(policy).evaluate(selection.chunks());
    if (support instanceof SupportAssessment.Supported supported) {
      return logged(courseCohortId, candidates.size(), selection.budget(),
          new Result(supported.evidence(), List.of()), true);
    }

    List<DocumentChunk> nearby = Stream.concat(selection.chunks().stream(),
            reranked.stream().filter(c -> c.similarityScore() < policy.minScore()))
        .filter(c -> !Double.isNaN(c.similarityScore()))
        .toList();
    return logged(courseCohortId, candidates.size(), selection.budget(),
        new Result(List.of(), SourceBalancedSelection.interleaveBySource(nearby)), false);
  }

  // Las fuentes propias: las más parecidas entre todas y, si hay más de una,
  // además las mejores de cada una, con el mismo vector.
  private List<DocumentChunk> ownCandidates(Query query, int limit) {
    UUID courseCohortId = query.courseCohortId();
    UUID learnerId = query.student().delegatedUserId();
    var current = AiCallScope.current();
    var attribution = courseCohortId.equals(current.courseCohortId()) ? current
        : new AiCallAttribution(AiCallDomain.AGENT, courseCohortId, learnerId);
    EmbeddingResult embeddingResult = AiCallScope.with(attribution,
        () -> embeddings.embed(query.question(), TIMEOUT));
    float[] vector = embeddingResult.vector();
    String currentModel = embeddingResult.model();
    Map<UUID, DocumentChunk> union = new LinkedHashMap<>();
    searchOwn(query, vector, limit, query.ownSources(), currentModel, union);
    if (perSourceCandidates > 0 && query.ownSources().size() > 1) {
      for (UUID source : query.ownSources()) {
        searchOwn(query, vector, perSourceCandidates, Set.of(source), currentModel, union);
      }
    }
    return List.copyOf(union.values());
  }

  private void searchOwn(Query query, float[] vector, int topK,
      Set<UUID> allowedSources, String model, Map<UUID, DocumentChunk> union) {
    ownSearch.search(new NotebookChunkSearchPort.Query(query.courseCohortId(),
        query.student().delegatedUserId(), vector, topK, allowedSources, model))
        .forEach(c -> union.putIfAbsent(c.id(), c));
  }

  // presupuesto es null cuando todavía no hubo selección (AC7, SDD 23 §4.5).
  private static Result logged(
      UUID courseCohortId, int candidates, Integer budget, Result result, boolean supported) {
    if (LOG.isInfoEnabled()) {
      Map<UUID, Long> perSource = Stream.concat(result.evidence().stream(), result.nearby().stream())
          .collect(Collectors.groupingBy(DocumentChunk::documentId, LinkedHashMap::new, Collectors.counting()));
      LOG.info("Cuaderno: recuperación cohort={} candidatos={} evidencia={} cercanos={} respaldo={}"
          + " presupuesto={} porFuente={}", courseCohortId, candidates, result.evidence().size(),
          result.nearby().size(), supported, budget == null ? "n/a" : budget, perSource);
    }
    return result;
  }

  private static int candidateLimit(int topK) {
    return Math.max(topK * CANDIDATE_FACTOR, MIN_CANDIDATES);
  }
}
