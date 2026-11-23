package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaximalMarginalRelevanceSelector;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagReranker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.StructuralNoiseFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Servicio de consulta RAG con aislamiento estricto por cohorte (HU
 * LLM-S18-H01 · T2 / T3). */
@Service
public class RagQueryService {
  /** Mensaje cuando falta la política de respaldo. */
  private static final String POLICY_REQUIRED = "policy es obligatoria para recuperar el contexto";

  /** Logger para fallas de embedding y trazas de recuperación por cohorte. */
  private static final Logger LOG = LoggerFactory.getLogger(RagQueryService.class);
  /** Umbral mínimo de similitud por defecto, si no se configura uno. */
  private static final double DEFAULT_MIN_SCORE = 0.30;
  /** Cantidad de fragmentos a recuperar por defecto, si {@code topK} no es
   * positivo. */
  private static final int DEFAULT_TOP_K = 4;
  /** Factor de sobre-recuperación previo al re-ranking y a MMR (SDD 09). */
  static final int RERANK_OVERFETCH_FACTOR = 3;
  /** Tope de candidatos sobre-recuperados por consulta, para acotar el costo. */
  static final int MAX_RERANK_CANDIDATES = 50;
  /** Timeout por defecto de generación del embedding, si no se configura uno
   * explícito. */
  private static final long DEFAULT_TIMEOUT_MS = 8000L;

  /** Repositorio de documentos RAG, para filtrar los activos de la cohorte. */
  private final RagActiveDocumentQueryPort documents;
  /** Genera el embedding de la consulta del alumno. */
  private final EmbeddingInvocationService embeddings;
  /** Almacén vectorial donde se busca la similitud entre consulta. */
  private final VectorStorePort vectorStore;
  /** Timeout aplicado a la generación del embedding de la consulta. */
  private final Duration timeout;
  /** Score mínimo de similitud para considerar un fragmento como respaldo
   * suficiente. */
  private final double minScoreThreshold;
  /** Guarda de modo de IA por cohorte. */
  private final CourseAiGuard guard;

  /** @param documentsParam repositorio de documentos RAG
   * @param embeddingsParam generación de embeddings de la consulta
   * @param vectorStoreParam almacén vectorial de búsqueda por similitud
   * @param timeoutMs timeout de generación del embedding, en milisegundos
   * @param minScoreThresholdParam score mínimo de similitud para considerar
   * @param guardParam guarda de modo de IA por cohorte */
  @Autowired
  public RagQueryService(
      RagActiveDocumentQueryPort documentsParam,
      EmbeddingInvocationService embeddingsParam,
      VectorStorePort vectorStoreParam,
      @Value("${llm.rag.embedding-timeout-ms:8000}") long timeoutMs,
      @Value("${llm.rag.min-score-threshold:0.30}") double minScoreThresholdParam,
      CourseAiGuard guardParam) {
    this.documents = documentsParam;
    this.embeddings = embeddingsParam;
    this.vectorStore = vectorStoreParam;
    this.timeout = Duration.ofMillis(timeoutMs);
    this.minScoreThreshold = minScoreThresholdParam;
    this.guard = guardParam;
  }

  /** @param documentsParam repositorio de documentos RAG
   * @param embeddingsParam generación de embeddings de la consulta
   * @param vectorStoreParam almacén vectorial de búsqueda por similitud
   * @param timeoutMs timeout de generación del embedding, en milisegundos
   * @param minScoreThresholdParam score mínimo de similitud para considerar */
  public RagQueryService(
      RagActiveDocumentQueryPort documentsParam,
      EmbeddingInvocationService embeddingsParam,
      VectorStorePort vectorStoreParam,
      long timeoutMs,
      double minScoreThresholdParam) {
    this(documentsParam, embeddingsParam, vectorStoreParam, timeoutMs, minScoreThresholdParam, null);
  }

  /** Constructor de conveniencia con timeout y umbral de score por defecto.
   * @param documentsParam repositorio de documentos RAG
   * @param embeddingsParam generación de embeddings de la consulta
   * @param vectorStoreParam almacén vectorial de búsqueda por similitud */
  public RagQueryService(
      RagActiveDocumentQueryPort documentsParam,
      EmbeddingInvocationService embeddingsParam,
      VectorStorePort vectorStoreParam) {
    this(documentsParam, embeddingsParam, vectorStoreParam, DEFAULT_TIMEOUT_MS, DEFAULT_MIN_SCORE, null);
  }

  /** Recupera fragmentos activos de la cohorte y los ordena con MMR.
   *
   * @param cohortId cohorte de la búsqueda
   * @param queryText consulta del alumno, a vectorizar
   * @param topK máximo a recuperar ({@link #DEFAULT_TOP_K} si &lt;= 0)
   * @return fragmentos con score de similitud suficiente */
  public List<DocumentChunk> queryCohortContext(UUID cohortId, String queryText, int topK) {
    int targetK = topK > 0 ? topK : DEFAULT_TOP_K;
    return rankedContext(
        cohortId, queryText, minScoreThreshold, targetK, false, null);
  }

  /** Lo seleccionado y lo que quedó por debajo del umbral, ya sin ruido
   * estructural y en el orden del re-ranking. Lo de abajo no es fuente: el
   * agente lo usa para saber de qué trata el curso cuando no hay respaldo.
   * @param selected fragmentos con score suficiente, elegidos con MMR
   * @param belowThreshold candidatos con score menor al umbral */
  public record Ranked(List<DocumentChunk> selected, List<DocumentChunk> belowThreshold) {
    /** Copia defensivamente las listas. */
    public Ranked {
      selected = List.copyOf(selected);
      belowThreshold = List.copyOf(belowThreshold);
    }
  }

  // Igual que rankedCohortContext, con lo que quedó por debajo del umbral.
  /** @param cohortId cohorte de la búsqueda
   * @param queryText consulta a vectorizar
   * @param policy política de respaldo vigente
   * @param excludeInstructionSuspect si se excluyen los marcados
   * @param allowedDocuments documentos permitidos, o {@code null}
   * @return lo seleccionado y lo que no alcanzó el umbral */
  public Ranked rankedCohortContextWithNearby(
      UUID cohortId,
      String queryText,
      SupportPolicy policy,
      boolean excludeInstructionSuspect,
      Set<UUID> allowedDocuments) {
    Objects.requireNonNull(policy, POLICY_REQUIRED);
    return ranked(cohortId, queryText, policy.minScore(), policy.topK(),
        excludeInstructionSuspect, allowedDocuments);
  }


  /** @param cohortId cohorte de la búsqueda
   * @param queryText consulta a vectorizar
   * @param policy política de respaldo vigente
   * @param excludeInstructionSuspect si se excluyen los marcados
   * @param allowedDocuments documentos permitidos, o {@code null}
   * @return fragmentos ordenados y acotados a {@code policy.topK()} */
  public List<DocumentChunk> rankedCohortContext(
      UUID cohortId,
      String queryText,
      SupportPolicy policy,
      boolean excludeInstructionSuspect,
      Set<UUID> allowedDocuments) {
    Objects.requireNonNull(policy, POLICY_REQUIRED);
    return rankedContext(cohortId, queryText, policy.minScore(), policy.topK(),
        excludeInstructionSuspect, allowedDocuments);
  }

  private List<DocumentChunk> rankedContext(
      UUID cohortId,
      String queryText,
      double minScore,
      int topK,
      boolean excludeInstructionSuspect,
      Set<UUID> allowedDocuments) {
    return ranked(cohortId, queryText, minScore, topK, excludeInstructionSuspect,
        allowedDocuments).selected();
  }

  // Recupera, re-ordena, filtra por minScore y selecciona topK con MMR
  // (SDD 09, D2-D4). El score de cada fragmento no se reescribe.
  private Ranked ranked(
      UUID cohortId,
      String queryText,
      double minScore,
      int topK,
      boolean excludeInstructionSuspect,
      Set<UUID> allowedDocuments) {
    List<DocumentChunk> candidates =
        retrieve(cohortId, queryText, candidateLimit(topK), excludeInstructionSuspect,
            allowedDocuments);
    if (candidates.isEmpty()) {
      return new Ranked(List.of(), List.of());
    }
    List<DocumentChunk> cleanCandidates = candidates.stream()
        .filter(chunk -> !StructuralNoiseFilter.isStructuralNoise(chunk))
        .toList();
    if (cleanCandidates.isEmpty()) {
      return new Ranked(List.of(), List.of());
    }
    List<DocumentChunk> ordered = RagReranker.rerank(cleanCandidates, queryText);
    List<DocumentChunk> sufficient =
        ordered.stream().filter(chunk -> chunk.similarityScore() >= minScore).toList();
    List<DocumentChunk> belowThreshold =
        ordered.stream().filter(chunk -> chunk.similarityScore() < minScore).toList();
    // MMR recibe el score del re-ranking: si usa la similitud cruda, descarta
    // la preferencia léxica que acaba de aplicar el reranker (SDD 09, D4).
    List<DocumentChunk> selected = MaximalMarginalRelevanceSelector.select(
        sufficient, topK, chunk -> RagReranker.relevanceScore(chunk, queryText));
    LOG.debug(
        "Seleccionados {} de {} candidatos con score >= {} para cohorte '{}'",
        selected.size(),
        candidates.size(),
        minScore,
        cohortId);
    return new Ranked(selected, belowThreshold);
  }

  /** @param topK cantidad objetivo de fragmentos
   * @return candidatos a recuperar antes de re-rankear y aplicar MMR */
  private static int candidateLimit(int topK) {
    long target = Math.max((long) topK, (long) topK * RERANK_OVERFETCH_FACTOR);
    return (int) Math.min(MAX_RERANK_CANDIDATES, target);
  }

  // Recuperación de bajo nivel, sin umbral ni re-ranking. La usan diagnóstico,
  // tests y consumidores que aplican su propia política; el camino productivo
  // (tutor, chat RAG y menciones) usa rankedCohortContext.
  /** @param cohortId id de la cohorte a la que se restringe la búsqueda
   * @param queryText texto de la consulta, a vectorizar
   * @param topK cantidad máxima a recuperar (debe ser positiva)
   * @param excludeInstructionSuspect si se excluyen los fragmentos marcados
   * @return por similitud; vacía si no hay material o falló el embedding */
  public List<DocumentChunk> retrieveCohortContext(
      UUID cohortId, String queryText, int topK, boolean excludeInstructionSuspect) {
    return retrieve(cohortId, queryText, topK, excludeInstructionSuspect, null);
  }

  /** @param cohortId id de la cohorte a la que se restringe la búsqueda
   * @param queryText texto de la consulta, a vectorizar
   * @param topK cantidad máxima a recuperar (debe ser positiva)
   * @param excludeInstructionSuspect si se excluyen los fragmentos marcados
   * @param allowedDocuments documentos permitidos, o {@code null} para todos
   * @return como la de cuatro parámetros, solo de los documentos permitidos */
  public List<DocumentChunk> retrieveCohortContext(
      UUID cohortId, String queryText, int topK, boolean excludeInstructionSuspect,
      Set<UUID> allowedDocuments) {
    return retrieve(cohortId, queryText, topK, excludeInstructionSuspect, allowedDocuments);
  }

  /** @param cohortId id de la cohorte a la que se restringe la búsqueda
   * @param queryText texto de la consulta, a vectorizar
   * @param topK cantidad a recuperar entre todos los documentos (positiva)
   * @param perDocument cantidad a recuperar de cada documento; 0 no agrega nada
   * @param excludeInstructionSuspect si se excluyen los fragmentos marcados
   * @param allowedDocuments documentos permitidos, o {@code null} para todos */
  public record BalancedQuery(
      UUID cohortId, String queryText, int topK, int perDocument, boolean excludeInstructionSuspect,
      Set<UUID> allowedDocuments) { }

  /** Como {@link #retrieveCohortContext(UUID, String, int, boolean, Set)}, más
   * los mejores de cada documento permitido cuando hay más de uno (SDD 23).
   * La consulta se vectoriza una sola vez.
   * @param query parámetros de la búsqueda equilibrada
   * @return la unión sin repetidos, por similitud */
  public List<DocumentChunk> retrieveCohortContextBalanced(BalancedQuery query) {
    UUID cohortId = query.cohortId();
    int topK = query.topK();
    int perDocument = query.perDocument();
    boolean excludeInstructionSuspect = query.excludeInstructionSuspect();
    Optional<Scope> scope = scope(cohortId, query.queryText(), topK, query.allowedDocuments());
    if (scope.isEmpty()) {
      return List.of();
    }
    List<UUID> docs = scope.get().documents();
    float[] vector = scope.get().vector();
    Map<UUID, DocumentChunk> union = new LinkedHashMap<>();
    search(cohortId, docs, vector, topK, excludeInstructionSuspect).forEach(c -> union.putIfAbsent(c.id(), c));
    if (perDocument > 0 && docs.size() > 1) {
      for (UUID doc : docs) {
        search(cohortId, List.of(doc), vector, perDocument, excludeInstructionSuspect)
            .forEach(c -> union.putIfAbsent(c.id(), c));
      }
    }
    return union.values().stream()
        .sorted(Comparator.comparingDouble(DocumentChunk::similarityScore).reversed())
        .toList();
  }

  private List<DocumentChunk> retrieve(
      UUID cohortId,
      String queryText,
      int topK,
      boolean excludeInstructionSuspect,
      Set<UUID> allowedDocuments) {
    return scope(cohortId, queryText, topK, allowedDocuments)
        .map(s -> search(cohortId, s.documents(), s.vector(), topK, excludeInstructionSuspect))
        .orElse(List.of());
  }

  /** Documentos autorizados y vector de la consulta.
   * @param documents documentos activos y permitidos de la cohorte
   * @param vector la consulta vectorizada */
  private record Scope(List<UUID> documents, float[] vector) { }

  // Mismo aislamiento por cohorte y documentos activos que
  // queryCohortContext; vacío si no hay nada que buscar.
  private Optional<Scope> scope(
      UUID cohortId, String queryText, int topK, Set<UUID> allowedDocuments) {
    if (cohortId == null || queryText == null || queryText.isBlank() || topK <= 0) {
      return Optional.empty();
    }

    if (guard != null && !guard.allows(cohortId)) {
      LOG.debug("Cohorte '{}' sin IA habilitada: retornando contexto vacío", cohortId);
      return Optional.empty();
    }

    // 1. Filtrar estrictamente documentos activos de la cohorte
    List<RagDocument> activeDocs = documents.findActiveByCourse(cohortId);
    if (activeDocs.isEmpty()) {
      LOG.debug("No hay documentos RAG activos para la cohorte '{}'", cohortId);
      return Optional.empty();
    }

    List<UUID> authorizedDocIds = activeDocs.stream()
        .map(RagDocument::id)
        .filter(id -> allowedDocuments == null || allowedDocuments.contains(id))
        .toList();
    if (authorizedDocIds.isEmpty()) {
      LOG.debug("Ningún documento permitido para la consulta de la cohorte '{}'", cohortId);
      return Optional.empty();
    }

    // 2. Vectorizar la consulta
    try {
      // ADR-027: la consulta se vectoriza con el modelo de embeddings del
      // curso.
      var current = AiCallScope.current();
      var attribution = cohortId.equals(current.courseCohortId()) ? current
          : new AiCallAttribution(AiCallDomain.AGENT, cohortId, null);
      EmbeddingResult embeddingResult = AiCallScope.with(attribution, () -> embeddings.embed(queryText, timeout));
      return Optional.of(new Scope(authorizedDocIds, embeddingResult.vector()));
    } catch (StudentBudgetRejected | EconomicFailure financial) {
      LOG.debug("Admisión económica rechazada en retrieval de cohorte '{}': sin fallback", cohortId);
      throw financial;
    } catch (Exception e) {
      LOG.warn(
          "Falla al generar embedding para consulta de cohorte '{}': {}", cohortId, e.getMessage());
      return Optional.empty();
    }
  }

  // Búsqueda vectorial, sin los sospechosos si se pidió.
  private List<DocumentChunk> search(
      UUID cohortId,
      List<UUID> documentIds,
      float[] queryVector,
      int topK,
      boolean excludeInstructionSuspect) {
    List<DocumentChunk> chunks = excludeInstructionSuspect
        ? vectorStore.searchTopKExcludingSuspects(cohortId, documentIds, queryVector, topK)
        : vectorStore.searchTopK(cohortId, documentIds, queryVector, topK);
    return chunks == null ? List.of() : chunks;
  }
}
