package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagBenchmarkRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkCase;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagCaseResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagQualityMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Runner de evaluación offline del motor RAG (LLM-EP09-H08, Taiga #3999).
 * Recorre los casos activos de una cohorte, vectoriza cada consulta, recupera el
 * top-k y decide acierto o abstención con la {@link SupportPolicy} vigente (o la
 * provista), detectando cruces entre cohortes. Persiste los KPIs de la corrida.
 */
@Service
public class RagBenchmarkService {
  /** Logger del runner de benchmarking. */
  private static final Logger LOG = LoggerFactory.getLogger(RagBenchmarkService.class);

  /** Cantidad de fragmentos del top-k que define el recall@3. */
  private static final int RECALL_K = 3;

  /** Vectorización de las consultas de prueba. */
  private final EmbeddingInvocationService embeddings;
  /** Almacén vectorial de búsqueda por similitud. */
  private final VectorStorePort vectorStore;
  /** Política de respaldo vigente cuando la corrida no provee una. */
  private final SupportPolicyPort supportPolicies;
  /** Repositorio de documentos activos de la cohorte. */
  private final RagDocumentRepository documents;
  /** Persistencia de casos y corridas del benchmark. */
  private final RagBenchmarkRepository repository;
  /** Timeout de generación del embedding de cada consulta. */
  private final Duration embeddingTimeout;

  /** @param embeddingsParam vectorización de consultas
   * @param vectorStoreParam almacén vectorial de búsqueda
   * @param supportPoliciesParam política de respaldo vigente
   * @param documentsParam repositorio de documentos activos
   * @param repositoryParam persistencia de casos y corridas
   * @param embeddingTimeoutMsParam timeout de embedding, en milisegundos */
  @Autowired
  public RagBenchmarkService(
      EmbeddingInvocationService embeddingsParam,
      VectorStorePort vectorStoreParam,
      SupportPolicyPort supportPoliciesParam,
      RagDocumentRepository documentsParam,
      RagBenchmarkRepository repositoryParam,
      @Value("${llm.rag.embedding-timeout-ms:8000}") long embeddingTimeoutMsParam) {
    this.embeddings = embeddingsParam;
    this.vectorStore = vectorStoreParam;
    this.supportPolicies = supportPoliciesParam;
    this.documents = documentsParam;
    this.repository = repositoryParam;
    this.embeddingTimeout = Duration.ofMillis(embeddingTimeoutMsParam);
  }

  /** Se lanza cuando la cohorte no tiene casos de prueba activos. */
  public static class NoBenchmarkCasesException extends RuntimeException {
    /** Versión de serialización, fija porque la clase no persiste estado. */
    private static final long serialVersionUID = 1L;

    /** @param message detalle del error */
    public NoBenchmarkCasesException(String message) {
      super(message);
    }
  }

  /** Se lanza cuando la cohorte no tiene documentos activos: sin material no hay
   * nada que recuperar y persistir una corrida con recall 0 se leería como una
   * regresión del RAG. */
  public static class NoActiveDocumentsException extends RuntimeException {
    /** Versión de serialización, fija porque la clase no persiste estado. */
    private static final long serialVersionUID = 1L;

    /** @param message detalle del error */
    public NoActiveDocumentsException(String message) {
      super(message);
    }
  }

  /** Se lanza cuando la vectorización falla y la corrida no puede continuar de
   * forma confiable (fail-fast): se responde 503 y no se falsea el recall. */
  public static class BenchmarkEmbeddingException extends RuntimeException {
    /** Versión de serialización, fija porque la clase no persiste estado. */
    private static final long serialVersionUID = 1L;

    /** @param message detalle del error
     * @param cause causa original de la falla de vectorización */
    public BenchmarkEmbeddingException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  /** @param courseCohortId cohorte a evaluar
   * @param policy política de respaldo a usar, o {@code null} para la vigente
   * @return la corrida evaluada y persistida
   * @throws NoBenchmarkCasesException si la cohorte no tiene casos activos
   * @throws NoActiveDocumentsException si la cohorte no tiene documentos activos
   * @throws BenchmarkEmbeddingException si falla la vectorización */
  public RagBenchmarkRun execute(UUID courseCohortId, SupportPolicy policy) {
    if (courseCohortId == null) {
      throw new IllegalArgumentException("courseCohortId es obligatorio");
    }
    List<RagBenchmarkCase> active = repository.findActiveCases(courseCohortId);
    if (active.isEmpty()) {
      throw new NoBenchmarkCasesException(
          "La cohorte no tiene casos de prueba activos para el benchmark");
    }
    List<RagDocument> activeDocs = documents.findActiveByCourse(courseCohortId);
    if (activeDocs.isEmpty()) {
      throw new NoActiveDocumentsException(
          "La cohorte no tiene documentos activos para ejecutar el benchmark");
    }
    SupportPolicy effective = policy != null ? policy : supportPolicies.current();

    List<RagCaseResult> results = new ArrayList<>(active.size());
    for (RagBenchmarkCase item : active) {
      RagCaseResult result = evaluate(item, courseCohortId, activeDocs, effective);
      results.add(result);
      if (result.crossCohortViolation()) {
        LOG.warn(
            "Benchmark RAG abortado por cruce de cohorte [courseCohortId={}, caseId={}]",
            courseCohortId,
            item.id());
        break;
      }
    }

    RagQualityMetrics metrics = RagQualityMetrics.compute(active, results);
    RagBenchmarkRun run =
        new RagBenchmarkRun(
            UUID.randomUUID(),
            courseCohortId,
            OffsetDateTime.now(),
            metrics.totalCases(),
            metrics.successfulCases(),
            metrics.recallAt3(),
            metrics.citationRate(),
            metrics.abstentionRate(),
            metrics.crossCohortViolations(),
            metrics.kpiAchieved(),
            results);
    repository.saveRun(run);
    return run;
  }

  /** @param runId corrida a consultar
   * @return la corrida persistida con su detalle
   * @throws ResourceNotFoundException si la corrida no existe */
  public RagBenchmarkRun find(UUID runId) {
    return repository
        .findRunById(runId)
        .orElseThrow(() -> new ResourceNotFoundException("La corrida de benchmark no existe"));
  }

  /** @param item caso a persistir
   * @return el caso persistido */
  public RagBenchmarkCase createCase(RagBenchmarkCase item) {
    return repository.saveCase(item);
  }

  private RagCaseResult evaluate(
      RagBenchmarkCase item, UUID courseCohortId, List<RagDocument> activeDocs,
      SupportPolicy policy) {
    List<UUID> docIds = activeDocs.stream().map(RagDocument::id).toList();
    List<DocumentChunk> retrieved = retrieve(courseCohortId, docIds, item.queryText(), policy);
    boolean crossCohort =
        retrieved.stream().anyMatch(chunk -> !courseCohortId.equals(chunk.courseCohortId()));
    if (crossCohort) {
      return new RagCaseResult(
          item.id(), item.queryText(), false, 0, false, true, chunkIds(retrieved));
    }
    boolean abstained = !policy.evaluate(retrieved).supported();
    if (item.expectAbstention()) {
      return new RagCaseResult(
          item.id(), item.queryText(), abstained, 0, abstained, false, chunkIds(retrieved));
    }
    int rank = rankFor(item, expectedIds(item, activeDocs), retrieved);
    boolean success = !abstained && rank > 0;
    return new RagCaseResult(
        item.id(), item.queryText(), success, rank, abstained, false, chunkIds(retrieved));
  }

  private List<DocumentChunk> retrieve(
      UUID courseCohortId, List<UUID> docIds, String queryText, SupportPolicy policy) {
    if (docIds.isEmpty()) {
      return List.of();
    }
    float[] vector;
    try {
      vector = embeddings.embed(queryText, embeddingTimeout).vector();
    } catch (EmbeddingTimeoutException | InvalidEmbeddingException | IllegalStateException exception) {
      LOG.error(
          "Benchmark RAG abortado: fallo de vectorización [courseCohortId={}]: {}",
          courseCohortId,
          exception.getMessage());
      throw new BenchmarkEmbeddingException(
          "El servicio de embeddings no está disponible para ejecutar el benchmark", exception);
    }
    int topK = Math.max(policy.topK(), RECALL_K);
    List<DocumentChunk> chunks = vectorStore.searchTopK(courseCohortId, docIds, vector, topK);
    return chunks == null ? List.of() : chunks;
  }

  /** Ids que cuentan como la fuente esperada: la del caso o, si ya no es la
   * versión activa (#3980), la versión activa del mismo material en la cohorte.
   * @param item caso con expectativa
   * @param activeDocs documentos activos de la cohorte
   * @return los ids aceptados; vacío si el caso espera la fuente por nombre */
  private Set<UUID> expectedIds(RagBenchmarkCase item, List<RagDocument> activeDocs) {
    UUID expected = item.expectedDocumentId();
    if (expected == null || activeDocs.stream().anyMatch(doc -> expected.equals(doc.id()))) {
      return expected == null ? Set.of() : Set.of(expected);
    }
    String contentId = documents.findById(expected).map(RagDocument::contentId).orElse(null);
    if (contentId == null) {
      return Set.of(expected);
    }
    return activeDocs.stream()
        .filter(doc -> Objects.equals(contentId, doc.contentId()))
        .map(RagDocument::id)
        .collect(Collectors.toUnmodifiableSet());
  }

  /** @param item caso con expectativa
   * @param expectedIds ids aceptados como la fuente esperada
   * @param retrieved fragmentos recuperados
   * @return 1, 2 o 3 si el esperado aparece en el top-3; 0 si no aparece */
  private static int rankFor(
      RagBenchmarkCase item, Set<UUID> expectedIds, List<DocumentChunk> retrieved) {
    int limit = Math.min(RECALL_K, retrieved.size());
    for (int index = 0; index < limit; index++) {
      DocumentChunk chunk = retrieved.get(index);
      boolean documentMatches =
          item.expectedDocumentId() != null
              ? expectedIds.contains(chunk.documentId())
              : nameMatches(item.expectedDocumentName(), chunk.documentName());
      boolean pageMatches =
          item.expectedPageNumber() == null || item.expectedPageNumber() == chunk.pageNumber();
      if (documentMatches && pageMatches) {
        return index + 1;
      }
    }
    return 0;
  }

  private static boolean nameMatches(String expected, String actual) {
    return expected != null && actual != null && expected.strip().equalsIgnoreCase(actual.strip());
  }

  private static List<UUID> chunkIds(List<DocumentChunk> chunks) {
    return chunks.stream().map(DocumentChunk::id).toList();
  }
}
