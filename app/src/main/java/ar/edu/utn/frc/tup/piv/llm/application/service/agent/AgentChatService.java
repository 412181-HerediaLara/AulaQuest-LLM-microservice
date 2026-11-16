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
import ar.edu.utn.frc.tup.piv.llm.configuration.MultidomainBudgetSettings.Flow;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
  private final InputGuard inputGuard = new InputGuard();
  /** Función del agente: la propia si está configurada, si no la del tutor. */
  private final AgentModelSelection modelSelection;
  /** Búsqueda combinada para el cuaderno del alumno. */
  private final org.springframework.beans.factory.ObjectProvider<ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookRetrieval> notebookRetrieval;
  /** Fuentes propias del alumno. */
  private final org.springframework.beans.factory.ObjectProvider<ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService> ownSources;
  /** Política de respaldo para el cuaderno. */
  private final org.springframework.beans.factory.ObjectProvider<ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort> supportPolicies;

  /** @param quota cuota diaria por alumno
   * @param budget cobro de créditos del alumno, si el curso lo activa
   * @param guardrail validación de la pregunta antes del RAG, o {@code null}
   * @param metrics métricas de las citas
   * @param clock reloj de los mensajes
   * @param selection model selection */
  public record Limits(QuotaRegistry quota, MultidomainBudgetGate budget, RagQueryGuardrail guardrail,
      AgentMentionMetrics metrics, Clock clock, AgentModelSelection selection) { }

  /** @param sourcesParam material disponible del alumno y las fuentes que eligió
   * @param ragContextParam recuperación con la SupportPolicy
   * @param modelsParam invocación al modelo
   * @param chatsParam historial del chat
   * @param limitsParam cuota, créditos, guardarraíles y reloj
   * @param modelTimeoutMs plazo de cada llamada al modelo
   * @param notebookRetrievalParam búsqueda combinada del cuaderno
   * @param ownSourcesParam fuentes propias del alumno
   * @param supportPoliciesParam política de respaldo */
  @Autowired
  public AgentChatService(AgentChatSources sourcesParam, TutorRagContextPort ragContextParam,
      ModelInvocationService modelsParam, AgentChatPort chatsParam, Limits limitsParam,
      @Value("${llm.agent.chat.invocation-timeout-ms:20000}") long modelTimeoutMs,
      org.springframework.beans.factory.ObjectProvider<ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookRetrieval> notebookRetrievalParam,
      org.springframework.beans.factory.ObjectProvider<ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService> ownSourcesParam,
      org.springframework.beans.factory.ObjectProvider<ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort> supportPoliciesParam) {
    this.materials = sourcesParam;
    this.ragContext = ragContextParam;
    this.models = modelsParam;
    this.chats = chatsParam;
    this.limits = limitsParam;
    this.modelTimeout = Duration.ofMillis(modelTimeoutMs);
    this.clock = limitsParam.clock();
    this.modelSelection = limitsParam.selection() != null ? limitsParam.selection() : course -> ModelFunction.TUTOR;
    this.notebookRetrieval = notebookRetrievalParam;
    this.ownSources = ownSourcesParam;
    this.supportPolicies = supportPoliciesParam;
  }

  /** Constructor sin dependencias del cuaderno para tests y compatibilidad.
   * @param sourcesParam material disponible
   * @param ragContextParam contexto RAG
   * @param modelsParam modelos
   * @param chatsParam historial
   * @param limitsParam límites
   * @param modelTimeoutMs plazo */
  public AgentChatService(AgentChatSources sourcesParam, TutorRagContextPort ragContextParam,
      ModelInvocationService modelsParam, AgentChatPort chatsParam, Limits limitsParam,
      long modelTimeoutMs) {
    this(sourcesParam, ragContextParam, modelsParam, chatsParam, limitsParam, modelTimeoutMs,
        null, null, null);
  }

  /** @param courseCohortId cohorte
   * @param student alumno
   * @return los últimos mensajes del alumno con el agente en ese curso */
  public List<AgentChatPort.Message> history(UUID courseCohortId, CallerIdentity student) {
    var scope = materials.scope(courseCohortId, student);
    java.util.Set<UUID> visibleDocs = new java.util.HashSet<>(scope.documents());
    if (ownSources != null && ownSources.getIfAvailable() != null) {
      visibleDocs.addAll(ownSources.getIfAvailable().readySourceIds(courseCohortId, student));
    }
    return visible(chats.recent(courseCohortId, student.delegatedUserId(), HISTORY_LIMIT), visibleDocs);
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
   * @param notebook responder como el cuaderno: estricto con las fuentes */
  public record Ask(String text, List<UUID> documentIds, List<UUID> ownSourceIds, boolean notebook) {
    /** Constructor de compatibilidad sin fuentes propias.
     * @param textParam texto
     * @param documentIdsParam fuentes elegidas
     * @param notebookParam modo cuaderno */
    public Ask(String textParam, List<UUID> documentIdsParam, boolean notebookParam) {
      this(textParam, documentIdsParam, List.of(), notebookParam);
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
    guard(text, learner);
    limits.quota().ensureAvailable(QuotaRegistry.FUNCTION_AGENT_CHAT, learner.toString());

    Set<UUID> chosenOwnSources = Set.of();
    AgentChatSources.Selection selection;
    if (notebook) {
      Set<UUID> readyOwn = ownSources != null && ownSources.getIfAvailable() != null
          ? ownSources.getIfAvailable().readySourceIds(courseCohortId, student) : Set.of();
      if (!ownSourceIds.isEmpty()) {
        chosenOwnSources = readyOwn.stream().filter(ownSourceIds::contains).collect(Collectors.toSet());
      } else if (documentIds == null) {
        chosenOwnSources = readyOwn;
      }

      var scope = materials.scope(courseCohortId, student);
      Set<UUID> chosenCourseDocs;
      List<String> chosenCourseNames;
      if (documentIds != null) {
        Set<UUID> wanted = Set.copyOf(documentIds);
        var chosenList = materials.list(courseCohortId, student).stream()
            .filter(source -> wanted.contains(source.id())).toList();
        chosenCourseDocs = chosenList.stream().map(AgentChatSources.Source::id).collect(Collectors.toSet());
        chosenCourseNames = chosenList.stream().map(AgentChatSources.Source::name).toList();
      } else if (ownSourceIds.isEmpty()) {
        chosenCourseDocs = scope.documents();
        chosenCourseNames = List.of();
      } else {
        chosenCourseDocs = Set.of();
        chosenCourseNames = List.of();
      }

      if (chosenCourseDocs.isEmpty() && chosenOwnSources.isEmpty()) {
        throw new CodedException(CatalogCodes.LLM_AGENT_CHAT_NO_SOURCES,
            "Elegí al menos una fuente del material para preguntarle al agente");
      }
      selection = new AgentChatSources.Selection(scope, chosenCourseDocs, chosenCourseNames);
    } else {
      selection = materials.select(courseCohortId, student, documentIds);
    }

    final Set<UUID> finalOwnSources = chosenOwnSources;
    var attribution = new AiCallAttribution(AiCallDomain.AGENT, courseCohortId, learner);
    Reply reply = limits.budget().invoke(Flow.AGENT_CHAT,
        LogicalInvocationRequest.agentChat(student, attribution, key, fingerprint(courseCohortId, learner, key, text)),
        new MultidomainBudgetGate.Plan(modelTimeout.multipliedBy(MODEL_CALLS_PER_TURN),
            List.of(ModelFunction.EMBEDDING, ModelFunction.TUTOR)),
        () -> AiCallScope.with(attribution, () -> answer(courseCohortId, student, text, selection, finalOwnSources, notebook)));
    var answer = new AgentChatPort.Answer(reply.text(), reply.kind(), reply.citations(), OffsetDateTime.now(clock));
    return chats.save(courseCohortId, learner,
        new AgentChatPort.NewTurn(key, text, askedAt, answer, student.requestId(), student.traceparent()));
  }

  private void guard(String text, UUID learner) {
    if (inputGuard.isJailbreak(text)) {
      LOG.warn("Intento de manipulación en el chat del agente: se corta antes del RAG.");
      throw new CodedException(CatalogCodes.LLM_AGENT_GUARDRAIL_BLOCKED, "Intento de manipulación bloqueado");
    }
    if (limits.guardrail() != null) {
      var result = limits.guardrail().validate(text, learner.toString());
      if (!result.valid()) {
        throw new CodedException(CatalogCodes.LLM_AGENT_GUARDRAIL_BLOCKED, result.userMessage());
      }
    }
  }

  private Reply answer(UUID courseCohortId, CallerIdentity student, String text,
      AgentChatSources.Selection selection, Set<UUID> ownSourcesSet, boolean notebook) {
    List<DocumentChunk> evidence = List.of();
    List<DocumentChunk> nearby = List.of();
    if (notebook && notebookRetrieval != null && notebookRetrieval.getIfAvailable() != null) {
      var policy = supportPolicies != null && supportPolicies.getIfAvailable() != null
          ? supportPolicies.getIfAvailable().current() : new SupportPolicy(0.65, 3, 0.70, 0.05, 1);
      var retrieved = notebookRetrieval.getIfAvailable().retrieve(
          courseCohortId, student, text, selection.documents(), ownSourcesSet, policy);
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
    String learnerId = student.delegatedUserId().toString();
    var chargedDay = limits.quota().consume(QuotaRegistry.FUNCTION_AGENT_CHAT, learnerId);
    try {
      return generateReply(courseCohortId, student, text, selection, ownSourcesSet, new Retrieved(evidence, nearby, notebook));
    } catch (RuntimeException | Error failure) {
      limits.quota().release(QuotaRegistry.FUNCTION_AGENT_CHAT, learnerId, chargedDay);
      throw failure;
    }
  }

  /** @param evidence fragmentos que respaldan la pregunta
   * @param nearby fragmentos cercanos cuando no hay respaldo
   * @param notebook si responde como el cuaderno del alumno */
  private record Retrieved(List<DocumentChunk> evidence, List<DocumentChunk> nearby, boolean notebook) { }

  private Reply generateReply(UUID courseCohortId, CallerIdentity student, String text,
      AgentChatSources.Selection selection, Set<UUID> ownSourcesSet, Retrieved retrieved) {
    List<DocumentChunk> evidence = retrieved.evidence();
    List<DocumentChunk> nearby = retrieved.nearby();
    boolean notebook = retrieved.notebook();
    // El historial y las unidades salen de todo el material disponible: elegir
    // otras fuentes no esconde lo que ya se habló.
    StudentMaterialScope.Scope scope = selection.scope();
    boolean supported = !evidence.isEmpty();
    List<DocumentChunk> material = supported ? evidence : nearby.stream().limit(NEARBY_MAX).toList();
    var background = new MentionContext.Background(null, null, priorMessages(courseCohortId, student, scope.documents()));
    String userPrompt = AgentPromptBuilder.chatUserPrompt(material, supported,
        new AgentPromptBuilder.ChatMaterial(scope.units(), scope.unitOfDocument(), selection.chosen(), notebook),
        new AgentPromptBuilder.ChatTurn(background, text));
    AgentConversation.Model model = (system, user) -> generate(courseCohortId, student, system, user);
    AgentReply.Parsed parsed = AgentReply.parse(
        model.generate(notebook ? AgentPromptBuilder.NOTEBOOK_SYSTEM_PROMPT : AgentPromptBuilder.CHAT_SYSTEM_PROMPT,
            userPrompt), supported, !material.isEmpty());
    if (parsed.text().isBlank()) {
      return new Reply(EMPTY_REPLY, AgentReply.Kind.SMALL_TALK, List.of());
    }
    String body = AgentConversation.fit(model, parsed.text(),
        AgentReply.bodyBudget(parsed.kind(), AgentMentionLimits.CHAT_ANSWER_MAX_CHARS, notebook));
    List<AgentChatPort.Citation> citations = parsed.kind() == AgentReply.Kind.MATERIAL
        ? AgentCitationBuilder.build(material, text, limits.metrics()).stream()
            .map(c -> new AgentChatPort.Citation(c.documentId(), c.documentName(), c.pageNumber(), c.excerpt(),
                ownSourcesSet != null && ownSourcesSet.contains(c.documentId()) ? "own" : "course"))
            .toList()
        : List.of();
    LOG.info("Chat del agente respondido como {} en la cohorte '{}'.", parsed.kind(), courseCohortId);
    return new Reply(AgentReply.publishable(parsed.kind(), body, notebook), parsed.kind(), citations);
  }

  private List<MentionContext.PriorMessage> priorMessages(UUID courseCohortId, CallerIdentity student,
      Set<UUID> documents) {
    Set<UUID> visibleDocs = new java.util.HashSet<>(documents);
    if (ownSources != null && ownSources.getIfAvailable() != null) {
      visibleDocs.addAll(ownSources.getIfAvailable().readySourceIds(courseCohortId, student));
    }
    return visible(chats.recent(courseCohortId, student.delegatedUserId(), CONTEXT_MESSAGES), visibleDocs).stream()
        .map(message -> new MentionContext.PriorMessage(message.role(), message.content()))
        .toList();
  }

  private List<AgentChatPort.Message> visible(List<AgentChatPort.Message> messages, Set<UUID> documents) {
    Set<UUID> hidden = messages.stream()
        .filter(message -> message.citations().stream().anyMatch(citation -> !documents.contains(citation.documentId())))
        .map(AgentChatPort.Message::requestKey).collect(Collectors.toSet());
    return messages.stream().filter(message -> !hidden.contains(message.requestKey())).toList();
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
      };
    }
  }
}
