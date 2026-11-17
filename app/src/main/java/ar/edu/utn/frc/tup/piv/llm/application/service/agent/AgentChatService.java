package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.MultidomainBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookRuntime;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSelection;
import ar.edu.utn.frc.tup.piv.llm.configuration.MultidomainBudgetSettings.Flow;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

// Va siempre con la key del sistema, gasta la cuota diaria propia del chat y,
// si el curso cobra créditos, se cobra al alumno como el resto de la
// asistencia.
/** Chat 1 a 1 del agente del curso con cada alumno: cada pregunta busca solo
 * en el material que el alumno tiene disponible ({@link StudentMaterialScope})
 * y, si eligió fuentes ({@link AgentChatSources}), solo en esas; responde con
 * la conversación del agente (etiquetas, citas y aviso) y queda en el
 * historial del alumno. Es privado: no pasa por la moderación de lo que se
 * publica en el curso. */
@Service
public class AgentChatService {
  /** Mensajes que devuelve el historial. */
  static final int HISTORY_LIMIT = 50;
  /** Mensajes previos que lee el modelo. */
  static final int CONTEXT_MESSAGES = 6;
  /** Fragmentos cercanos que lee el modelo cuando no hay respaldo. */
  private static final int NEARBY_MAX = 3;
  /** Llamadas al modelo que puede hacer un turno: responder y condensar. */
  private static final int MODEL_CALLS_PER_TURN = 3;
  /** Etapas del chat: buscar y responder. */
  private static final List<ModelFunction> CHAT_STAGES = List.of(ModelFunction.EMBEDDING, ModelFunction.TUTOR);
  /** Etapas del cuaderno: además, clasificar la intención (capa 4). */
  private static final List<ModelFunction> NOTEBOOK_STAGES =
      List.of(ModelFunction.EMBEDDING, ModelFunction.MODERATOR, ModelFunction.TUTOR);
  /** Respuesta cuando el modelo no devolvió texto. */
  static final String EMPTY_REPLY =
      "No pude armar una respuesta ahora. ¿Me lo preguntás de otra forma?";
  /** Registro de diagnóstico; nunca incluye el texto del alumno. */
  private static final Logger LOG = LoggerFactory.getLogger(AgentChatService.class);

  /** Material disponible del alumno y las fuentes que eligió. */
  private final AgentChatSources materials;
  /** Recuperación con la SupportPolicy compartida. */
  private final TutorRagContextPort ragContext;
  /** Invocación al modelo, siempre por el AI Gateway. */
  private final ModelInvocationService models;
  /** Historial del chat. */
  private final AgentChatPort chats;
  /** Cuota, créditos, guardarraíles y moderación. */
  private final Limits limits;
  /** Plazo de cada llamada al modelo. */
  private final Duration modelTimeout;
  /** Reloj de los mensajes. */
  private final Clock clock;
  /** Detecta intentos de manipulación antes de gastar cuota. */
  private final AgentChatInputGuard inputGuard;
  /** Función del agente: la propia si está configurada, si no la del tutor. */
  private final AgentModelSelection modelSelection;
  /** Búsqueda combinada y fuentes propias del cuaderno, si está desplegado. */
  private final ObjectProvider<NotebookRuntime> notebookProvider;
  /** Guardarraíl de salida del cuaderno. */
  private final NotebookReplyGuard replyGuard;
  /** Capa 4 del cuaderno: intención del mensaje. */
  private final NotebookIntentGate intentGate;

  /** @param quota cuota diaria por alumno
   * @param budget cobro de créditos del alumno, si el curso lo activa
   * @param guardrail validación de la pregunta antes del RAG, o {@code null}
   * @param metrics métricas de las citas
   * @param clock reloj de los mensajes
   * @param selection model selection */
  public record Limits(QuotaRegistry quota, MultidomainBudgetGate budget, RagQueryGuardrail guardrail,
      AgentMentionMetrics metrics, Clock clock, AgentModelSelection selection) { }

  @Autowired
  AgentChatService(AgentChatSources sourcesParam, TutorRagContextPort ragContextParam,
      ModelInvocationService modelsParam, AgentChatPort chatsParam, Limits limitsParam,
      @Value("${llm.agent.chat.invocation-timeout-ms:20000}") long modelTimeoutMs,
      ObjectProvider<NotebookRuntime> notebookParam) {
    this.materials = sourcesParam;
    this.ragContext = ragContextParam;
    this.models = modelsParam;
    this.chats = chatsParam;
    this.limits = limitsParam;
    this.modelTimeout = Duration.ofMillis(modelTimeoutMs);
    this.clock = limitsParam.clock();
    this.modelSelection = limitsParam.selection() != null ? limitsParam.selection() : course -> ModelFunction.TUTOR;
    this.notebookProvider = notebookParam;
    this.replyGuard = new NotebookReplyGuard(limitsParam.metrics());
    this.intentGate = new NotebookIntentGate(limitsParam.metrics());
    this.inputGuard = new AgentChatInputGuard(limitsParam.guardrail(), limitsParam.metrics());
  }

  AgentChatService(AgentChatSources sourcesParam, TutorRagContextPort ragContextParam,
      ModelInvocationService modelsParam, AgentChatPort chatsParam, Limits limitsParam,
      long modelTimeoutMs) {
    this(sourcesParam, ragContextParam, modelsParam, chatsParam, limitsParam, modelTimeoutMs, null);
  }

  /** @param courseCohortId cohorte
   * @param student alumno
   * @param conversationId conversación; {@code null}, la de por defecto
   * @return los últimos mensajes del alumno en esa conversación */
  public List<AgentChatPort.Message> history(UUID courseCohortId, CallerIdentity student, UUID conversationId) {
    var scope = materials.scope(courseCohortId, student);
    var owner = new AgentChatHistory.Owner(courseCohortId, student.delegatedUserId());
    return AgentChatHistory.visible(AgentChatHistory.recent(chats, owner, conversationId, HISTORY_LIMIT),
        visibleDocuments(courseCohortId, student, scope.documents()));
  }


  /** @param courseCohortId cohorte
   * @param student alumno
   * @return las fuentes que el alumno puede elegir */
  public List<AgentChatSources.Source> sources(UUID courseCohortId, CallerIdentity student) {
    return materials.list(courseCohortId, student);
  }

  /** @param learnerId alumno
   * @return preguntas que puede hacer por día, con el cupo que tenga asignado */
  public int dailyQuota(UUID learnerId) {
    return limits.quota().getLimit(QuotaRegistry.FUNCTION_AGENT_CHAT, learnerId.toString());
  }

  /** @param learnerId alumno
   * @return preguntas que le quedan hoy */
  public int remainingQuestions(UUID learnerId) {
    return limits.quota().getRemaining(QuotaRegistry.FUNCTION_AGENT_CHAT, learnerId.toString());
  }

  // Un reintento con la misma clave devuelve el turno ya guardado, sin cuota
  // ni modelo. Sin fuentes elegidas busca en todo el material disponible.
  /** @param courseCohortId cohorte, ya autorizada para el alumno
   * @param student alumno autenticado
   * @param question texto del alumno
   * @param documentIds fuentes elegidas, o {@code null} para todas
   * @param requestKey Idempotency-Key, o {@code null} para un turno nuevo
   * @return la pregunta y la respuesta guardadas */
  public AgentChatPort.Turn ask(UUID courseCohortId, CallerIdentity student, String question,
      List<UUID> documentIds, UUID requestKey) {
    return ask(courseCohortId, student, new Ask(question, documentIds, false), requestKey);
  }

  /** Lo que el alumno pregunta y cómo se responde.
   * @param text texto del alumno
   * @param documentIds fuentes elegidas, o {@code null} para todas
   * @param ownSourceIds fuentes propias elegidas, o vacía para todas
   * @param notebook responder como el cuaderno: estricto con las fuentes
   * @param conversationId conversación; {@code null}, la de por defecto */
  public record Ask(String text, List<UUID> documentIds, List<UUID> ownSourceIds, boolean notebook,
      UUID conversationId) {
    /** Constructor de compatibilidad sin fuentes propias.
     * @param textParam texto
     * @param documentIdsParam fuentes elegidas
     * @param notebookParam modo cuaderno */
    public Ask(String textParam, List<UUID> documentIdsParam, boolean notebookParam) {
      this(textParam, documentIdsParam, List.of(), notebookParam, null);
    }
  }

  /** Misma cuota, cobro e historial que el chat.
   * @param courseCohortId cohorte, ya autorizada para el alumno
   * @param student alumno autenticado
   * @param ask pregunta, fuentes elegidas y modo
   * @param requestKey Idempotency-Key, o {@code null} para un turno nuevo
   * @return la pregunta y la respuesta guardadas */
  public AgentChatPort.Turn ask(UUID courseCohortId, CallerIdentity student, Ask ask, UUID requestKey) {
    String question = ask.text();
    List<UUID> documentIds = ask.documentIds();
    List<UUID> ownSourceIds = ask.ownSourceIds() != null ? ask.ownSourceIds() : List.of();
    boolean notebook = ask.notebook();
    UUID learner = student.delegatedUserId();
    UUID key = requestKey != null ? requestKey : UUID.randomUUID();
    String text = question.strip();
    var stored = chats.turn(courseCohortId, learner, key);
    if (stored.isPresent()) {
      if (!stored.get().question().content().equals(text)) {
        throw new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED, "Clave de idempotencia reutilizada");
      }
      return stored.get();
    }
    OffsetDateTime askedAt = OffsetDateTime.now(clock);
    inputGuard.check(text, learner.toString(), notebook);
    limits.quota().ensureAvailable(QuotaRegistry.FUNCTION_AGENT_CHAT, learner.toString());

    Set<UUID> chosenOwnSources = Set.of();
    AgentChatSources.Selection selection;
    if (notebook) {
      var chosen = NotebookSelection.choose(materials, new NotebookSelection.Request(
          courseCohortId, student, readyOwnSources(courseCohortId, student), documentIds,
          ownSourceIds));
      chosenOwnSources = chosen.ownSources();
      selection = chosen.selection();
    } else {
      selection = materials.select(courseCohortId, student, documentIds);
    }

    final Set<UUID> finalOwnSources = chosenOwnSources;
    var attribution = new AiCallAttribution(AiCallDomain.AGENT, courseCohortId, learner);
    Reply reply = limits.budget().invoke(Flow.AGENT_CHAT,
        LogicalInvocationRequest.agentChat(student, attribution, key, fingerprint(courseCohortId, learner, key, text)),
        new MultidomainBudgetGate.Plan(modelTimeout.multipliedBy(MODEL_CALLS_PER_TURN),
            notebook ? NOTEBOOK_STAGES : CHAT_STAGES),
        () -> AiCallScope.with(attribution, () -> answer(courseCohortId, student, text,
            new Chosen(selection, finalOwnSources, notebook, ask.conversationId()))));
    var answer = new AgentChatPort.Answer(reply.text(), reply.kind(), reply.citations(), OffsetDateTime.now(clock));
    return AgentChatHistory.save(chats, new AgentChatHistory.Owner(courseCohortId, learner), ask.conversationId(),
        new AgentChatPort.NewTurn(key, text, askedAt, answer, student.requestId(), student.traceparent()));
  }

  /** @param selection fuentes del curso elegidas
   * @param ownSources fuentes propias elegidas
   * @param notebook si responde como el cuaderno del alumno
   * @param conversationId conversación; {@code null}, la de por defecto */
  private record Chosen(AgentChatSources.Selection selection, Set<UUID> ownSources, boolean notebook,
      UUID conversationId) { }

  private Reply answer(UUID courseCohortId, CallerIdentity student, String text, Chosen chosen) {
    AgentChatSources.Selection selection = chosen.selection();
    Set<UUID> ownSourcesSet = chosen.ownSources();
    boolean notebook = chosen.notebook();
    List<DocumentChunk> evidence = List.of();
    List<DocumentChunk> nearby = List.of();
    NotebookRuntime runtime = notebookRuntime();
    Optional<String> previousSummary = Optional.empty();
    if (notebook && runtime != null) {
      previousSummary = NotebookSummaries.previous(AgentChatHistory.recent(chats,
          new AgentChatHistory.Owner(courseCohortId, student.delegatedUserId()), chosen.conversationId(),
          CONTEXT_MESSAGES));
      var retrieved = runtime.retrieve(courseCohortId, student, NotebookSummaries.searchText(previousSummary, text),
          selection.documents(), ownSourcesSet);
      evidence = retrieved.evidence();
      nearby = retrieved.nearby();
    } else if (!selection.documents().isEmpty()) {
      var context = ragContext.contextFor(courseCohortId, text, selection.documents());
      if (context.support() instanceof SupportAssessment.Supported supported) {
        evidence = supported.evidence();
      } else {
        nearby = context.nearby();
      }
    }
    // Capa 4: un mensaje cortado no gasta pregunta, como los demás
    // guardarraíles.
    var cut = notebook ? intentGate.cut(runtime, text, modelTimeout, !evidence.isEmpty() || !nearby.isEmpty())
        : Optional.<String>empty();
    if (cut.isPresent()) {
      return new Reply(cut.get(), AgentReply.Kind.OFF_TOPIC, List.of());
    }
    String learnerId = student.delegatedUserId().toString();
    var chargedDay = limits.quota().consume(QuotaRegistry.FUNCTION_AGENT_CHAT, learnerId);
    try {
      return generateReply(courseCohortId, student, text, chosen,
          new Retrieved(evidence, nearby, notebook, NotebookSummaries.block(previousSummary)));
    } catch (RuntimeException | Error failure) {
      limits.quota().release(QuotaRegistry.FUNCTION_AGENT_CHAT, learnerId, chargedDay);
      throw failure;
    }
  }

  /** @param evidence fragmentos que respaldan la pregunta
   * @param nearby fragmentos cercanos cuando no hay respaldo
   * @param notebook si responde como el cuaderno del alumno
   * @param previousSummary bloque con el último resumen, o vacío */
  private record Retrieved(List<DocumentChunk> evidence, List<DocumentChunk> nearby, boolean notebook,
      String previousSummary) { }

  private Reply generateReply(UUID courseCohortId, CallerIdentity student, String text, Chosen chosen,
      Retrieved retrieved) {
    AgentChatSources.Selection selection = chosen.selection();
    Set<UUID> ownSourcesSet = chosen.ownSources();
    List<DocumentChunk> evidence = retrieved.evidence();
    List<DocumentChunk> nearby = retrieved.nearby();
    boolean notebook = retrieved.notebook();
    // El historial y las unidades salen de todo el material disponible: elegir
    // otras fuentes no esconde lo que ya se habló.
    StudentMaterialScope.Scope scope = selection.scope();
    boolean supported = !evidence.isEmpty();
    List<DocumentChunk> material = supported ? evidence : nearby.stream().limit(NEARBY_MAX).toList();
    TutorProfile profile = notebook
        ? NotebookRuntime.tutorProfileOf(notebookRuntime(), courseCohortId, student, chosen.conversationId())
        : TutorProfile.SYSTEM;
    var background = new MentionContext.Background(null, null,
        priorMessages(courseCohortId, student, chosen.conversationId(), scope.documents()));
    String userPrompt = AgentPromptBuilder.chatUserPrompt(material, supported,
        new AgentPromptBuilder.ChatMaterial(scope.units(), scope.unitOfDocument(), selection.chosen(), notebook),
        new AgentPromptBuilder.ChatTurn(background, text,
            TutorPersonality.preferences(profile) + retrieved.previousSummary()));
    String systemPrompt = notebook ? AgentPromptBuilder.notebookSystemPrompt(profile)
        : AgentPromptBuilder.CHAT_SYSTEM_PROMPT;
    AgentConversation.Model model = (system, user) -> generate(courseCohortId, student, system, user);
    AgentReply.Parsed parsed = AgentReply.parse(model.generate(systemPrompt, userPrompt), supported,
        !material.isEmpty());
    if (parsed.text().isBlank()) {
      return new Reply(EMPTY_REPLY, AgentReply.Kind.SMALL_TALK, List.of());
    }
    AgentReply.Kind kind = NotebookSummaries.kind(parsed.kind(), notebook);
    String body = AgentConversation.fit(model, parsed.text(),
        NotebookSummaries.budget(kind, notebook, notebookRuntime()));
    if (notebook) {
      var publishable = replyGuard.review(body, systemPrompt);
      if (publishable.isEmpty()) {
        return new Reply(NotebookReplyGuard.LEAK_REPLY, AgentReply.Kind.OFF_TOPIC, List.of());
      }
      body = publishable.get();
    }
    List<AgentChatPort.Citation> citations = kind.cites()
        ? AgentCitationBuilder.build(material, text, limits.metrics()).stream()
            .map(c -> new AgentChatPort.Citation(c.documentId(), c.documentName(), c.pageNumber(), c.excerpt(),
                ownSourcesSet != null && ownSourcesSet.contains(c.documentId()) ? "own" : "course"))
            .toList()
        : List.of();
    LOG.info("Chat del agente respondido como {} en la cohorte '{}'.", kind, courseCohortId);
    return new Reply(AgentReply.publishable(kind, body, notebook), kind, citations);
  }

  private List<MentionContext.PriorMessage> priorMessages(UUID courseCohortId,
      CallerIdentity student, UUID conversationId, Set<UUID> documents) {
    var owner = new AgentChatHistory.Owner(courseCohortId, student.delegatedUserId());
    return AgentChatHistory.prior(AgentChatHistory.recent(chats, owner, conversationId, CONTEXT_MESSAGES),
        visibleDocuments(courseCohortId, student, documents));
  }

  private Set<UUID> visibleDocuments(UUID courseCohortId, CallerIdentity student,
      Set<UUID> documents) {
    Set<UUID> visible = new HashSet<>(documents);
    visible.addAll(readyOwnSources(courseCohortId, student));
    return visible;
  }

  private NotebookRuntime notebookRuntime() {
    return notebookProvider == null ? null : notebookProvider.getIfAvailable();
  }

  private Set<UUID> readyOwnSources(UUID courseCohortId, CallerIdentity student) {
    NotebookRuntime runtime = notebookRuntime();
    return runtime == null ? Set.of() : runtime.readySourceIds(courseCohortId, student);
  }

  private String generate(UUID courseCohortId, CallerIdentity student, String system, String user) {
    var result = models.invokeWithSystemKey(
        modelSelection.functionFor(courseCohortId), system, user, modelTimeout, student);
    return result != null && result.text() != null ? result.text() : "";
  }

  // La clave identifica el turno, no las fuentes: un reintento con la misma
  // clave devuelve el turno guardado aunque cambien las fuentes (chats.turn), y
  // la huella del gate sigue el mismo criterio para un reintento en vuelo.
  static String fingerprint(UUID courseCohortId, UUID learner, UUID key, String text) {
    var canonical = new StringBuilder();
    for (String value : List.of(courseCohortId.toString(), learner.toString(), key.toString(), text)) {
      canonical.append(value.length()).append(':').append(value);
    }
    try {
      return HexFormat.of().formatHex(
          MessageDigest.getInstance("SHA-256").digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 requerido por Java", impossible);
    }
  }

  /** @param text lo que se muestra
   * @param source de dónde sale
   * @param citations fuentes del material */
  private record Reply(String text, AgentReply.Kind source, List<AgentChatPort.Citation> citations) {
    /** @return el valor guardado de {@code reply_kind} */
    String kind() {
      return switch (source) {
        case MATERIAL -> "material";
        case COURSE_TOPIC -> "course_topic";
        case SMALL_TALK -> "small_talk";
        case OFF_TOPIC -> "off_topic";
        case SUMMARY -> "summary";
      };
    }
  }
}
