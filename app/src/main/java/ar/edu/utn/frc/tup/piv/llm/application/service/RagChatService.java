package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagChatAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagChatDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderSessionScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModalitySelector;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RetrievalQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/** `POST /api/llm/rag/chat` (`RagChatRequest`/`Response` del contrato v1).
 * Orquesta: fuentes autorizadas por `courseCohortId` → {@link RagQueryGuardrail}
 * → caché → embedding ({@link EmbeddingInvocationService}) → búsqueda ({@link
 * VectorStorePort}) → respaldo ({@link SupportPolicy}: si no alcanza se abstiene
 * sin llamar al modelo, LLM-EP09-H04) → prompt con citas → revisión. */
@Service
public class RagChatService {
  /** Diagnóstico seguro de fallos controlados durante una invocación TUTOR. */
  private static final Logger LOG = LoggerFactory.getLogger(RagChatService.class);
  /** Nombre de operación usado para idempotencia y auditoría. */
  private static final String OPERATION = "rag.chat";
  /** Rol mostrado del tutor en la respuesta. */
  private static final String DEFAULT_TUTOR_ROLE = "Profesor Tutor Pedagógico";
  /** Estado de una respuesta del modelo entregada al alumno. */
  static final String ESTADO_OK = "OK";
  /** Estado de la respuesta cuando el material recuperado no alcanza
   * (LLM-EP09-H04). */
  public static final String ESTADO_SIN_RESPALDO = "ABSTAINED_INSUFFICIENT_SUPPORT";
  /** Estado de la respuesta cuando el modelo citó una fuente/página que no
   * estaba entre los fragmentos recuperados (LLM-EP09-H04, #3958). */
  public static final String ESTADO_CITA_INVALIDA = "ABSTAINED_INVALID_CITATION";
  /** Estado cuando la respuesta reproducía el prompt de sistema (#3959): es
   * el resultado de una inyección, mismo estado que el guardarraíl de entrada. */
  static final String ESTADO_FUGA_DE_PROMPT = "BLOCKED_INJECTION";
  /** Estados en los que la respuesta del modelo se descarta: sin fuentes ni
   * caché. */
  private static final Set<String> ESTADOS_DESCARTADOS =
      Set.of(ESTADO_CITA_INVALIDA, ESTADO_FUGA_DE_PROMPT);
  /** Texto al alumno cuando la respuesta se descarta por una cita inválida. */
  static final String MENSAJE_CITA_INVALIDA =
      "No puedo darte una respuesta respaldada por el material seleccionado para esta pregunta."
          + " Probá reformularla o elegí otra fuente del curso.";
  /** Fragmentos citados como fuentes (subconjunto del contexto). */
  private static final int CITATION_TOP_K = 4;
  /** Longitud máxima del extracto citado por fuente. */
  private static final int CITATION_SNIPPET_LENGTH = 180;
  /** Caracteres estimados por token, para el cálculo de tokens gastados. */
  private static final int ESTIMATED_CHARS_PER_TOKEN = 4;
  /** Tope de salida por defecto del chat RAG. */
  static final int DEFAULT_MAX_OUTPUT_TOKENS = 2048;
  /** Tope mínimo admitido para el override del chat RAG. */
  private static final int MIN_OUTPUT_TOKENS = 1;

  /** Invocación al modelo tutor, vía AI Gateway. */
  private final ModelInvocationService models;
  /** Vectorización de la pregunta del alumno. */
  private final EmbeddingInvocationService embeddings;
  /** Repositorio de documentos RAG, para validar las fuentes autorizadas del
   * curso. */
  private final RagChatDocumentQueryPort documents;
  /** Política de respaldo vigente (editable por ADMIN, #3955). */
  private final SupportPolicyPort supportPolicies;
  /** Repositorio de mensajes de una conversación. */
  private final MessageRepository messages;
  /** Guardarraíles de la consulta y caché de respuestas en memoria. */
  private final RagQueryGuardrail guardrail;
  /** Registro de auditoría de cada respuesta del chat RAG. */
  private final RagChatAuditPort audit;
  /** Métricas de consulta y retrieval RAG (#4010). */
  private final RagMetrics metrics;
  /** Búsqueda vectorial instrumentada, fuera de la orquestación. */
  private final RagRetrievalService retrievalService;
  /** Selector de modalidad de recuperación (CON IA / SIN IA, T9). */
  private final RagModalitySelector modalitySelector;
  /** Revisión de la respuesta del modelo y registro de abstenciones. */
  private final RagAnswerReview review;
  /** Timeout aplicado a la invocación del modelo tutor. */
  private final Duration modelTimeout;
  /** Tope de salida propio del chat RAG; el tutor conserva el suyo. */
  private final int maxOutputTokens;
  /** Timeout aplicado a la generación del embedding de la pregunta. */
  private final Duration embeddingTimeout;
  /** Plantilla del prompt de sistema, leída de
   * `prompts/tutor-rag/system-v2.txt` (#3959; v1 se conserva). */
  private final String systemPromptTemplate;
  /** Prompt de usuario, con la plantilla de
   * `prompts/tutor-rag/user-v2.txt` (#3959; v1 se conserva). */
  private final RagPromptBuilder userPrompts;
  /** Guarda de modo de IA por cohorte. */
  private CourseAiGuard guard;
  /** Identidad, replay y admisión opt-in. */
  private final RagChatInvocation invocation;
  /** Resolución de la conversación del alumno y su historial. */
  private final RagChatConversations conversationRegistry;

  /** @param embeddings vectorización de la pregunta del alumno
   * @param vectorStore almacén vectorial de búsqueda por similitud
   * @param documents repositorio de documentos RAG del curso
   * @param supportPolicies política de respaldo vigente
   * @param lexicalSearch búsqueda léxica del modo SIN IA (LLM-EP09-H10)
   * @param modalitySelector modalidad de recuperación vigente (LLM-EP09-H10) */
  public record RagRetrieval(
      EmbeddingInvocationService embeddings,
      VectorStorePort vectorStore,
      RagChatDocumentQueryPort documents,
      SupportPolicyPort supportPolicies,
      LexicalSearchPort lexicalSearch,
      RagModalitySelector modalitySelector) {

    /** Compatibilidad: sin camino léxico ni selector (solo vectores, CON IA).
     * @param embeddingsParam vectorización de la pregunta del alumno
     * @param vectorStoreParam almacén vectorial de búsqueda por similitud
     * @param documentsParam repositorio de documentos RAG del curso
     * @param supportPoliciesParam política de respaldo vigente */
    public RagRetrieval(
        EmbeddingInvocationService embeddingsParam,
        VectorStorePort vectorStoreParam,
        RagChatDocumentQueryPort documentsParam,
        SupportPolicyPort supportPoliciesParam) {
      this(
          embeddingsParam,
          vectorStoreParam,
          documentsParam,
          supportPoliciesParam,
          (courseCohortId, documentIds, query, topK) -> List.of(),
          () -> RagModality.CON_IA);
    }
  }

  /** Auditoría, idempotencia y métricas: se registran al completar la operación.
   * @param audit registro de auditoría
   * @param idempotency repositorio de idempotencia
   * @param mapper mapper Jackson para el payload idempotente
   * @param metrics abstenciones por motivo (#3962)
   * @param finance admisión financiera opt-in */
  public record Bookkeeping(
      RagChatAuditPort audit,
      VerificationIdempotencyPort idempotency,
      ObjectMapper mapper,
      RagMetrics metrics,
      RagEconomicGate finance) {
    /** Compatibilidad sin activación financiera.
     * @param auditParam auditoría
     * @param idempotencyParam replay
     * @param mapperParam JSON
     * @param metricsParam métricas */
    public Bookkeeping(RagChatAuditPort auditParam, VerificationIdempotencyPort idempotencyParam,
        ObjectMapper mapperParam, RagMetrics metricsParam) {
      this(auditParam, idempotencyParam, mapperParam, metricsParam, null);
    }
    /** Sin métricas: no cuenta abstenciones.
     * @param auditParam registro de auditoría
     * @param idempotencyParam repositorio de idempotencia
     * @param mapperParam mapper Jackson para el payload idempotente */
    public Bookkeeping(
        RagChatAuditPort auditParam, VerificationIdempotencyPort idempotencyParam,
        ObjectMapper mapperParam) {
      this(auditParam, idempotencyParam, mapperParam, new RagMetrics());
    }
  }

  /** Timeouts de invocación al modelo y al servicio de embeddings, tunables por
   * configuración.
   * @param modelTimeoutMs timeout de invocación al modelo tutor
   * @param embeddingTimeoutMs timeout de generación del embedding
   * @param maxOutputTokens tope de salida propio del chat RAG */
  public record Timeouts(long modelTimeoutMs, long embeddingTimeoutMs, int maxOutputTokens) {
    /** @param modelTimeoutMsParam timeout del modelo
     * @param embeddingTimeoutMsParam timeout del embedding */
    public Timeouts(long modelTimeoutMsParam, long embeddingTimeoutMsParam) {
      this(modelTimeoutMsParam, embeddingTimeoutMsParam, DEFAULT_MAX_OUTPUT_TOKENS);
    }

    /** @throws IllegalArgumentException si el tope no es positivo */
    public Timeouts {
      if (maxOutputTokens < MIN_OUTPUT_TOKENS) {
        throw new IllegalArgumentException("llm.rag.chat.max-output-tokens debe ser positivo");
      }
    }
  }

  /** @param modelsParam invocación al modelo tutor
   * @param retrieval embeddings, vector store y documentos para RAG
   * @param conversationStore repositorios de conversaciones y mensajes
   * @param guardrailParam guardarraíles y caché de respuestas
   * @param bookkeeping auditoría, idempotencia, mapper Jackson y métricas
   * @param timeouts timeouts de modelo y de embedding */
  @org.springframework.beans.factory.annotation.Autowired
  public RagChatService(
      ModelInvocationService modelsParam,
      RagRetrieval retrieval,
      TutorInteractionService.ConversationStore conversationStore,
      RagQueryGuardrail guardrailParam,
      Bookkeeping bookkeeping,
      Timeouts timeouts) {
    this.models = modelsParam;
    this.embeddings = retrieval.embeddings();
    this.documents = retrieval.documents();
    this.supportPolicies = retrieval.supportPolicies();
    this.messages = conversationStore.messages();
    this.guardrail = guardrailParam;
    this.audit = bookkeeping.audit();
    this.metrics = bookkeeping.metrics();
    this.invocation = new RagChatInvocation(bookkeeping, conversationStore.conversations());
    this.retrievalService =
        new RagRetrievalService(
            retrieval.vectorStore(),
            retrieval.lexicalSearch(),
            retrieval.supportPolicies(),
            this.metrics);
    this.modalitySelector = retrieval.modalitySelector();
    this.review = new RagAnswerReview(bookkeeping.metrics());
    this.conversationRegistry =
        new RagChatConversations(
            conversationStore.conversations(), this.messages, this.documents);
    this.modelTimeout = Duration.ofMillis(timeouts.modelTimeoutMs());
    this.embeddingTimeout = Duration.ofMillis(timeouts.embeddingTimeoutMs());
    this.maxOutputTokens = timeouts.maxOutputTokens();
    this.systemPromptTemplate = RagChatSupport.readPrompt("system-v2.txt");
    this.userPrompts = new RagPromptBuilder(RagChatSupport.readPrompt("user-v2.txt"));
  }

  /** Guarda de IA por curso; sin ella no se verifica el modo.
   * @param guardParam guarda de modo de IA por cohorte */
  @org.springframework.beans.factory.annotation.Autowired
  public void setCourseAiGuard(CourseAiGuard guardParam) {
    this.guard = guardParam;
  }

  /** Responde una pregunta del alumno sobre el material del curso (`POST
   * /api/llm/rag/chat`), validando fuentes autorizadas, aplicando.
   * @param request pregunta, fuentes seleccionadas y conversación
   * @param idempotencyKey clave de idempotencia de la respuesta
   * @param actor identidad del alumno que consulta
   * @return la respuesta generada (o de abstención/error controlado) */
  public Response responder(Request request, UUID idempotencyKey, CallerIdentity actor) {
    if (request == null) {
      // Fallar acá con un motivo claro: más abajo el pedido se desreferencia
      // (cohorte, fuentes, pregunta) y un NPE no explica qué falta.
      throw new IllegalArgumentException("La consulta es obligatoria");
    }
    // Curso sin IA con embeddings locales: el RAG igual responde, sin modelo.
    // El modo se resuelve una sola vez para no mezclar dos lecturas distintas.
    CourseAiGuard.RagAccess access = guard == null
        ? CourseAiGuard.RagAccess.AI_ENABLED
        : guard.ragAccess(request.courseCohortId());
    if (access == CourseAiGuard.RagAccess.BLOCKED) {
      guard.requireRag(access, request.courseCohortId());
    }
    boolean courseHasAi = access == CourseAiGuard.RagAccess.AI_ENABLED;
    // La admisión económica solo aplica al camino con IA: una respuesta en
    // proceso no cuesta y no debe descontar ni rechazar por saldo.
    boolean economicGate = access == CourseAiGuard.RagAccess.AI_ENABLED;
    return invocation.respond(
        request, idempotencyKey, actor, economicGate,
        hash -> doRespond(request, actor, idempotencyKey, hash, courseHasAi));
  }

  private Response doRespond(
      Request request, CallerIdentity actor, UUID key, String fingerprint, boolean courseHasAi) {
    List<UUID> requested = request.documentIds() == null ? List.of() : request.documentIds();
    if (requested.isEmpty()) {
      return sinFuente(request, actor);
    }

    // La generación se lee ANTES de cargar las fuentes activas: una
    // invalidación
    // que se confirme en el medio deja esta respuesta bajo la generación vieja.
    long cacheGeneration = guardrail.cacheGeneration(request.courseCohortId());
    Set<UUID> activeIds =
        documents.findActiveByCourse(request.courseCohortId()).stream()
            .map(RagDocument::id)
            .collect(Collectors.toCollection(HashSet::new));
    List<UUID> authorizedDocIds =
        requested.stream().distinct().filter(activeIds::contains).toList();
    if (authorizedDocIds.isEmpty()) {
      return sinFuente(request, actor);
    }

    // Clave de caché (#679): cohorte + fuentes AUTORIZADAS, ordenadas y
    // deduplicadas (mismo conjunto en otro orden pega en el mismo slot).
    // Se arma con las autorizadas y no con las pedidas para que al
    // retirar una fuente (#672) el docKey cambie y el caché no dé un hit
    // obsoleto.
    String docKey =
        request.courseCohortId()
            + "|"
            + authorizedDocIds.stream()
                .map(UUID::toString)
                .sorted()
                .collect(Collectors.joining(";"))
            + "|" + cacheGeneration;

    var validation = guardrail.validate(request.pregunta(), actor.delegatedUserId().toString());
    if (!validation.valid()) {
      return new Response(
          new Answer(
              validation.userMessage(),
              validation.status(),
              "Consulta interceptada por medidas de seguridad y validación de uso."),
          new Usage(0, false, DEFAULT_TUTOR_ROLE),
          new Sources(List.of(), request.conversacionId()));
    }

    Answering answering = new Answering(request, actor, authorizedDocIds, docKey);
    var cached = request.conversacionId() != null || invocation.enabled(request) ? Optional.<Response>empty()
        : guardrail.getCachedResponse(docKey, request.pregunta());
    if (cached.isPresent()) {
      return fromCache(cached.get(), answering);
    }

    SupportPolicy policy = supportPolicies.current();

    // Curso sin IA: búsqueda con el embedding local y síntesis extractiva (0
    // tokens).
    if (!courseHasAi) {
      // La métrica SIN_IA describe "respuesta sin modelo": puede recuperar por
      // léxico o por similitud con el vector en proceso.
      metrics.recordModality(RagModality.SIN_IA);
      // Una modalidad forzada a léxico no se ignora: no se vectoriza de más.
      if (modalitySelector.selected() == RagModality.SIN_IA) {
        return respondLexically(answering, policy);
      }
      return respondWithoutModel(answering, policy);
    }

    // Modo SIN IA (LLM-EP09-H10, T9): recuperación léxica y síntesis
    // extractiva,
    // sin vectorizar la pregunta ni invocar al modelo (0 tokens).
    if (modalitySelector.selected() == RagModality.SIN_IA) {
      metrics.recordModality(RagModality.SIN_IA);
      return respondLexically(answering, policy);
    }

    return invocation.invoke(new RagEconomicGate.Call(request, actor, key, fingerprint, modelTimeout.plus(embeddingTimeout)),
        () -> respondWithAi(answering, policy));
  }

  /** Hit de caché (#679): texto y citas, con la conversación del alumno.
   * @param hit respuesta cacheada
   * @param answering consulta autorizada del alumno
   * @return la respuesta con la conversación del consultante */
  private Response fromCache(Response hit, Answering answering) {
    UUID conversationId = recordCachedExchange(answering, hit);
    return new Response(
        new Answer(
            hit.respuesta(),
            hit.estado(),
            "Respuesta servida desde caché en memoria (0 tokens gastados)."),
        new Usage(0, true, hit.rolTutor()),
        new Sources(hit.fuentes(), conversationId));
  }

  /** Registra el intercambio cacheado en la conversación del alumno. Un fallo
   * de persistencia no rompe el hit: se responde igual, con la conversación
   * propia del pedido (o ninguna), nunca con la de otro alumno.
   * @param answering consulta autorizada del alumno
   * @param hit respuesta cacheada
   * @return la conversación del alumno, o la pedida si no se pudo registrar */
  private UUID recordCachedExchange(Answering answering, Response hit) {
    var request = answering.request();
    try {
      Conversation conversation =
          conversationRegistry.resolve(request, answering.authorizedDocIds());
      messages.save(Message.de(conversation.id(), Message.ROL_ALUMNO, request.pregunta()));
      messages.save(Message.de(conversation.id(), Message.ROL_TUTOR, hit.respuesta()));
      return conversation.id();
    } catch (DataAccessException failure) {
      // Solo la persistencia es best-effort: un CodedException (conversación de
      // otro curso) es un rechazo del pedido y se propaga.
      LOG.warn(
          "Chat RAG: no se pudo registrar el intercambio servido desde caché"
              + " [courseCohortId={}, requestId={}, motivo={}]",
          request.courseCohortId(),
          answering.actor().requestId(),
          failure.getClass().getSimpleName());
      return request.conversacionId();
    }
  }

  private Response respondWithAi(Answering answering, SupportPolicy policy) {
    var request = answering.request();
    var actor = answering.actor();
    var authorizedDocIds = answering.authorizedDocIds();
    EmbeddingResult queryEmbedding;
    try {
      // ADR-027: la pregunta se vectoriza con el modelo de embeddings del
      // curso.
      queryEmbedding = AiCallScope.with(
          RagChatInvocation.attribution(request.courseCohortId()),
          () -> embeddings.embed(request.pregunta(), embeddingTimeout));
    } catch (EmbeddingTimeoutException
        | InvalidEmbeddingException
        | ProviderUnavailableException
        | ProviderException exception) {
      // LLM-EP09-H10 (T12): ante un fallo del proveedor de embeddings se
      // reintenta
      // por el camino léxico si el fallback está habilitado (mismo contrato).
      // ProviderException y ProviderUnavailableException incluidos: una caída
      // del
      // proveedor (breaker abierto, onnx-local caído) degrada a léxico; nunca
      // se
      // responde 503 por los embeddings.
      if (modalitySelector.fallbackEnabled()) {
        LOG.warn(
            "Chat RAG degradado a recuperación léxica (embeddings no disponibles)"
                + " [courseCohortId={}, traceparent={}, requestId={}]",
            request.courseCohortId(),
            actor.traceparent(),
            actor.requestId());
        metrics.recordFallback("embedding");
        metrics.recordModality(RagModality.SIN_IA);
        return respondLexically(answering, policy);
      }
      return unavailable(request);
    }

    List<DocumentChunk> retrieved =
        retrievalService
            .retrieve(
                request.courseCohortId(),
                authorizedDocIds,
                new RetrievalQuery(request.pregunta(), queryEmbedding.vector(), policy.topK()))
            .chunks();
    metrics.recordModality(RagModality.CON_IA);
    return switch (policy.evaluate(retrieved)) {
      case SupportAssessment.Supported supported ->
          answerWithEvidence(answering, supported.evidence());
      case SupportAssessment.InsufficientSupport insufficient ->
          sinRespaldo(request, actor, insufficient);
    };
  }

  // Curso sin IA: la pregunta se vectoriza en proceso (ONNX local) y la
  // respuesta es extractiva. Es una operación gratuita: ante cualquier falla
  // esperable del embedding (timeout, vector inválido, configuración,
  // proveedor,
  // presupuesto del gateway o curso que dejó de habilitar el RAG en el medio)
  // se
  // degrada a búsqueda léxica.
  private Response respondWithoutModel(Answering answering, SupportPolicy policy) {
    var request = answering.request();
    float[] vector;
    try {
      vector = AiCallScope.with(
          RagChatInvocation.attribution(request.courseCohortId()),
          () -> embeddings.embed(request.pregunta(), embeddingTimeout)).vector();
    } catch (EmbeddingTimeoutException
        | InvalidEmbeddingException
        | ProviderUnavailableException
        | ProviderException
        | BudgetExceededException
        | CourseAiDisabledException
        | IllegalStateException exception) {
      LOG.warn(
          "Chat RAG sin IA degradado a recuperación léxica [courseCohortId={}, motivo={}]",
          request.courseCohortId(),
          exception.getClass().getSimpleName());
      metrics.recordFallback("embedding");
      return respondLexically(answering, policy);
    }
    metrics.recordLocalRetrieval();
    return respondExtractively(answering, vector, policy);
  }

  /** Recuperación léxica + síntesis extractiva (modo SIN IA y fallback, T8–T12).
   * @param answering datos de la consulta ya validada
   * @param policy política de respaldo vigente
   * @return la respuesta extractiva o la abstención controlada */
  private Response respondLexically(Answering answering, SupportPolicy policy) {
    return respondExtractively(answering, null, policy);
  }

  // Sin vector la recuperación es léxica; con vector, por similitud.
  private Response respondExtractively(Answering answering, float[] vector, SupportPolicy policy) {
    List<DocumentChunk> retrieved =
        retrievalService
            .retrieve(
                answering.request().courseCohortId(),
                answering.authorizedDocIds(),
                new RetrievalQuery(answering.request().pregunta(), vector, policy.topK()))
            .chunks();
    return switch (policy.evaluate(retrieved)) {
      case SupportAssessment.Supported supported ->
          answerExtractively(answering, supported.evidence());
      case SupportAssessment.InsufficientSupport insufficient ->
          sinRespaldo(answering.request(), answering.actor(), insufficient);
    };
  }

  /** Respuesta de indisponibilidad del tutor, sin persistir nada.
   * @param request consulta del alumno
   * @return la respuesta controlada con estado {@code UNAVAILABLE} */
  private static Response unavailable(Request request) {
    return new Response(
        new Answer(
            "El tutor no está disponible en este momento. Podés reintentar tu consulta en unos"
                + " segundos.",
            "UNAVAILABLE",
            null),
        new Usage(0, false, DEFAULT_TUTOR_ROLE),
        new Sources(List.of(), request.conversacionId()));
  }

  /** Datos de la consulta ya validada que necesita el camino con respaldo.
   * @param request pregunta y fuentes pedidas
   * @param actor identidad del alumno
   * @param authorizedDocIds fuentes autorizadas de la cohorte
   * @param docKey clave de caché de la combinación cohorte + fuentes */
  private record Answering(
      Request request, CallerIdentity actor, List<UUID> authorizedDocIds, String docKey) { }

  private Response answerWithEvidence(Answering answering, List<DocumentChunk> contextChunks) {
    Request request = answering.request();
    CallerIdentity actor = answering.actor();
    List<UUID> authorizedDocIds = answering.authorizedDocIds();
    String docKey = answering.docKey();
    List<DocumentChunk> citationChunks =
        contextChunks.subList(0, Math.min(CITATION_TOP_K, contextChunks.size()));
    List<SourceCitation> fuentes =
        RagCitationFactory.build(citationChunks, CITATION_SNIPPET_LENGTH);

    Conversation conversation = conversationRegistry.resolve(request, authorizedDocIds);
    List<Message> historicoReciente = conversationRegistry.recentHistory(conversation.id());
    messages.save(Message.de(conversation.id(), Message.ROL_ALUMNO, request.pregunta()));

    String systemPrompt =
        systemPromptTemplate.replace("{totalFuentes}", String.valueOf(authorizedDocIds.size()));
    String userPrompt = userPrompts.build(contextChunks, historicoReciente, request.pregunta());

    var modelResult = ProviderSessionScope.with(conversation.id(),
        () -> invokeTutor(systemPrompt, userPrompt, actor, answering.request().courseCohortId()));
    String respuestaTexto;
    String estado;
    boolean degraded = false;
    if (modelResult.isPresent()) {
      var verdict =
          review.review(modelResult.get().text(), systemPrompt, contextChunks, RagChatSupport.consulta(request, actor));
      respuestaTexto = verdict.texto();
      estado = verdict.estado();
    } else if (modalitySelector.fallbackEnabled()) {
      // LLM-EP09-H10 (T12): el modelo no respondió (cuota/red/breaker). Se
      // degrada
      // a síntesis extractiva sobre la MISMA evidencia recuperada, sin
      // re-invocar
      // al modelo ni repetir la recuperación.
      respuestaTexto = ExtractiveAnswerSynthesizer.synthesize(contextChunks);
      estado = ESTADO_OK;
      degraded = true;
      metrics.recordFallback("model");
      LOG.warn(
          "Chat RAG degradado a síntesis extractiva (modelo no disponible) [courseCohortId={},"
              + " traceparent={}, requestId={}]",
          request.courseCohortId(),
          actor.traceparent(),
          actor.requestId());
    } else {
      respuestaTexto =
          "El tutor no está disponible en este momento. Podés reintentar tu consulta en unos"
              + " segundos.";
      estado = "UNAVAILABLE";
    }

    messages.save(Message.de(conversation.id(), Message.ROL_TUTOR, respuestaTexto));

    int tokensEstimados =
        degraded
            ? 0
            : ((systemPrompt.length() + userPrompt.length()) / ESTIMATED_CHARS_PER_TOKEN)
                + (respuestaTexto.length() / ESTIMATED_CHARS_PER_TOKEN);
    Response response =
        new Response(
            new Answer(
                respuestaTexto,
                estado,
                RagChatSupport.validationMessage(estado, authorizedDocIds.size())),
            new Usage(tokensEstimados, false, DEFAULT_TUTOR_ROLE),
            new Sources(ESTADOS_DESCARTADOS.contains(estado) ? List.of() : fuentes,
                conversation.id()));

    audit.record(
        OPERATION,
        "rag-interaction",
        UUID.randomUUID(),
        actor,
        "{\"courseCohortId\":\""
            + request.courseCohortId()
            + "\",\"documentIds\":"
            + authorizedDocIds.size()
            + ",\"conversacionId\":\""
            + conversation.id()
            + "\",\"estado\":\""
            + estado
            + "\"}");
    if (!ESTADOS_DESCARTADOS.contains(estado) && !degraded && request.conversacionId() == null && !invocation.enabled(request)) {
      guardrail.cacheResponse(docKey, request.pregunta(), response);
    }
    return response;
  }

  /** Respuesta del modo SIN IA (LLM-EP09-H10, T11): misma forma de contrato que
   * el camino CON IA, pero sin invocar al modelo (0 tokens) — síntesis
   * extractiva con citas verbatim `documento · página`.
   * @param answering datos de la consulta ya validada
   * @param evidence fragmentos que respaldan la respuesta
   * @return la respuesta extractiva con sus citas */
  private Response answerExtractively(Answering answering, List<DocumentChunk> evidence) {
    Request request = answering.request();
    List<UUID> authorizedDocIds = answering.authorizedDocIds();
    List<DocumentChunk> citationChunks =
        evidence.subList(0, Math.min(CITATION_TOP_K, evidence.size()));
    List<SourceCitation> fuentes =
        RagCitationFactory.build(citationChunks, CITATION_SNIPPET_LENGTH);

    Conversation conversation = conversationRegistry.resolve(request, authorizedDocIds);
    messages.save(Message.de(conversation.id(), Message.ROL_ALUMNO, request.pregunta()));

    String respuestaTexto = ExtractiveAnswerSynthesizer.synthesize(evidence);
    messages.save(Message.de(conversation.id(), Message.ROL_TUTOR, respuestaTexto));

    Response response =
        new Response(
            new Answer(
                respuestaTexto, ESTADO_OK, RagChatSupport.validationMessage(ESTADO_OK, authorizedDocIds.size())),
            new Usage(0, false, DEFAULT_TUTOR_ROLE),
            new Sources(fuentes, conversation.id()));

    audit.record(
        OPERATION,
        "rag-interaction",
        UUID.randomUUID(),
        answering.actor(),
        "{\"courseCohortId\":\""
            + request.courseCohortId()
            + "\",\"documentIds\":"
            + authorizedDocIds.size()
            + ",\"conversacionId\":\""
            + conversation.id()
            + "\",\"estado\":\""
            + ESTADO_OK
            + "\",\"modality\":\"SIN_IA\"}");
    if (request.conversacionId() == null && !invocation.enabled(request)) {
      guardrail.cacheResponse(answering.docKey(), request.pregunta(), response);
    }
    return response;
  }

  /** @param systemPrompt instrucciones de sistema para la consulta RAG
   * @param userPrompt consulta RAG con sus fuentes recuperadas
   * @param actor identidad y correlación de la consulta
   * @param courseCohortId curso de la consulta
   * @return resultado del modelo, o vacío ante un fallo controlado */
  private Optional<ModelInvocationResult> invokeTutor(
      String systemPrompt, String userPrompt, CallerIdentity actor, UUID courseCohortId) {
    try {
      // HU 10113: con el curso en el scope se usa el tutor del curso,
      // igual que al vectorizar la pregunta.
      return Optional.of(AiCallScope.with(
          RagChatInvocation.attribution(courseCohortId),
          () -> models.invokeTutorWithActor(systemPrompt, userPrompt, modelTimeout,
              maxOutputTokens, actor)));
    } catch (ModelTimeoutException
        | InvalidModelResponseException
        | ProviderUnavailableException
        | BudgetExceededException
        | ProviderException
        | IllegalStateException exception) {
      LOG.warn(
          "Tutor no disponible para chat RAG [motivo={}]",
          exception.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  private Response sinFuente(Request request, CallerIdentity actor) {
    review.abstained(RagMetrics.AbstentionReason.NO_SOURCE, RagChatSupport.consulta(request, actor));
    return new Response(
        new Answer(
            "Debes seleccionar al menos una fuente o documento en el panel lateral para formular tu"
                + " consulta.",
            "BLOCKED_NO_SOURCE",
            "No se ha seleccionado ninguna fuente autorizada para la consulta."),
        new Usage(0, false, DEFAULT_TUTOR_ROLE),
        new Sources(List.of(), request.conversacionId()));
  }

  /** Abstención por respaldo insuficiente (LLM-EP09-H04), como {@link #sinFuente}
   * sin modelo, conversación ni caché (la política cambia sin redeploy).
   * @param request consulta del alumno
   * @param actor identidad y correlación de quien consulta
   * @param insufficient evaluación que no alcanzó el respaldo mínimo
   * @return respuesta de abstención sin fuentes */
  private Response sinRespaldo(
      Request request, CallerIdentity actor, SupportAssessment.InsufficientSupport insufficient) {
    review.abstained(RagMetrics.AbstentionReason.INSUFFICIENT_SUPPORT, RagChatSupport.consulta(request, actor));
    return new Response(
        new Answer(
            "El material seleccionado no alcanza para responder esta pregunta con respaldo. Probá"
                + " reformularla o elegí otra fuente del curso.",
            ESTADO_SIN_RESPALDO,
            String.format(
                "Fragmentos con respaldo suficiente: %d de %d requeridos.",
                insufficient.supportingChunks(), insufficient.requiredChunks())),
        new Usage(0, false, DEFAULT_TUTOR_ROLE),
        new Sources(List.of(), request.conversacionId()));
  }

  /** Espejo de `RagChatRequest` del contrato v1.
   * @param courseCohortId curso/cohorte de la consulta
   * @param learnerId alumno que consulta
   * @param documentIds fuentes seleccionadas por el alumno
   * @param pregunta pregunta del alumno
   * @param conversacionId conversación a la que se agrega el intercambio */
  public record Request(
      UUID courseCohortId,
      UUID learnerId,
      List<UUID> documentIds,
      String pregunta,
      UUID conversacionId) { }

  /** Contenido de la respuesta del tutor.
   * @param respuesta texto generado
   * @param estado estado de la consulta
   * @param mensajeValidacion detalle de validación */
  public record Answer(String respuesta, String estado, String mensajeValidacion) { }

  /** Consumo y rol aplicados a la respuesta.
   * @param tokensGastados consumo estimado
   * @param cached si provino de caché
   * @param rolTutor rol aplicado */
  public record Usage(int tokensGastados, boolean cached, String rolTutor) { }

  /** Fuentes y conversación asociadas a la respuesta.
   * @param fuentes citas recuperadas
   * @param conversacionId conversación actualizada */
  public record Sources(List<SourceCitation> fuentes, UUID conversacionId) { }

  /** Respuesta del tutor RAG, sus fuentes y el consumo estimado.
   * @param answer contenido generado
   * @param usage consumo y rol aplicados
   * @param sources fuentes y conversación asociadas */
  public record Response(
      @JsonUnwrapped Answer answer,
      @JsonUnwrapped Usage usage,
      @JsonUnwrapped Sources sources) {
    /** @return texto generado */
    public String respuesta() {
      return answer.respuesta();
    }
    /** @return estado de la consulta */
    public String estado() {
      return answer.estado();
    }
    /** @return detalle de validación */
    public String mensajeValidacion() {
      return answer.mensajeValidacion();
    }
    /** @return consumo estimado */
    public int tokensGastados() {
      return usage.tokensGastados();
    }
    /** @return si provino de caché */
    public boolean cached() {
      return usage.cached();
    }
    /** @return rol aplicado */
    public String rolTutor() {
      return usage.rolTutor();
    }
    /** @return citas recuperadas */
    public List<SourceCitation> fuentes() {
      return sources.fuentes();
    }
    /** @return conversación actualizada */
    public UUID conversacionId() {
      return sources.conversacionId();
    }
  }

  // Cita de una fuente recuperada por el chat RAG, con ubicación y, si vino de
  // una figura, su clasificación visual (HU #3989).
  public record SourceCitation(
      UUID documentId,
      String documentName,
      int pageNumber,
      int chunkIndex,
      double score,
      String textoExtracto,
      String pageType,
      String imageRef,
      String sourcePath,
      String sourceRevision) {

    /** @param documentIdParam id del documento fuente
     * @param documentNameParam nombre del documento fuente
     * @param pageNumberParam página del fragmento
     * @param chunkIndexParam índice del fragmento
     * @param scoreParam similitud con la pregunta
     * @param textoExtractoParam extracto citado */
    public SourceCitation(
        UUID documentIdParam,
        String documentNameParam,
        int pageNumberParam,
        int chunkIndexParam,
        double scoreParam,
        String textoExtractoParam) {
      this(
          documentIdParam,
          documentNameParam,
          pageNumberParam,
          chunkIndexParam,
          scoreParam,
          textoExtractoParam,
          null,
          null,
          null,
          null);
    }
  }
}
