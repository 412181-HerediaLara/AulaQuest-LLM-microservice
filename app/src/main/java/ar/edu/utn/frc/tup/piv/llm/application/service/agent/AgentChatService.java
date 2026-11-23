package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayTargetRevision;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.MultidomainBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookRuntime;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSelection;
import ar.edu.utn.frc.tup.piv.llm.configuration.MultidomainBudgetSettings.Flow;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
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

// Gasta la cuota diaria propia del chat y,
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
  /** Segundos de margen de la toma de una pregunta sobre el plazo del modelo. */
  private static final long TURN_LEASE_MARGIN = 30;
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
  /** Reglas que aplican solo cuando responde como el cuaderno del alumno. */
  private final NotebookTurn notebookTurn;

  /** @param allowance interacciones por curso, alumno y período
   * @param budget cobro de créditos del alumno, si el curso lo activa
   * @param guardrail validación de la pregunta antes del RAG, o {@code null}
   * @param metrics métricas de las citas
   * @param clock reloj de los mensajes
   * @param policy política de admisión */
  public record Limits(AgentChatAllowance allowance, MultidomainBudgetGate budget, RagQueryGuardrail guardrail,
      AgentMentionMetrics metrics, Clock clock, AgentChatPolicy policy) { }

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
    this.notebookTurn = new NotebookTurn(notebookParam, chatsParam, limitsParam.metrics());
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

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @return interacciones que puede hacer por período en el curso */
  public int dailyQuota(UUID courseCohortId, UUID learnerId) {
    return limits.allowance().usage(courseCohortId, learnerId).limit();
  }

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @return interacciones que le quedan en el período */
  public int remainingQuestions(UUID courseCohortId, UUID learnerId) {
    return limits.allowance().usage(courseCohortId, learnerId).remaining();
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
    var tracking = notebook && requestKey != null ? notebookTurn.begin(courseCohortId, student, key) : null;
    inputGuard.check(text, learner.toString(), notebook);
    // Con la key del alumno no cobra créditos y cuenta contra el techo
    // antiabuso, porque embedding y moderación siguen siendo de la plataforma.
    var studentKey = notebook ? notebookTurn.studentKey(courseCohortId, student) : null;
    Lane lane = studentKey == null ? Lane.COURSE : Lane.STUDENT_KEY;
    limits.allowance().ensureAvailable(courseCohortId, learner, lane);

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
    var attribution = new AiCallAttribution(AiCallDomain.AGENT, courseCohortId, learner, null,
        notebook && studentKey == null && limits.policy().usesCosmeticCredits());
    var chosen = new Chosen(selection, finalOwnSources, notebook, ask.conversationId(), tracking, studentKey);
    Reply reply = invokeTurn(courseCohortId, student, new Charge(attribution, key, text), chosen);
    // Cancelar y terminar compiten por el mismo registro: si ganó cancelar, la
    // respuesta se descarta y la pregunta vuelve a la cuota.
    if (!notebookTurn.complete(tracking)) {
      limits.allowance().release(reply.charge());
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_TURN_CANCELLED, "La pregunta se canceló");
    }
    var answer = new AgentChatPort.Answer(reply.text(), reply.kind(), reply.citations(), OffsetDateTime.now(clock));
    var saved = AgentChatHistory.save(chats, new AgentChatHistory.Owner(courseCohortId, learner), ask.conversationId(),
        new AgentChatPort.NewTurn(key, text, askedAt, answer, student.requestId(), student.traceparent()));
    // El plan queda atado a esta versión del resumen (SDD 22, F13).
    notebookTurn.savePlan(courseCohortId, learner, saved.reply().id(), reply.plan());
    return saved;
  }

  /** @param selection fuentes del curso elegidas
   * @param ownSources fuentes propias elegidas
   * @param notebook si responde como el cuaderno del alumno
   * @param conversationId conversación; {@code null}, la de por defecto
   * @param tracking pregunta que el alumno puede cancelar, o {@code null}
   * @param studentKey key del alumno con la que responde, o {@code null} */
  private record Chosen(AgentChatSources.Selection selection, Set<UUID> ownSources, boolean notebook,
      UUID conversationId, NotebookTurn.Tracking tracking, StudentKeyUse studentKey) { }

  /** @param attribution a quién se imputa la llamada
   * @param key clave del turno
   * @param text pregunta del alumno */
  private record Charge(AiCallAttribution attribution, UUID key, String text) { }

  private Reply invokeTurn(UUID courseCohortId, CallerIdentity student, Charge charge, Chosen chosen) {
    if (chosen.studentKey() == null && !charge.attribution().notebookCreditUsage()) {
      return charged(courseCohortId, student, charge, chosen);
    }
    // Sin reserva monetaria, la toma del turno evita repetir la llamada en paralelo.
    Duration lease = modelTimeout.multipliedBy(MODEL_CALLS_PER_TURN).plusSeconds(TURN_LEASE_MARGIN);
    // Con la key del alumno, las llamadas auxiliares salen por la plataforma pero
    // no cuentan como consumo del curso (student_key_turn en ai_call_log).
    var attribution = charge.attribution().withStudentKeyTurn(chosen.studentKey() != null);
    return notebookTurn.exclusive(chosen.tracking(), lease, () -> AiCallScope.with(attribution,
        () -> chosen.studentKey() == null ? answer(courseCohortId, student, charge.text(), chosen)
            : AiCallScope.withSystemKeyOnly(() -> answer(courseCohortId, student, charge.text(), chosen))));
  }

  // Con la key del curso en modo ledger: cobra si el curso lo activa.
  private Reply charged(UUID courseCohortId, CallerIdentity student, Charge charge, Chosen chosen) {
    var attribution = charge.attribution();
    UUID learner = student.delegatedUserId();
    boolean personal = AiCallScope.with(attribution, () -> limits.policy().personalFirst(courseCohortId));
    return limits.budget().invoke(Flow.AGENT_CHAT,
        LogicalInvocationRequest.agentChat(student, attribution, charge.key(),
            fingerprint(courseCohortId, learner, charge.key(), charge.text())),
        new MultidomainBudgetGate.Plan(modelTimeout.multipliedBy(MODEL_CALLS_PER_TURN),
            NotebookTurn.stages(personal, chosen.notebook())),
        () -> AiCallScope.with(attribution, () -> answer(courseCohortId, student, charge.text(), chosen)));
  }

  // Con la key del alumno la interacción se gasta antes de buscar y clasificar:
  // embedding y clasificador son de la plataforma y un turno cortado también
  // cuenta contra el techo diario. Con la key del curso, un turno cortado no
  // gasta pregunta.
  private Reply answer(UUID courseCohortId, CallerIdentity student, String text, Chosen chosen) {
    boolean ownKey = chosen.studentKey() != null;
    Slot early = ownKey ? limits.allowance().consume(courseCohortId, student.delegatedUserId(), Lane.STUDENT_KEY)
        : null;
    return TurnCharge.releasingOnFailure(limits.allowance(), early, () -> {
      Reply reply = respond(courseCohortId, student, text, chosen, ownKey);
      return ownKey ? reply.charged(early) : reply;
    });
  }

  private Reply respond(UUID courseCohortId, CallerIdentity student, String text, Chosen chosen,
      boolean charged) {
    AgentChatSources.Selection selection = chosen.selection();
    boolean notebook = chosen.notebook();
    List<DocumentChunk> evidence = List.of();
    List<DocumentChunk> nearby = List.of();
    var found = notebook ? notebookTurn.retrieve(courseCohortId, student, text,
        new NotebookTurn.Sources(selection.documents(), chosen.ownSources(), selection.scope().documents()),
        chosen.conversationId())
        : Optional.<NotebookTurn.Found>empty();
    if (found.isPresent()) {
      evidence = found.get().evidence();
      nearby = found.get().nearby();
    } else if (!selection.documents().isEmpty()) {
      var context = ragContext.contextFor(courseCohortId, text, selection.documents());
      if (context.support() instanceof SupportAssessment.Supported supported) {
        evidence = supported.evidence();
      } else {
        nearby = context.nearby();
      }
    }
    notebookTurn.checkpoint(chosen.tracking());
    var cut = notebook ? notebookTurn.cut(text, modelTimeout, !evidence.isEmpty() || !nearby.isEmpty())
        : Optional.<String>empty();
    if (cut.isPresent()) {
      return new Reply(cut.get(), AgentReply.Kind.OFF_TOPIC, List.of());
    }
    var retrieved = new Retrieved(evidence, nearby, notebook, found);
    if (charged) {
      return generateReply(courseCohortId, student, text, chosen, retrieved);
    }
    Slot charge = limits.allowance().consume(courseCohortId, student.delegatedUserId(), Lane.COURSE);
    return TurnCharge.releasingOnFailure(limits.allowance(), charge,
        () -> generateReply(courseCohortId, student, text, chosen, retrieved).charged(charge));
  }

  /** @param evidence fragmentos que respaldan la pregunta
   * @param nearby fragmentos cercanos cuando no hay respaldo
   * @param notebook si responde como el cuaderno del alumno
   * @param found lo que trajo la búsqueda del cuaderno, si respondió como tal */
  private record Retrieved(List<DocumentChunk> evidence, List<DocumentChunk> nearby, boolean notebook,
      Optional<NotebookTurn.Found> found) { }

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
    Optional<SummaryPlan> previousPlan = notebookTurn.previousPlan(notebook, courseCohortId, student,
        retrieved.found());
    var prompts = notebookTurn.prompts(notebook, courseCohortId, student, chosen.conversationId(),
        retrieved.found().flatMap(NotebookTurn.Found::previousSummary), previousPlan);
    var background = new MentionContext.Background(null, null, retrieved.found().map(NotebookTurn.Found::prior)
        .orElseGet(() -> priorMessages(courseCohortId, student, chosen.conversationId(), scope.documents())));
    String userPrompt = AgentPromptBuilder.chatUserPrompt(material, supported,
        new AgentPromptBuilder.ChatMaterial(scope.units(), scope.unitOfDocument(), selection.chosen(), notebook),
        new AgentPromptBuilder.ChatTurn(background, text, prompts.extras()));
    AgentConversation.Model model = (system, user) -> {
      // Cada llamada al modelo vuelve a mirar si el alumno canceló.
      notebookTurn.checkpoint(chosen.tracking());
      var prompt = new StudentKeyReplies.Prompt(system, user, modelTimeout);
      if (chosen.studentKey() == null || !chosen.notebook()) {
        return StudentKeyReplies.generate(models, prompt, student, chosen.studentKey());
      }
      // La key del alumno solo sale dentro de su cuaderno: el gateway lo exige.
      return GatewayTargetRevision.StudentNotebook.with(
          new GatewayTargetRevision.StudentNotebook(courseCohortId, student.delegatedUserId()),
          () -> StudentKeyReplies.generate(models, prompt, student, chosen.studentKey()));
    };
    // El bloque <plan> nunca se publica: se saca antes de leer la etiqueta.
    SummaryPlanReply.Split split = SummaryPlanReply.split(model.generate(prompts.system(), userPrompt));
    AgentReply.Parsed parsed = AgentReply.parse(split.text(), supported, !material.isEmpty());
    if (parsed.text().isBlank()) {
      return new Reply(EMPTY_REPLY, AgentReply.Kind.SMALL_TALK, List.of());
    }
    AgentReply.Kind kind = NotebookSummaries.kind(parsed.kind(), notebook);
    String fitted = AgentConversation.fit(model, parsed.text(), notebookTurn.budget(kind, notebook));
    var publishable = notebookTurn.review(fitted, prompts.system(), notebook);
    if (publishable.isEmpty()) {
      return new Reply(NotebookReplyGuard.LEAK_REPLY, AgentReply.Kind.OFF_TOPIC, List.of());
    }
    String body = publishable.get();
    List<AgentChatPort.Citation> citations = kind.cites()
        ? AgentCitationBuilder.build(material, text, limits.metrics()).stream()
            .map(c -> new AgentChatPort.Citation(c.documentId(), c.documentName(), c.pageNumber(), c.excerpt(),
                ownSourcesSet != null && ownSourcesSet.contains(c.documentId()) ? "own" : "course"))
            .toList()
        : List.of();
    LOG.info("Chat del agente respondido como {} en la cohorte '{}'.", kind, courseCohortId);
    SummaryPlan plan = notebookTurn.planOf(notebook, kind, split.plan(), body, previousPlan);
    return new Reply(AgentReply.publishable(kind, body, notebook), kind, citations, null, plan);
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

  private Set<UUID> readyOwnSources(UUID courseCohortId, CallerIdentity student) {
    return notebookTurn.readySources(courseCohortId, student);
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
   * @param citations fuentes del material
   * @param charge interacción que gastó, o {@code null} si no gastó
   * @param plan plan de un resumen del cuaderno, o {@code null} */
  private record Reply(String text, AgentReply.Kind source, List<AgentChatPort.Citation> citations,
      Slot charge, SummaryPlan plan) {
    /** Una respuesta que no gastó cuota.
     * @param textParam lo que se muestra
     * @param sourceParam de dónde sale
     * @param citationsParam fuentes del material */
    Reply(String textParam, AgentReply.Kind sourceParam, List<AgentChatPort.Citation> citationsParam) {
      this(textParam, sourceParam, citationsParam, null, null);
    }

    /** @param slot interacción que gastó
     * @return la misma respuesta, con la interacción que gastó */
    Reply charged(Slot slot) {
      return new Reply(text, source, citations, slot, plan);
    }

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
