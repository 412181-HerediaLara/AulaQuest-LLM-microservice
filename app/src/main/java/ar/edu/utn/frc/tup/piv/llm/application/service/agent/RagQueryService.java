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
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.time.Duration;
import java.util.List;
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

  /** Logger para fallas de embedding y trazas de recuperación por cohorte. */
  private static final Logger LOG = LoggerFactory.getLogger(RagQueryService.class);
  /** Umbral mínimo de similitud por defecto, si no se configura uno. */
  private static final double DEFAULT_MIN_SCORE = 0.30;
  /** Cantidad de fragmentos a recuperar por defecto, si {@code topK} no es
   * positivo. */
  private static final int DEFAULT_TOP_K = 4;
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

  /** Recupera fragmentos activos de la cohorte indicada; retorna vacío si no
   * hay documentos o ninguno supera el umbral de similitud.
   * @param cohortId id de la cohorte a la que se restringe la búsqueda
   * @param queryText texto de la consulta del alumno, a vectorizar
   * @param topK cantidad máxima a recuperar ({@link #DEFAULT_TOP_K} si &lt;= 0)
   * @return fragmentos recuperados con score de similitud suficiente */
  public List<DocumentChunk> queryCohortContext(UUID cohortId, String queryText, int topK) {
    List<DocumentChunk> chunks =
        retrieveCohortContext(cohortId, queryText, topK > 0 ? topK : DEFAULT_TOP_K, false);
    if (chunks.isEmpty()) {
      return List.of();
    }

    // 4. Filtrar por umbral de suficiencia de respaldo
    List<DocumentChunk> sufficientChunks =
        chunks.stream().filter(c -> c.similarityScore() >= minScoreThreshold).toList();

    LOG.debug(
        "Recuperados {} fragmentos con score >= {} para cohorte '{}'",
        sufficientChunks.size(),
        minScoreThreshold,
        cohortId);

    return sufficientChunks;
  }

  /** Fragmentos de la cohorte sin umbral propio, para la SupportPolicy (#3961).
   * @param cohortId id de la cohorte a la que se restringe la búsqueda
   * @param queryText texto de la consulta, a vectorizar
   * @param topK cantidad máxima a recuperar (debe ser positiva)
   * @param excludeInstructionSuspect si se excluyen los fragmentos marcados
   * @return por similitud; vacía si no hay material o falló el embedding */
  public List<DocumentChunk> retrieveCohortContext(
      UUID cohortId, String queryText, int topK, boolean excludeInstructionSuspect) {
    PreparedSearch prepared = prepareSearch(cohortId, queryText, topK);
    if (prepared == null) {
      return List.of();
    }

    // 3. Búsqueda vectorial multi-documento en el espacio de la cohorte
    List<DocumentChunk> chunks =
        excludeInstructionSuspect
            ? vectorStore.searchTopKExcludingSuspects(
                cohortId, prepared.authorizedDocIds(), prepared.queryVector(), topK)
            : vectorStore.searchTopK(
                cohortId, prepared.authorizedDocIds(), prepared.queryVector(), topK);
    return chunks == null ? List.of() : chunks;
  }

  /** Fragmentos de la cohorte acotados por orden de unidad (HU 11990).
   * Con {@code maxUnitOrder == null} delega en {@link #retrieveCohortContext(UUID, String, int, boolean)}.
   * Con valor, la búsqueda excluye los documentos posteriores a la unidad indicada.
   *
   * @param cohortId id de la cohorte a la que se restringe la búsqueda
   * @param queryText texto de la consulta, a vectorizar
   * @param topK cantidad máxima a recuperar (debe ser positiva)
   * @param excludeInstructionSuspect si se excluyen los fragmentos marcados
   * @param maxUnitOrder tope de orden de unidad, o {@code null} si no se filtra por unidad
   * @return por similitud; vacía si no hay material o falló el embedding */
  public List<DocumentChunk> retrieveCohortContext(
      UUID cohortId,
      String queryText,
      int topK,
      boolean excludeInstructionSuspect,
      Integer maxUnitOrder) {
    if (maxUnitOrder == null) {
      return retrieveCohortContext(cohortId, queryText, topK, excludeInstructionSuspect);
    }

    PreparedSearch prepared = prepareSearch(cohortId, queryText, topK);
    if (prepared == null) {
      return List.of();
    }

    // 3. Búsqueda vectorial multi-documento acotada por orden de unidad
    List<DocumentChunk> chunks =
        vectorStore.searchTopKUpToUnit(
            cohortId,
            prepared.authorizedDocIds(),
            prepared.queryVector(),
            topK,
            excludeInstructionSuspect,
            maxUnitOrder);
    return chunks == null ? List.of() : chunks;
  }

  /** Contenedor de documentos autorizados y vector de la consulta vectorizada.
   * @param authorizedDocIds identificadores de documentos activos de la cohorte
   * @param queryVector vector de la consulta */
  private record PreparedSearch(List<UUID> authorizedDocIds, float[] queryVector) { }

  private PreparedSearch prepareSearch(UUID cohortId, String queryText, int topK) {
    // Mismo aislamiento por cohorte y documentos activos que queryCohortContext.
    if (cohortId == null || queryText == null || queryText.isBlank() || topK <= 0) {
      return null;
    }

    if (guard != null && !guard.allows(cohortId)) {
      LOG.debug("Cohorte '{}' sin IA habilitada: retornando contexto vacío", cohortId);
      return null;
    }

    // 1. Filtrar estrictamente documentos activos de la cohorte
    List<RagDocument> activeDocs = documents.findActiveByCourse(cohortId);
    if (activeDocs.isEmpty()) {
      LOG.debug("No hay documentos RAG activos para la cohorte '{}'", cohortId);
      return null;
    }

    List<UUID> authorizedDocIds = activeDocs.stream().map(RagDocument::id).toList();

    // 2. Vectorizar la consulta
    float[] queryVector;
    try {
      // ADR-027: la consulta se vectoriza con el modelo de embeddings del curso.
      var current = AiCallScope.current();
      var attribution = cohortId.equals(current.courseCohortId()) ? current
          : new AiCallAttribution(AiCallDomain.AGENT, cohortId, null);
      EmbeddingResult embeddingResult = AiCallScope.with(attribution, () -> embeddings.embed(queryText, timeout));
      queryVector = embeddingResult.vector();
    } catch (StudentBudgetRejected | EconomicFailure financial) {
      LOG.debug("Admisión económica rechazada en retrieval de cohorte '{}': sin fallback", cohortId);
      throw financial;
    } catch (Exception e) {
      LOG.warn(
          "Falla al generar embedding para consulta de cohorte '{}': {}", cohortId, e.getMessage());
      return null;
    }

    return new PreparedSearch(authorizedDocIds, queryVector);
  }
}
