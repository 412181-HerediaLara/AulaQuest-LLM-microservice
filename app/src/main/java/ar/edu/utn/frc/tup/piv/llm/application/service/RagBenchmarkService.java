package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagBenchmarkDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagBenchmarkPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkCase;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagCaseResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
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
  /** Búsqueda léxica del modo SIN IA (LLM-EP09-H10, T13). */
  private final LexicalSearchPort lexicalSearch;
  /** Política de respaldo vigente cuando la corrida no provee una. */
  private final SupportPolicyPort supportPolicies;
  /** Repositorio de documentos activos de la cohorte. */
  private final RagBenchmarkDocumentQueryPort documents;
  /** Persistencia de casos y corridas del benchmark. */
  private final RagBenchmarkPort repository;
  /** Timeout de generación del embedding de cada consulta. */
  private final Duration embeddingTimeout;

  /** Idempotencia de las corridas por clave (auditoría EP-09, T03). */
  private final RagBenchmarkIdempotency idempotency;
  /** Guarda de modo de IA por cohorte. */
  private final CourseAiGuard guard;
  /** Claim previo al gasto del endpoint administrativo. */
  private final RagBenchmarkAdmission admission;

  /** Colaboradores de recuperación de la corrida (agrupados).
   * @param embeddings vectorización de las consultas
   * @param vectorStore almacén vectorial de búsqueda
   * @param lexicalSearch búsqueda léxica del modo SIN IA
   * @param supportPolicies política de respaldo vigente
   * @param embeddingTimeout timeout de generación del embedding */
  public record Retrieval(
      EmbeddingInvocationService embeddings,
      VectorStorePort vectorStore,
      LexicalSearchPort lexicalSearch,
      SupportPolicyPort supportPolicies,
      Duration embeddingTimeout) { }

  /** @param retrieval colaboradores de recuperación de la corrida
   * @param documentsParam repositorio de documentos activos
   * @param repositoryParam persistencia de casos y corridas
   * @param guardParam guarda de modo de IA por cohorte */
  public RagBenchmarkService(
      Retrieval retrieval,
      RagBenchmarkDocumentQueryPort documentsParam,
      RagBenchmarkPort repositoryParam,
      CourseAiGuard guardParam) {
    this(retrieval, documentsParam, repositoryParam, guardParam, null);
  }

  /** @param retrieval recuperación
   * @param documentsParam documentos de la cohorte
   * @param repositoryParam corridas
   * @param guardParam modo de IA
   * @param admissionParam claim previo al proveedor */
  @Autowired
  public RagBenchmarkService(Retrieval retrieval, RagBenchmarkDocumentQueryPort documentsParam,
      RagBenchmarkPort repositoryParam, CourseAiGuard guardParam, RagBenchmarkAdmission admissionParam) {
    this.embeddings = retrieval.embeddings();
    this.vectorStore = retrieval.vectorStore();
    this.lexicalSearch = retrieval.lexicalSearch();
    this.supportPolicies = retrieval.supportPolicies();
    this.embeddingTimeout = retrieval.embeddingTimeout();
    this.documents = documentsParam;
    this.repository = repositoryParam;
    this.idempotency = new RagBenchmarkIdempotency(repositoryParam);
    this.guard = guardParam;
    this.admission = admissionParam;
  }

  /** @param retrieval colaboradores de recuperación de la corrida
   * @param documentsParam repositorio de documentos activos
   * @param repositoryParam persistencia de casos y corridas */
  public RagBenchmarkService(
      Retrieval retrieval,
      RagBenchmarkDocumentQueryPort documentsParam,
      RagBenchmarkPort repositoryParam) {
    this(retrieval, documentsParam, repositoryParam, null);
  }

  /** @param embeddingsParam vectorización de consultas
   * @param vectorStoreParam almacén vectorial de búsqueda
   * @param supportPoliciesParam política de respaldo vigente
   * @param documentsParam repositorio de documentos activos
   * @param repositoryParam persistencia de casos y corridas
   * @param embeddingTimeoutMsParam timeout de embedding, en milisegundos */
  public RagBenchmarkService(
      EmbeddingInvocationService embeddingsParam,
      VectorStorePort vectorStoreParam,
      SupportPolicyPort supportPoliciesParam,
      RagBenchmarkDocumentQueryPort documentsParam,
      RagBenchmarkPort repositoryParam,
      long embeddingTimeoutMsParam) {
    this(
        new Retrieval(
            embeddingsParam,
            vectorStoreParam,
            (courseCohortId, documentIds, query, topK) -> List.of(),
            supportPoliciesParam,
            Duration.ofMillis(embeddingTimeoutMsParam)),
        documentsParam,
        repositoryParam,
        null);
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
   * @return la corrida evaluada y persistida */
  public RagBenchmarkRun execute(UUID courseCohortId, SupportPolicy policy) {
    return execute(courseCohortId, policy, RagModality.CON_IA, null);
  }

  /** @param courseCohortId cohorte a evaluar
   * @param policy política de respaldo a usar, o {@code null} para la vigente
   * @param modality modalidad de recuperación a usar (CON IA o SIN IA)
   * @return la corrida evaluada y persistida */
  public RagBenchmarkRun execute(UUID courseCohortId, SupportPolicy policy, RagModality modality) {
    return execute(courseCohortId, policy, modality, null);
  }

  /** Corre el benchmark de forma idempotente por clave (auditoría EP-09, T03).
   * @param courseCohortId cohorte a evaluar
   * @param policy política de respaldo, o {@code null} para la vigente
   * @param modality modalidad de recuperación a usar
   * @param idempotencyKey clave de idempotencia, o {@code null}
   * @return la corrida evaluada; la ya persistida si la clave estaba usada */
  public RagBenchmarkRun execute(
      UUID courseCohortId, SupportPolicy policy, RagModality modality, String idempotencyKey) {
    if (courseCohortId == null) {
      throw new IllegalArgumentException("courseCohortId es obligatorio");
    }
    return idempotency.run(idempotencyKey, () -> evaluateRun(courseCohortId, policy, modality));
  }

  /** @param courseCohortId cohorte
   * @param policy política
   * @param modality modalidad
   * @param idempotencyKey clave opcional
   * @param actor identidad autorizada
   * @return corrida nueva o replay */
  public RagBenchmarkRun execute(UUID courseCohortId, SupportPolicy policy, RagModality modality,
      String idempotencyKey, CallerIdentity actor) {
    Objects.requireNonNull(courseCohortId, "courseCohortId es obligatorio");
    return admission == null ? execute(courseCohortId, policy, modality, idempotencyKey)
        : admission.run(new RagBenchmarkAdmission.Request(courseCohortId, policy, modality), actor,
            idempotencyKey, () -> evaluateRun(courseCohortId, policy, modality));
  }

  private RagBenchmarkRun evaluateRun(
      UUID courseCohortId, SupportPolicy policy, RagModality modality) {
    // Mide solo recuperación (embeddings, sin modelo): corre donde corre el
    // RAG.
    // Si no, no se guarda una corrida en cero: la corrida no se falsea.
    if (guard != null) {
      guard.requireRag(courseCohortId);
    }

    List<RagBenchmarkCase> active = repository.findActiveCases(courseCohortId);
    if (active.isEmpty()) {
      throw new NoBenchmarkCasesException(
          "La cohorte no tiene casos de prueba activos para el benchmark");
    }
    List<RagDocument> activeDocs = documents.findActiveByCourse(courseCohortId);
    if (activeDocs.isEmpty()) {
      throw new NoActiveDocumentsException(
          "La cohorte no tiene documentos activos disponibles para ejecutar el benchmark"
              + " (revisar la ventana de disponibilidad de sus secciones)");
    }
    SupportPolicy effective = policy != null ? policy : supportPolicies.current();

    List<RagCaseResult> results = new ArrayList<>(active.size());
    AiCallAttribution attribution = new AiCallAttribution(AiCallDomain.RAG, courseCohortId, null);
    for (RagBenchmarkCase item : active) {
      RagCaseResult result = AiCallScope.with(
          attribution,
          () -> evaluate(item, courseCohortId, activeDocs, effective, modality));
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
    return new RagBenchmarkRun(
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
      SupportPolicy policy, RagModality modality) {
    List<UUID> docIds = activeDocs.stream().map(RagDocument::id).toList();
    List<DocumentChunk> retrieved = retrieve(courseCohortId, docIds, item.queryText(), policy, modality);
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
      UUID courseCohortId, List<UUID> docIds, String queryText, SupportPolicy policy,
      RagModality modality) {
    if (docIds.isEmpty()) {
      return List.of();
    }
    int topK = Math.max(policy.topK(), RECALL_K);
    if (modality == RagModality.SIN_IA) {
      List<DocumentChunk> lexical =
          lexicalSearch.searchTopK(courseCohortId, docIds, queryText, topK);
      return lexical == null ? List.of() : lexical;
    }
    float[] vector;
    try {
      // Medición de plataforma: con el modelo del curso (ADR-027), pero sin
      // curso en la atribución para no descontar de la bolsa del curso medido.
      vector = AiCallScope.with(
          new AiCallAttribution(AiCallDomain.PLATFORM, null, null),
          () -> embeddings.embedWithCourseModel(courseCohortId, queryText, embeddingTimeout)).vector();
    } catch (EmbeddingTimeoutException | InvalidEmbeddingException | IllegalStateException exception) {
      LOG.error(
          "Benchmark RAG abortado: fallo de vectorización [courseCohortId={}]: {}",
          courseCohortId,
          exception.getMessage());
      throw new BenchmarkEmbeddingException(
          "El servicio de embeddings no está disponible para ejecutar el benchmark", exception);
    }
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
