package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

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
  /** Cantidad de mensajes recientes incluidos como historial en el prompt. */
  private static final int HISTORY_WINDOW = 4;

  /** Invocación al modelo tutor, vía AI Gateway. */
  private final ModelInvocationService models;
  /** Vectorización de la pregunta del alumno. */
  private final EmbeddingInvocationService embeddings;
  /** Almacén vectorial de búsqueda por similitud. */
  private final VectorStorePort vectorStore;
  /** Repositorio de documentos RAG, para validar las fuentes autorizadas del
   * curso. */
  private final RagDocumentRepository documents;
  /** Política de respaldo vigente (editable por ADMIN, #3955). */
  private final SupportPolicyPort supportPolicies;
  /** Repositorio de conversaciones. */
  private final ConversationRepository conversations;
  /** Repositorio de mensajes de una conversación. */
  private final MessageRepository messages;
  /** Guardarraíles de la consulta y caché de respuestas en memoria. */
  private final RagQueryGuardrail guardrail;
  /** Registro de auditoría de cada respuesta del chat RAG. */
  private final AuditRepository audit;
  /** Repositorio de idempotencia, para no duplicar respuestas en reintentos. */
  private final IdempotencyRepository idempotency;
  /** Mapper Jackson usado para persistir/leer el payload idempotente. */
  private final ObjectMapper mapper;
  /** Métricas de consulta y retrieval RAG (#4010). */
  private final RagMetrics metrics;
  /** Revisión de la respuesta del modelo y registro de abstenciones. */
  private final RagAnswerReview review;
  /** Timeout aplicado a la invocación del modelo tutor. */
  private final Duration modelTimeout;
  /** Timeout aplicado a la generación del embedding de la pregunta. */
  private final Duration embeddingTimeout;
  /** Plantilla del prompt de sistema, leída de
   * `prompts/tutor-rag/system-v2.txt` (#3959; v1 se conserva). */
  private final String systemPromptTemplate;
  /** Prompt de usuario, con la plantilla de
   * `prompts/tutor-rag/user-v2.txt` (#3959; v1 se conserva). */
  private final RagPromptBuilder userPrompts;

  /** Recuperación RAG: embeddings de la pregunta, búsqueda semántica, fuentes
   * del curso y política de respaldo.
   * @param embeddings vectorización de la pregunta del alumno
   * @param vectorStore almacén vectorial de búsqueda por similitud
   * @param documents repositorio de documentos RAG del curso
   * @param supportPolicies política de respaldo vigente */
  public record RagRetrieval(
      EmbeddingInvocationService embeddings,
      VectorStorePort vectorStore,
      RagDocumentRepository documents,
      SupportPolicyPort supportPolicies) { }

  /** Auditoría, idempotencia y métricas: se registran al completar la operación.
   * @param audit registro de auditoría
   * @param idempotency repositorio de idempotencia
   * @param mapper mapper Jackson para el payload idempotente
   * @param metrics abstenciones por motivo (#3962) */
  public record Bookkeeping(
      AuditRepository audit,
      IdempotencyRepository idempotency,
      ObjectMapper mapper,
      RagMetrics metrics) {
    /** Sin métricas: no cuenta abstenciones.
     * @param auditParam registro de auditoría
     * @param idempotencyParam repositorio de idempotencia
     * @param mapperParam mapper Jackson para el payload idempotente */
    public Bookkeeping(
        AuditRepository auditParam, IdempotencyRepository idempotencyParam,
        ObjectMapper mapperParam) {
      this(auditParam, idempotencyParam, mapperParam, new RagMetrics());
    }
  }

  /** Timeouts de invocación al modelo y al servicio de embeddings, tunables por
   * configuración.
   * @param modelTimeoutMs timeout de invocación al modelo tutor
   * @param embeddingTimeoutMs timeout de generación del embedding */
  public record Timeouts(long modelTimeoutMs, long embeddingTimeoutMs) { }

  /** @param modelsParam invocación al modelo tutor
   * @param retrieval embeddings, vector store y documentos para RAG
   * @param conversationStore repositorios de conversaciones y mensajes
   * @param guardrailParam guardarraíles y caché de respuestas
   * @param bookkeeping auditoría, idempotencia, mapper Jackson y métricas
   * @param timeouts timeouts de modelo y de embedding */
  public RagChatService(
      ModelInvocationService modelsParam,
      RagRetrieval retrieval,
      TutorInteractionService.ConversationStore conversationStore,
      RagQueryGuardrail guardrailParam,
      Bookkeeping bookkeeping,
      Timeouts timeouts) {
    this.models = modelsParam;
    this.embeddings = retrieval.embeddings();
    this.vectorStore = retrieval.vectorStore();
    this.documents = retrieval.documents();
    this.supportPolicies = retrieval.supportPolicies();
    this.conversations = conversationStore.conversations();
    this.messages = conversationStore.messages();
    this.guardrail = guardrailParam;
    this.audit = bookkeeping.audit();
    this.idempotency = bookkeeping.idempotency();
    this.mapper = bookkeeping.mapper();
    this.metrics = bookkeeping.metrics();
    this.review = new RagAnswerReview(bookkeeping.metrics());
    this.modelTimeout = Duration.ofMillis(timeouts.modelTimeoutMs());
    this.embeddingTimeout = Duration.ofMillis(timeouts.embeddingTimeoutMs());
    this.systemPromptTemplate = readPrompt("system-v2.txt");
    this.userPrompts = new RagPromptBuilder(readPrompt("user-v2.txt"));
  }

  private String readPrompt(String file) {
    try (InputStream in =
        Thread.currentThread().getContextClassLoader()
            .getResourceAsStream("prompts/tutor-rag/" + file)) {
      if (in == null) {
        return "";
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (Exception exception) {
      return "";
    }
  }

  /** Responde una pregunta del alumno sobre el material del curso (`POST
   * /api/llm/rag/chat`), validando fuentes autorizadas, aplicando.
   * @param request pregunta, fuentes seleccionadas y conversación
   * @param idempotencyKey clave de idempotencia de la respuesta
   * @param actor identidad del alumno que consulta
   * @return la respuesta generada (o de abstención/error controlado) */
  public Response responder(Request request, UUID idempotencyKey, CallerIdentity actor) {
    long startTime = System.nanoTime();
    String hash = hash(request);
    var replay = idempotency.replay(OPERATION, actor, idempotencyKey, hash);
    if (replay.isPresent()) {
      return parse(replay.get());
    }

    Response response;
    try {
      response = doRespond(request, actor);
      idempotency.complete(
          OPERATION, actor, idempotencyKey, UUID.randomUUID(), mapper.valueToTree(response));
      String outcome = "OK".equals(response.estado()) ? "answered"
          : ("UNAVAILABLE".equals(response.estado()) ? "error" : "abstained");
      metrics.recordQueryDuration(Duration.ofNanos(System.nanoTime() - startTime), outcome);
      return response;
    } catch (RuntimeException ex) {
      metrics.recordQueryDuration(Duration.ofNanos(System.nanoTime() - startTime), "error");
      throw ex;
    }
  }

  private Response doRespond(Request request, CallerIdentity actor) {
    List<UUID> requested = request.documentIds() == null ? List.of() : request.documentIds();
    if (requested.isEmpty()) {
      return sinFuente(request, actor);
    }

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
                .collect(Collectors.joining(";"));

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

    var cached = guardrail.getCachedResponse(docKey, request.pregunta());
    if (cached.isPresent()) {
      Response hit = cached.get();
      return new Response(
          new Answer(
              hit.respuesta(),
              hit.estado(),
              "Respuesta servida desde caché en memoria (0 tokens gastados)."),
          new Usage(0, true, hit.rolTutor()),
          new Sources(hit.fuentes(), hit.conversacionId()));
    }

    EmbeddingResult queryEmbedding;
    try {
      queryEmbedding = embeddings.embed(request.pregunta(), embeddingTimeout);
    } catch (EmbeddingTimeoutException | InvalidEmbeddingException exception) {
      return new Response(
          new Answer(
              "El tutor no está disponible en este momento. Podés reintentar tu consulta en unos"
                  + " segundos.",
              "UNAVAILABLE",
              null),
          new Usage(0, false, DEFAULT_TUTOR_ROLE),
          new Sources(List.of(), request.conversacionId()));
    }

    SupportPolicy policy = supportPolicies.current();
    long retrievalStart = System.nanoTime();
    List<DocumentChunk> retrieved;
    try {
      retrieved =
          supportPolicies.excludeSuspectChunks()
              ? vectorStore.searchTopKExcludingSuspects(
                  request.courseCohortId(), authorizedDocIds, queryEmbedding.vector(), policy.topK())
              : vectorStore.searchTopK(
                  request.courseCohortId(), authorizedDocIds, queryEmbedding.vector(), policy.topK());
      metrics.recordRetrievalDuration(
          Duration.ofNanos(System.nanoTime() - retrievalStart),
          retrieved.isEmpty() ? "empty" : "success");
    } catch (RuntimeException ex) {
      metrics.recordRetrievalDuration(
          Duration.ofNanos(System.nanoTime() - retrievalStart), "error");
      throw ex;
    }
    metrics.recordChunksRetrieved(retrieved.size());
    for (DocumentChunk chunk : retrieved) {
      metrics.recordSimilarityScore(chunk.similarityScore());
    }
    return switch (policy.evaluate(retrieved)) {
      case SupportAssessment.Supported supported ->
          answerWithEvidence(new Answering(request, actor, authorizedDocIds, docKey),
              supported.evidence());
      case SupportAssessment.InsufficientSupport insufficient ->
          sinRespaldo(request, actor, insufficient);
    };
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
        citationChunks.stream()
            .map(
                chunk ->
                    new SourceCitation(
                        chunk.documentId(),
                        chunk.documentName() != null ? chunk.documentName() : "Documento",
                        chunk.pageNumber(),
                        chunk.chunkIndex(),
                        chunk.similarityScore(),
                        truncate(chunk.contentText(), CITATION_SNIPPET_LENGTH),
                        chunk.pageType(),
                        chunk.imageRef()))
            .collect(Collectors.toList());

    Conversation conversation = resolveConversation(request, authorizedDocIds);
    List<Message> historicoReciente = recentHistory(conversation.id());
    messages.save(Message.de(conversation.id(), Message.ROL_ALUMNO, request.pregunta()));

    String systemPrompt =
        systemPromptTemplate.replace("{totalFuentes}", String.valueOf(authorizedDocIds.size()));
    String userPrompt = userPrompts.build(contextChunks, historicoReciente, request.pregunta());

    var modelResult = invokeTutor(systemPrompt, userPrompt);
    String respuestaTexto;
    String estado;
    if (modelResult.isPresent()) {
      var verdict =
          review.review(modelResult.get().text(), systemPrompt, contextChunks, consulta(request, actor));
      respuestaTexto = verdict.texto();
      estado = verdict.estado();
    } else {
      respuestaTexto =
          "El tutor no está disponible en este momento. Podés reintentar tu consulta en unos"
              + " segundos.";
      estado = "UNAVAILABLE";
    }

    messages.save(Message.de(conversation.id(), Message.ROL_TUTOR, respuestaTexto));

    int tokensEstimados =
        ((systemPrompt.length() + userPrompt.length()) / ESTIMATED_CHARS_PER_TOKEN)
            + (respuestaTexto.length() / ESTIMATED_CHARS_PER_TOKEN);
    Response response =
        new Response(
            new Answer(
                respuestaTexto,
                estado,
                validationMessage(estado, authorizedDocIds.size())),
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
    if (!ESTADOS_DESCARTADOS.contains(estado)) {
      guardrail.cacheResponse(docKey, request.pregunta(), response);
    }
    return response;
  }

  /** Invoca TUTOR y traduce exclusivamente los fallos controlados del Gateway.
   * `IllegalStateException` queda limitado a este borde porque hoy representa
   * una función TUTOR sin configuración válida.
   * @param systemPrompt instrucciones de sistema para la consulta RAG
   * @param userPrompt consulta RAG con sus fuentes recuperadas
   * @return resultado del modelo, o vacío ante un fallo controlado */
  private Optional<ModelInvocationResult> invokeTutor(String systemPrompt, String userPrompt) {
    try {
      return Optional.of(models.invoke(ModelFunction.TUTOR, systemPrompt, userPrompt, modelTimeout));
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
    review.abstained(RagMetrics.AbstentionReason.NO_SOURCE, consulta(request, actor));
    return new Response(
        new Answer(
            "Debes seleccionar al menos una fuente o documento en el panel lateral para formular tu"
                + " consulta.",
            "BLOCKED_NO_SOURCE",
            "No se ha seleccionado ninguna fuente autorizada para la consulta."),
        new Usage(0, false, DEFAULT_TUTOR_ROLE),
        new Sources(List.of(), request.conversacionId()));
  }

  private static String validationMessage(String estado, int fuentes) {
    if (ESTADO_OK.equals(estado)) {
      return String.format("Respuesta generada a partir de %d fuente(s) seleccionada(s).", fuentes);
    }
    return ESTADO_CITA_INVALIDA.equals(estado)
        ? "La respuesta citaba fuentes o páginas que no estaban entre los fragmentos recuperados."
        : null;
  }

  /** Abstención por respaldo insuficiente (LLM-EP09-H04), como {@link #sinFuente}
   * sin modelo, conversación ni caché (la política cambia sin redeploy).
   * @param request consulta del alumno
   * @param actor identidad y correlación de quien consulta
   * @param insufficient evaluación que no alcanzó el respaldo mínimo
   * @return respuesta de abstención sin fuentes */
  private Response sinRespaldo(
      Request request, CallerIdentity actor, SupportAssessment.InsufficientSupport insufficient) {
    review.abstained(RagMetrics.AbstentionReason.INSUFFICIENT_SUPPORT, consulta(request, actor));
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

  private static RagAnswerReview.Consulta consulta(Request request, CallerIdentity actor) {
    return new RagAnswerReview.Consulta(request.courseCohortId(), actor);
  }

  private Conversation resolveConversation(Request request, List<UUID> docIds) {
    if (request.conversacionId() != null) {
      Optional<Conversation> existing = conversations.findById(request.conversacionId());
      if (existing.isPresent()) {
        Conversation conversation = existing.get();
        // Aislamiento entre cohortes: reutilizar una conversación de otro curso filtraria
        // historial de otra cohorte al prompt del tutor.
        if (!request.courseCohortId().equals(conversation.courseCohortId())) {
          throw new ResponseStatusException(
              HttpStatus.FORBIDDEN, "La conversación no pertenece a este curso");
        }
        return conversation;
      }
    }
    return conversations.save(nuevaConversacion(request, docIds));
  }

  private Conversation nuevaConversacion(Request request, List<UUID> docIds) {
    String titulo =
        docIds.size() == 1
            ? documents
                .findById(docIds.get(0))
                .map(d -> "Tutoría: " + d.fileName())
                .orElse("Tutoría RAG")
            : "Tutoría Multi-Fuente (" + docIds.size() + " fuentes)";
    return Conversation.nueva(request.courseCohortId(), request.learnerId(), null, titulo);
  }

  private List<Message> recentHistory(UUID conversationId) {
    List<Message> all = messages.findByConversationId(conversationId);
    return all.subList(Math.max(0, all.size() - HISTORY_WINDOW), all.size());
  }

  private String truncate(String text, int maxLength) {
    if (text == null) {
      return "";
    }
    return text.length() <= maxLength ? text : text.substring(0, maxLength) + "...";
  }

  private Response parse(com.fasterxml.jackson.databind.JsonNode node) {
    try {
      return mapper.treeToValue(node, Response.class);
    } catch (Exception exception) {
      throw new IllegalStateException(
          "No se pudo leer la respuesta idempotente del chat RAG", exception);
    }
  }

  private String hash(Request request) {
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      String docIds =
          request.documentIds() == null
              ? ""
              : request.documentIds().stream()
                  .map(UUID::toString)
                  .sorted()
                  .collect(Collectors.joining(","));
      String canonical =
          request.courseCohortId()
              + "|"
              + request.learnerId()
              + "|"
              + docIds
              + "|"
              + request.pregunta()
              + "|"
              + request.conversacionId();
      return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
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
      String imageRef) {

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
          null);
    }
  }
}
