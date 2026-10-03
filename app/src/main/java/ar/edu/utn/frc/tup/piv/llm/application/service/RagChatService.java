package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CitationCheck;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PromptLeakCheck;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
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
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Implementa `POST /api/llm/rag/chat` —
 * `docs/contracts/llm-service-v1.openapi.yaml` (`RagChatRequest`/`Response`).
 * Orquesta: validación de fuentes (partición obligatoria por `courseCohortId`,
 * `AGENTS.md` §2) → {@link RagQueryGuardrail} → caché → embedding de la
 * pregunta ({@link EmbeddingInvocationService}) → búsqueda semántica ({@link
 * VectorStorePort}) → política de respaldo ({@link SupportPolicy}: sin
 * fragmentos suficientes se abstiene sin llamar al modelo, LLM-EP09-H04) →
 * prompt con citas de fuente/página. */
@Service
public class RagChatService {
  /** Logger de abstenciones (sin texto del modelo ni prompts). */
  private static final Logger LOG = LoggerFactory.getLogger(RagChatService.class);
  /** Nombre de operación usado para idempotencia y auditoría. */
  private static final String OPERATION = "rag.chat";
  /** Rol mostrado del tutor en la respuesta. */
  private static final String DEFAULT_TUTOR_ROLE = "Profesor Tutor Pedagógico";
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
  /** Delimitadores del prompt v2 que un fragmento no puede traer adentro: si
   * aparecen en el material se neutralizan para que no cierre su bloque. */
  private static final Pattern PROMPT_TAGS =
      Pattern.compile(
          "<\\s*/?\\s*(material_no_confiable|contexto_fuentes|historial_reciente|pregunta_estudiante)"
              + "[^>]*>",
          Pattern.CASE_INSENSITIVE);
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
  /** Abstenciones por motivo (#3962). */
  private final RagMetrics metrics;
  /** Timeout aplicado a la invocación del modelo tutor. */
  private final Duration modelTimeout;
  /** Timeout aplicado a la generación del embedding de la pregunta. */
  private final Duration embeddingTimeout;
  /** Plantilla del prompt de sistema, leída de
   * `prompts/tutor-rag/system-v2.txt` (#3959; v1 se conserva). */
  private final String systemPromptTemplate;
  /** Plantilla del prompt de usuario, leída de
   * `prompts/tutor-rag/user-v2.txt` (#3959; v1 se conserva). */
  private final String userPromptTemplate;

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

  /** Auditoría e idempotencia: siempre se registran juntas al completar la
   * operación.
   * @param audit registro de auditoría
   * @param idempotency repositorio de idempotencia
   * @param mapper mapper Jackson para el payload idempotente */
  public record Bookkeeping(
      AuditRepository audit, IdempotencyRepository idempotency, ObjectMapper mapper) { }

  /** Timeouts de invocación al modelo y al servicio de embeddings, tunables por
   * configuración.
   * @param modelTimeoutMs timeout de invocación al modelo tutor
   * @param embeddingTimeoutMs timeout de generación del embedding */
  public record Timeouts(long modelTimeoutMs, long embeddingTimeoutMs) { }

  /** @param modelsParam invocación al modelo tutor
   * @param retrieval embeddings, vector store y documentos para RAG
   * @param conversationStore repositorios de conversaciones y mensajes
   * @param guardrailParam guardarraíles y caché de respuestas
   * @param bookkeeping auditoría, idempotencia y su mapper Jackson
   * @param timeouts timeouts de modelo y de embedding */
  public RagChatService(
      ModelInvocationService modelsParam,
      RagRetrieval retrieval,
      TutorInteractionService.ConversationStore conversationStore,
      RagQueryGuardrail guardrailParam,
      Bookkeeping bookkeeping,
      Timeouts timeouts) {
    this(modelsParam, retrieval, conversationStore, guardrailParam, bookkeeping, timeouts,
        new RagMetrics());
  }

  /** @param modelsParam invocación al modelo tutor
   * @param retrieval embeddings, vector store y documentos para RAG
   * @param conversationStore repositorios de conversaciones y mensajes
   * @param guardrailParam guardarraíles y caché de respuestas
   * @param bookkeeping auditoría, idempotencia y su mapper Jackson
   * @param timeouts timeouts de modelo y de embedding
   * @param metricsParam abstenciones por motivo */
  @org.springframework.beans.factory.annotation.Autowired
  public RagChatService(
      ModelInvocationService modelsParam,
      RagRetrieval retrieval,
      TutorInteractionService.ConversationStore conversationStore,
      RagQueryGuardrail guardrailParam,
      Bookkeeping bookkeeping,
      Timeouts timeouts,
      RagMetrics metricsParam) {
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
    this.metrics = metricsParam;
    this.modelTimeout = Duration.ofMillis(timeouts.modelTimeoutMs());
    this.embeddingTimeout = Duration.ofMillis(timeouts.embeddingTimeoutMs());
    this.systemPromptTemplate = readPrompt("system-v2.txt");
    this.userPromptTemplate = readPrompt("user-v2.txt");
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
    String hash = hash(request);
    var replay = idempotency.replay(OPERATION, actor, idempotencyKey, hash);
    if (replay.isPresent()) {
      return parse(replay.get());
    }

    Response response = doRespond(request, actor);
    idempotency.complete(
        OPERATION, actor, idempotencyKey, UUID.randomUUID(), mapper.valueToTree(response));
    return response;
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
    List<DocumentChunk> retrieved =
        supportPolicies.excludeSuspectChunks()
            ? vectorStore.searchTopK(
                request.courseCohortId(), authorizedDocIds, queryEmbedding.vector(), policy.topK(),
                true)
            : vectorStore.searchTopK(
                request.courseCohortId(), authorizedDocIds, queryEmbedding.vector(), policy.topK());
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
                        truncate(chunk.contentText(), CITATION_SNIPPET_LENGTH)))
            .collect(Collectors.toList());

    Conversation conversation = resolveConversation(request, authorizedDocIds);
    List<Message> historicoReciente = recentHistory(conversation.id());
    messages.save(Message.de(conversation.id(), Message.ROL_ALUMNO, request.pregunta()));

    String systemPrompt =
        systemPromptTemplate.replace("{totalFuentes}", String.valueOf(authorizedDocIds.size()));
    String userPrompt = buildUserPrompt(contextChunks, historicoReciente, request.pregunta());

    String respuestaTexto;
    String estado;
    try {
      var result = models.invoke(ModelFunction.TUTOR, systemPrompt, userPrompt, modelTimeout);
      var invalid = CitationCheck.invalidCitations(result.text(), contextChunks);
      if (PromptLeakCheck.leaks(result.text(), systemPrompt)) {
        LOG.warn(
            "Respuesta RAG descartada por reproducir el prompt de sistema [courseCohortId={},"
                + " traceparent={}, requestId={}]",
            request.courseCohortId(),
            actor.traceparent(),
            actor.requestId());
        respuestaTexto = InputGuard.SAFE_REDIRECT;
        estado = ESTADO_FUGA_DE_PROMPT;
      } else if (invalid.isEmpty()) {
        respuestaTexto = result.text();
        estado = "OK";
      } else {
        LOG.warn(
            "Respuesta RAG descartada por cita inválida [courseCohortId={}, citas={},"
                + " traceparent={}, requestId={}]",
            request.courseCohortId(),
            invalid,
            actor.traceparent(),
            actor.requestId());
        respuestaTexto = MENSAJE_CITA_INVALIDA;
        estado = ESTADO_CITA_INVALIDA;
        metrics.recordAbstention(RagMetrics.AbstentionReason.INVALID_CITATION);
      }
    } catch (ModelTimeoutException | InvalidModelResponseException exception) {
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

  private Response sinFuente(Request request, CallerIdentity actor) {
    abstained(RagMetrics.AbstentionReason.NO_SOURCE, request, actor);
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
    if ("OK".equals(estado)) {
      return String.format("Respuesta generada a partir de %d fuente(s) seleccionada(s).", fuentes);
    }
    return ESTADO_CITA_INVALIDA.equals(estado)
        ? "La respuesta citaba fuentes o páginas que no estaban entre los fragmentos recuperados."
        : null;
  }

  /** Abstención por respaldo insuficiente (LLM-EP09-H04): mismo patrón que
   * {@link #sinFuente}, sin llamar al modelo ni tocar la conversación, y sin
   * cachear (la política puede cambiar sin redeploy). */
  private Response sinRespaldo(
      Request request, CallerIdentity actor, SupportAssessment.InsufficientSupport insufficient) {
    abstained(RagMetrics.AbstentionReason.INSUFFICIENT_SUPPORT, request, actor);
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

  /** Cuenta la abstención y la deja en el log con la cohorte (que no va como
   * etiqueta de la métrica) y la correlación de la consulta. */
  private void abstained(
      RagMetrics.AbstentionReason reason, Request request, CallerIdentity actor) {
    metrics.recordAbstention(reason);
    LOG.info(
        "Abstención del chat RAG [motivo={}, courseCohortId={}, traceparent={}, requestId={}]",
        reason,
        request.courseCohortId(),
        actor.traceparent(),
        actor.requestId());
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

  private String buildUserPrompt(
      List<DocumentChunk> chunks, List<Message> historico, String pregunta) {
    StringBuilder contexto = new StringBuilder();
    for (DocumentChunk chunk : chunks) {
      String docLabel =
          chunk.documentName() != null ? untrusted(chunk.documentName()).replace("\"", "'")
              : "Documento";
      contexto.append(
          String.format(
              "<material_no_confiable>%n[Fuente: \"%s\" | Página %d]%n%s%n</material_no_confiable>%n%n",
              docLabel, chunk.pageNumber(), untrusted(chunk.contentText())));
    }
    StringBuilder hist = new StringBuilder();
    for (Message m : historico) {
      hist.append(String.format("%s: %s%n", m.rol(), m.contenido()));
    }
    String template =
        userPromptTemplate.isBlank()
            ? "<contexto_fuentes>\n"
                + "{contexto}\n"
                + "</contexto_fuentes>\n"
                + "<historial_reciente>\n"
                + "{historico}\n"
                + "</historial_reciente>\n"
                + "<pregunta_estudiante>\n"
                + "{pregunta}\n"
                + "</pregunta_estudiante>"
            : userPromptTemplate;
    return template
        .replace("{contexto}", contexto.toString().trim())
        .replace("{historico}", hist.toString().trim())
        .replace("{pregunta}", pregunta.trim());
  }

  /** Neutraliza los delimitadores del prompt dentro de texto no confiable
   * (material del curso): un fragmento no puede cerrar su bloque ni abrir otro.
   * @param text texto del material, puede ser {@code null}
   * @return el texto sin etiquetas del prompt */
  static String untrusted(String text) {
    return text == null ? "" : PROMPT_TAGS.matcher(text).replaceAll("[etiqueta removida]");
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

  /** @param documentId id del documento fuente
   * @param documentName nombre del documento fuente
   * @param pageNumber página del documento donde está el fragmento citado
   * @param chunkIndex índice del fragmento dentro del documento
   * @param score score de similitud del fragmento con la pregunta
   * @param textoExtracto extracto truncado del fragmento citado */
  public record SourceCitation(
      UUID documentId,
      String documentName,
      int pageNumber,
      int chunkIndex,
      double score,
      String textoExtracto) { }
}
