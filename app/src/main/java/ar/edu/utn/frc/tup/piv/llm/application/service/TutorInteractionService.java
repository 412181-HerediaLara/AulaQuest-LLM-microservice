package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayLogicalInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.IndividualBudgetInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorInteractionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorMetrics.Guardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorMetrics.Outcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderSessionScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistanceGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.HintStep;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Notices;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.OutputAntiLeakGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationOwnershipException;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Implementa `POST /api/llm/tutor/interactions`: idempotencia →
 * guardarraíl de entrada (jailbreak sin llamar al modelo) → cuota →
 * clasificador de intención (aviso fijo si no es legítimo) → prompt con
 * histórico reciente → modelo → guardarraíl de salida (oculta el código en
 * todos los niveles de `riskLevel`) → persiste ambos mensajes → auditoría. */
@Service
public class TutorInteractionService {
  /** Logger para las fallas de modelo/proveedor degradadas a "unavailable"
   * (nunca HTTP error). */
  private static final Logger LOG = LoggerFactory.getLogger(TutorInteractionService.class);
  /** Nombre de operación usado para idempotencia y auditoría. */
  static final String OPERATION = "tutor.interaction";
  /** Estado de respuesta cuando el tutor respondió sin degradación. */
  private static final String STATE_COMPLETED = "completed";
  /** Estado de respuesta para indisponibilidad o curso sin IA. */
  public static final String STATE_UNAVAILABLE = "unavailable";
  /** Motivo de incidente cuando el curso no tiene IA habilitada. */
  public static final String INCIDENTE_AI_DISABLED = "ai_disabled";
  /** Aviso fijo en español cuando el curso no tiene IA habilitada. */
  public static final String AI_DISABLED_MESSAGE_ES =
      "El tutor con IA no está habilitado para este curso.";
  /** Aviso fijo en inglés cuando el curso no tiene IA habilitada. */
  public static final String AI_DISABLED_MESSAGE_EN =
      "The AI tutor is not enabled for this course.";
  /** Aviso fijo en portugués cuando el curso no tiene IA habilitada. */
  public static final String AI_DISABLED_MESSAGE_PT =
      "O tutor com IA não está habilitado para este curso.";

  /** Aviso fijo en español cuando el servicio o modelo del tutor no está disponible. */
  public static final String UNAVAILABLE_MESSAGE_ES =
      "El tutor no está disponible en este momento. Podés seguir intentando el desafío mientras"
          + " se restablece.";

  /** Aviso fijo en inglés cuando el servicio o modelo del tutor no está disponible. */
  public static final String UNAVAILABLE_MESSAGE_EN =
      "The tutor is currently unavailable. You can continue working on the"
          + " challenge while it recovers.";

  /** Aviso fijo bilingüe cuando el servicio o modelo del tutor no está disponible. */
  public static final String UNAVAILABLE_MESSAGE =
      UNAVAILABLE_MESSAGE_ES + " / " + UNAVAILABLE_MESSAGE_EN;

  /** Respaldo si `prompts/tutor/system-v1.txt` no se puede leer. */
  static final String DEFAULT_SYSTEM_PROMPT =
      TutorPromptTemplate.DEFAULT_SYSTEM_PROMPT;

  /** Cantidad de mensajes recientes incluidos como historial en el prompt
   * (últimos 2 turnos). */
  private static final int HISTORY_WINDOW =
      4; // últimos 2 turnos, mismo criterio que RagChatService
  /** Factor de sobremuestreo para filtrar mensajes no socráticos del historial. */
  private static final int HISTORY_OVERSAMPLE_FACTOR = 3;
  /** Mensajes recientes que mira el tutor sin IA para elegir el nivel. */
  private static final int RULES_HISTORY = 40;
  /** Tope de mensajes por defecto en compatibilidad. */
  private static final int DEFAULT_MAX_MESSAGES_PER_CHALLENGE = 15;

  /** Invocación al modelo tutor, vía AI Gateway. */
  private final ModelInvocationService models;
  /** Repositorio de idempotencia, para no duplicar interacciones. */
  private final VerificationIdempotencyPort idempotency;
  /** Registro de auditoría de cada interacción. */
  private final TutorInteractionAuditPort audit;
  /** Repositorio de conversaciones. */
  private final ConversationRepository conversations;
  /** Repositorio de mensajes de una conversación. */
  private final MessageRepository messages;
  /** Mapper Jackson usado para persistir/leer el payload idempotente. */
  private final ObjectMapper mapper;
  /** Detecta jailbreak/prompt injection en el mensaje del alumno. */
  private final InputGuard inputGuard = new InputGuard();
  /** Evita que la respuesta filtre la solución esperada o código completo. */
  private final AssistanceGuard outputGuard = new AssistanceGuard();
  /** Métricas de resultados y guardarraíles. */
  private final TutorMetrics metrics;
  /** Plazo de todo el turno, contado desde que llega el pedido. */
  private final Duration timeout;
  /** Prompts del tutor, con y sin material del curso. */
  private final TutorPrompts prompts = new TutorPrompts();
  /** Capa 3: material del curso del pedido, buscado mientras corre la capa 4. */
  private final TutorMaterialLookup material;

  /** Política de control de cuotas y topes por desafío. */
  private final TutorQuotaPolicy quotaPolicy;
  /** Capa 4: decide si el mensaje llega al modelo del tutor. */
  private final TutorIntentGate intentGate;
  /** Tutor sin IA: responde por reglas cuando el modelo no responde. */
  private final TutorRulesFallback rulesFallback;
  /** Admisión, modos y replays financieros, sin reglas pedagógicas. */
  private final TutorEconomicGate economy;
  /** Guarda de disponibilidad de IA por cohorte (#prob-curso-sin-ia-sin-llm). */
  private CourseAiGuard courseAiGuard;
  /** Resolución de documentos seleccionados. */
  private final TutorMaterials tutorMaterials;
  /** Exclusión de material de secciones cerradas, o {@code null}. */
  private final TutorSectionAvailability sectionAvailability;

  /** Persistencia de una conversación y sus turnos: siempre se leen/escriben
   * juntas.
   * @param conversations repositorio de conversaciones
   * @param messages repositorio de mensajes */
  public record ConversationStore(
      ConversationRepository conversations, MessageRepository messages) { }

  /** Idempotencia, auditoría y su mapper: siempre se usan juntos al completar
   * una interacción.
   * @param idempotency repositorio de idempotencia
   * @param audit registro de auditoría
   * @param mapper mapper Jackson para el payload idempotente */
  public record Bookkeeping(
      VerificationIdempotencyPort idempotency, TutorInteractionAuditPort audit, ObjectMapper mapper) { }

  /** @param quota política de cuotas y tope por desafío
   * @param classifier clasificador de intención, o {@code null} si no hay
   * @param material búsqueda de material del curso, o {@code null} si no hay
   * @param rules tutor sin IA para cuando el modelo falla, o {@code null}
   * @param logical conexión económica opt-in, o {@code null}
   * @param individual presupuesto por costo, o null en fixtures anteriores */
  public record Guards(
      TutorQuotaPolicy quota,
      TutorIntentClassifier classifier,
      TutorMaterialLookup material,
      TutorRulesFallback rules,
      GatewayLogicalInvocation logical,
      IndividualBudgetInvocation individual) {
    /** Compatibilidad del modo fijo.
     * @param quotaParam cuotas
     * @param classifierParam clasificador
     * @param materialParam retrieval
     * @param rulesParam reglas
     * @param logicalParam puente fijo */
    public Guards(TutorQuotaPolicy quotaParam, TutorIntentClassifier classifierParam, TutorMaterialLookup materialParam,
        TutorRulesFallback rulesParam, GatewayLogicalInvocation logicalParam) {
      this(quotaParam, classifierParam, materialParam, rulesParam, logicalParam, null);
    }
    /** Sin conexión económica.
     * @param quotaParam política de cuotas y tope por desafío
     * @param classifierParam clasificador de intención, o {@code null}
     * @param materialParam búsqueda de material, o {@code null}
     * @param rulesParam tutor sin IA, o {@code null} */
    public Guards(
        TutorQuotaPolicy quotaParam,
        TutorIntentClassifier classifierParam,
        TutorMaterialLookup materialParam,
        TutorRulesFallback rulesParam) {
      this(quotaParam, classifierParam, materialParam, rulesParam, null);
    }

    /** Sin tutor sin IA.
     * @param quotaParam política de cuotas y tope por desafío
     * @param classifierParam clasificador de intención, o {@code null}
     * @param materialParam búsqueda de material, o {@code null} */
    public Guards(
        TutorQuotaPolicy quotaParam,
        TutorIntentClassifier classifierParam,
        TutorMaterialLookup materialParam) {
      this(quotaParam, classifierParam, materialParam, null, null);
    }

    /** Sin búsqueda de material ni tutor sin IA.
     * @param quotaParam política de cuotas y tope por desafío
     * @param classifierParam clasificador de intención, o {@code null} */
    public Guards(TutorQuotaPolicy quotaParam, TutorIntentClassifier classifierParam) {
      this(quotaParam, classifierParam, null, null, null);
    }
  }

  /** Políticas del turno y resolución de documentos seleccionados.
   * @param guards guardas del turno
   * @param materials resolución de documentos
   * @param availability exclusión de material de secciones cerradas, o {@code null} */
  @org.springframework.stereotype.Component
  public record Policies(
      Guards guards, TutorMaterials materials,
      @org.springframework.lang.Nullable TutorSectionAvailability availability) {
    /** Sin exclusión de secciones cerradas.
     * @param guardsParam guardas del turno
     * @param materialsParam resolución de documentos */
    public Policies(Guards guardsParam, TutorMaterials materialsParam) {
      this(guardsParam, materialsParam, null);
    }

    /** Constructor que usa Spring. */
    @Autowired
    public Policies { }
  }

  /** @param modelsParam modelo
   * @param bookkeeping idempotencia y auditoría
   * @param store repositorios
   * @param metricsParam métricas
   * @param timeoutMs timeout en ms
   * @param policies políticas del turno y selección de materiales */
  @Autowired
  public TutorInteractionService(
      ModelInvocationService modelsParam,
      Bookkeeping bookkeeping,
      ConversationStore store,
      TutorMetrics metricsParam,
      @Value("${llm.tutor.invocation-timeout-ms:8000}") long timeoutMs,
      Policies policies) {
    Guards guards = policies.guards();
    this.tutorMaterials = policies.materials();
    this.sectionAvailability = policies.availability();
    TutorQuotaPolicy quotaPolicyParam = guards.quota();
    economy = new TutorEconomicGate(guards, bookkeeping, modelsParam::hasPersonalKey);
    this.models = modelsParam;
    this.metrics = metricsParam != null ? metricsParam : new TutorMetrics();
    this.intentGate = new TutorIntentGate(guards.classifier(), this.metrics);
    this.idempotency = bookkeeping.idempotency();
    this.audit = bookkeeping.audit();
    this.conversations = store.conversations();
    this.messages = store.messages();
    this.mapper = bookkeeping.mapper();
    this.timeout = Duration.ofMillis(timeoutMs);
    this.material = TutorMaterialLookup.orDisabled(guards.material());
    this.rulesFallback = TutorRulesFallback.orDisabled(guards.rules());
    this.quotaPolicy =
        quotaPolicyParam != null
            ? quotaPolicyParam
            : new TutorQuotaPolicy(new QuotaRegistry(), DEFAULT_MAX_MESSAGES_PER_CHALLENGE, true);
  }

  /** @param modelsParam modelo (compatibilidad sin selección de material)
   * @param bookkeeping idempotencia y auditoría
   * @param store repositorios
   * @param metricsParam métricas
   * @param timeoutMs timeout en ms
   * @param guards cuota y clasificador de intención */
  public TutorInteractionService(
      ModelInvocationService modelsParam, Bookkeeping bookkeeping, ConversationStore store,
      TutorMetrics metricsParam, long timeoutMs, Guards guards) {
    this(modelsParam, bookkeeping, store, metricsParam, timeoutMs, new Policies(guards, null));
  }

  /** Guarda de IA por curso; sin ella no se verifica el modo.
   * @param courseAiGuardParam guarda de disponibilidad de IA por cohorte */
  @Autowired
  void setCourseAiGuard(CourseAiGuard courseAiGuardParam) {
    this.courseAiGuard = courseAiGuardParam;
  }

  /** @param modelsParam invocación al modelo tutor
   * @param bookkeeping idempotencia, auditoría y su mapper
   * @param store repositorios de conversaciones y mensajes
   * @param metricsParam métricas de resultados y guardarraíles
   * @param timeoutMs timeout de invocación al modelo
   * @param quotaPolicyParam política de cuotas y tope por desafío */
  public TutorInteractionService(
      ModelInvocationService modelsParam,
      Bookkeeping bookkeeping,
      ConversationStore store,
      TutorMetrics metricsParam,
      long timeoutMs,
      TutorQuotaPolicy quotaPolicyParam) {
    this(modelsParam, bookkeeping, store, metricsParam, timeoutMs, new Guards(quotaPolicyParam, null));
  }

  /** Constructor de compatibilidad para pruebas con métricas y timeout.
   * @param modelsParam invocación al modelo tutor
   * @param bookkeeping idempotencia, auditoría y su mapper
   * @param store repositorios de conversaciones y mensajes
   * @param metricsParam métricas de resultados y guardarraíles
   * @param timeoutMs timeout de invocación al modelo */
  public TutorInteractionService(
      ModelInvocationService modelsParam,
      Bookkeeping bookkeeping,
      ConversationStore store,
      TutorMetrics metricsParam,
      long timeoutMs) {
    this(
        modelsParam,
        bookkeeping,
        store,
        metricsParam,
        timeoutMs,
        new TutorQuotaPolicy(new QuotaRegistry(), DEFAULT_MAX_MESSAGES_PER_CHALLENGE, true));
  }

  /** Constructor de compatibilidad básico para pruebas.
   * @param modelsParam invocación al modelo
   * @param bookkeeping idempotencia y auditoría
   * @param store almacenamiento
   * @param timeoutMs timeout */
  public TutorInteractionService(
      ModelInvocationService modelsParam,
      Bookkeeping bookkeeping,
      ConversationStore store,
      long timeoutMs) {
    this(
        modelsParam,
        bookkeeping,
        store,
        new TutorMetrics(),
        timeoutMs,
        new TutorQuotaPolicy(new QuotaRegistry(), DEFAULT_MAX_MESSAGES_PER_CHALLENGE, true));
  }

  /** Resuelve el mensaje de indisponibilidad según el idioma de la plataforma.
   * @param language código de idioma ("es" o "en")
   * @return mensaje de indisponibilidad en el idioma correspondiente */
  public static String unavailableMessage(String language) {
    return "en".equalsIgnoreCase(language) ? UNAVAILABLE_MESSAGE_EN : UNAVAILABLE_MESSAGE_ES;
  }

  /** Resuelve el mensaje de curso sin IA según el idioma de la plataforma.
   * @param language código de idioma ("es", "en" o "pt"); otro valor, español
   * @return mensaje de curso sin IA en el idioma correspondiente */
  public static String aiDisabledMessage(String language) {
    return Notices.pick(language, AI_DISABLED_MESSAGE_ES, AI_DISABLED_MESSAGE_EN,
        AI_DISABLED_MESSAGE_PT);
  }

  /** Responde una interacción de tutoría socrática (`POST
   * /api/llm/tutor/interactions`), validando guardarraíles de entrada y salida.
   * @param request mensaje del alumno, desafío/curso y metadatos de riesgo
   * @param idempotencyKey clave de idempotencia de la respuesta
   * @param actor identidad del alumno que interactúa
   * @return la respuesta generada (o de bloqueo/no disponible), siempre 2xx */
  public Response respond(Request request, UUID idempotencyKey, CallerIdentity actor) {
    // El plazo del turno cuenta desde acá, no desde que se llama al modelo:
    // lo que espera el alumno incluye clasificador, material y modelo.
    long arrived = System.nanoTime();
    // Lo que puede rechazar el pedido se valida antes de reservar la
    // Idempotency-Key: si fallara después, la clave quedaría reservada y
    // cada reintento daría 409. El estado del desafío no se valida acá:
    // lo decide practice-service, que es quien invoca al tutor.
    Conversation existing = existingConversation(request);

    var replay = idempotency.replay(OPERATION, actor, idempotencyKey, request.fingerprint());
    if (replay.isPresent()) {
      economy.validateReplay(replay.get());
      return parse(replay.get());
    }

    UUID interactionId = UUID.randomUUID();
    String traceId = actor != null ? actor.traceId() : null;

    TurnResult turn =
        shortCircuit(request, existing, traceId)
            .orElseGet(() -> modelTurn(request, existing, traceId, actor, idempotencyKey, interactionId, arrived));
    Response response = turn.response();
    Guardrail guard = turn.guard();

    audit.record(
        OPERATION, "tutor-interaction", interactionId, actor, auditDetails(request, response, guard));
    idempotency.complete(
        OPERATION, actor, idempotencyKey, interactionId, mapper.valueToTree(response));
    metrics.recordOutcome(outcome(response, guard));
    if (guard != null) {
      metrics.recordGuardrail(guard);
    }
    return response;
  }

  // Curso sin IA o entrada sospechosa: responde sin cuota ni modelo.
  private Optional<TurnResult> shortCircuit(Request request, Conversation existing, String traceId) {
    boolean withoutAi = courseAiGuard != null && !courseAiGuard.allows(request.courseCohortId());
    if (!withoutAi && !inputGuard.isSuspicious(request.message())) {
      return Optional.empty();
    }
    Conversation conversation =
        existing != null ? existing : conversations.save(nuevaConversacion(request));
    if (withoutAi) {
      return Optional.of(new TurnResult(aiDisabled(request, conversation, traceId), null));
    }
    return Optional.of(
        new TurnResult(
            block(TutorIntentGate.Blocked.jailbreak(request.language()), request, conversation, traceId),
            Guardrail.INPUT_SUSPICIOUS));
  }

  // Turno normal: cuota, conversación y llamada al modelo con su alcance de IA.
  private TurnResult modelTurn(
      Request request, Conversation existing, String traceId, CallerIdentity actor, UUID idempotencyKey,
      UUID interactionId, long arrived) {
    Set<UUID> resolved;
    try {
      Set<UUID> chosen = Optional.ofNullable(request.documentIds())
          .map(ids -> tutorMaterials.resolve(request.courseCohortId(), request.courseSectionId(), ids))
          .orElse(null);
      resolved = sectionAvailability == null ? chosen
          : sectionAvailability.withoutClosedSections(
              request.courseCohortId(), request.courseSectionId(), request.learnerId(), actor, chosen);
    } catch (RuntimeException ex) {
      idempotency.release(OPERATION, actor, idempotencyKey);
      throw ex;
    }
    try {
      quotaPolicy.enforce(
          request.learnerId(),
          request.courseCohortId(),
          request.challengeId(),
          conversations,
          messages,
          metrics);
    } catch (QuotaExceededException ex) {
      idempotency.release(OPERATION, actor, idempotencyKey);
      throw ex;
    }

    Conversation conversation =
        existing != null ? existing : conversations.save(nuevaConversacion(request));
    return AiCallScope.with(
        new AiCallAttribution(AiCallDomain.TUTOR, request.courseCohortId(), request.learnerId()),
        () -> {
          try {
            models.requireTutorPolicy();
          } catch (CodedException failure) {
            idempotency.release(OPERATION, actor, idempotencyKey);
            throw failure;
          }
          return economy.turn(new TutorEconomicGate.Input(actor, idempotencyKey, request.fingerprint(), interactionId),
              left(arrived), () -> classifiedTurn(request, conversation, traceId, actor, idempotencyKey, arrived, resolved));
        });
  }

  // Capa 4: solo un mensaje legítimo (o uno que no se pudo clasificar) llega
  // al modelo, con el tiempo que dejó libre el clasificador.
  private TurnResult classifiedTurn(
      Request request, Conversation conversation, String traceId, CallerIdentity actor, UUID idempotencyKey,
      long arrived, Set<UUID> selected) {
    // Capa 3 en paralelo con la 4: las dos necesitan solo el mensaje, así que la
    // búsqueda corre durante la clasificación; solo off_topic espera respaldo.
    var lookup =
        material.start(
            request.courseCohortId(),
            request.courseSectionId(),
            request.message(),
            AiCallScope.current(), selected);
    var decision = intentGate.decide(request.message(), left(arrived), request.language(),
        request.hintStep() >= HintStep.STRATEGY);
    var found = decision.blocked() == null ? null : blockedMaterial(decision, lookup);
    if (decision.blocks(found)) {
      return new TurnResult(block(decision.blocked(), request, conversation, traceId), decision.guard());
    }
    List<Message> recentHistory = recentHistory(conversation.id());
    messages.save(
        Message.deAlumno(conversation.id(), request.message(), request.attemptId(), traceId));
    if (found == null) {
      found = awaitMaterial(lookup, decision.remaining());
    }
    InvocationOutcome outcome =
        invokeModel(
            request,
            conversation,
            new PromptInput(recentHistory, found.result().fragments()),
            found.budget(),
            actor, idempotencyKey);
    return processTurn(outcome, request, conversation, traceId);
  }

  private TutorMaterialLookup.Awaited blockedMaterial(
      TutorIntentGate.Decision decision, TutorMaterialLookup.Pending lookup) {
    return decision.guard() == Guardrail.INTENT_OFF_TOPIC
        ? awaitMaterial(lookup, decision.remaining()) : null;
  }

  private TutorMaterialLookup.Awaited awaitMaterial(
      TutorMaterialLookup.Pending lookup, Duration budget) {
    var found = lookup.awaitWithin(budget);
    metrics.recordRetrieval(found.result().outcome());
    return found;
  }

  /** @param arrived instante en que llegó el pedido, de {@link System#nanoTime()}
   * @return lo que queda del plazo del turno; al menos un milisegundo */
  private Duration left(long arrived) {
    Duration left = timeout.minusNanos(System.nanoTime() - arrived);
    return left.toMillis() >= 1 ? left : Duration.ofMillis(1);
  }

  /** @param history turnos recientes de la conversación
   * @param fragments material del curso; vacío si el turno va sin material */
  private record PromptInput(List<Message> history, List<String> fragments) { }

  private Response aiDisabled(
      Request request, Conversation conversation, String traceId) {
    String notice = aiDisabledMessage(request.language());
    Message student =
        new Message(
            new Message.Core(
                UUID.randomUUID(),
                conversation.id(),
                Message.ROL_ALUMNO,
                request.message(),
                OffsetDateTime.now()),
            new Message.Audit(request.attemptId(), traceId, Message.ORIGEN_NO_DISPONIBLE),
            new Message.Execution(null, null, 0L, INCIDENTE_AI_DISABLED));
    Message tutor =
        Message.deTutor(
            conversation.id(),
            notice,
            Message.ORIGEN_NO_DISPONIBLE,
            new Message.AuditMetadata(
                request.attemptId(), traceId, null, null, 0L, INCIDENTE_AI_DISABLED));
    messages.saveAll(List.of(student, tutor));
    return new Response(notice, STATE_UNAVAILABLE, conversation.id())
        .from(Message.ORIGEN_NO_DISPONIBLE, INCIDENTE_AI_DISABLED);
  }

  private Response block(
      TutorIntentGate.Blocked blocked, Request request, Conversation conversation, String traceId) {
    messages.saveAll(
        blocked.messages(conversation.id(), request.message(), request.attemptId(), traceId));
    return new Response(
        blocked.notice(),
        STATE_COMPLETED,
        conversation.id(),
        new Source(Message.ORIGEN_GUARDARRAIL_ENTRADA, blocked.incident()));
  }

  // Si solo se ocultó el código, la explicación llegó: cuenta como respondida.
  private static Outcome outcome(Response response, Guardrail guard) {
    if (guard != null && guard != Guardrail.OUTPUT_CODE_HIDDEN) {
      return Outcome.BLOCKED;
    }
    return STATE_COMPLETED.equals(response.state()) ? Outcome.ANSWERED : Outcome.UNAVAILABLE;
  }

  /** @return registro de cuotas diarias por alumno */
  public QuotaRegistry quotaRegistry() {
    return quotaPolicy.quotaRegistry();
  }

  /** @return tope máximo de mensajes de tutor por desafío */
  public int maxMessagesPerChallenge() {
    return quotaPolicy.maxMessagesPerChallenge();
  }

  /** Busca la conversación indicada y valida dueño y estado, sin crear nada.
   * @param request pedido del alumno, con conversación y alumno solicitante
   * @return la conversación habilitada, o null si no se envió conversacionId
   * @throws ResourceNotFoundException si la conversación no existe
   * @throws ConversationOwnershipException si es de otro alumno, desafío o curso
   * @throws IllegalStateException si la conversación está cerrada */
  private Conversation existingConversation(Request request) {
    if (request.conversacionId() == null) {
      return null;
    }
    Conversation conversation =
        conversations
            .findById(request.conversacionId())
            .orElseThrow(
                () ->
                    new ResourceNotFoundException(
                        "Conversación no encontrada: " + request.conversacionId()));
    boolean otherLearner =
        conversation.learnerId() != null && !conversation.learnerId().equals(request.learnerId());
    if (otherLearner
        || !conversation.esDelMismoDesafio(request.courseCohortId(), request.challengeId())) {
      throw new ConversationOwnershipException(request.conversacionId());
    }
    if (!conversation.isAbierta()) {
      throw new CodedException(CatalogCodes.LLM_CONVERSATION_CLOSED,
          "No se pueden agregar mensajes a una conversación cerrada");
    }
    return conversation;
  }

  private Conversation nuevaConversacion(Request request) {
    return Conversation.nueva(
        request.courseCohortId(),
        request.learnerId(),
        request.challengeId(),
        null);
  }

  private List<Message> recentHistory(UUID conversationId) {
    List<Message> all =
        messages.findRecentByConversationId(
            conversationId, HISTORY_WINDOW * HISTORY_OVERSAMPLE_FACTOR);
    List<Message> eligible =
        all.stream()
            .filter(m -> !Message.ORIGEN_GUARDARRAIL_ENTRADA.equals(m.origen()))
            .filter(
                m ->
                    Message.ROL_ALUMNO.equals(m.rol())
                        || m.origen() == null
                        || Message.ORIGEN_MODELO.equals(m.origen()))
            .toList();
    return eligible.subList(Math.max(0, eligible.size() - HISTORY_WINDOW), eligible.size());
  }

  private record InvocationOutcome(
      Response response,
      String model,
      String promptVersion,
      long latenciaMs,
      String unavailableCause) { }

  private record TurnResult(Response response, Guardrail guard) { }

  private TurnResult processTurn(
      InvocationOutcome outcome, Request request, Conversation conversation, String traceId) {
    if (outcome.unavailableCause() != null) {
      Response response = unavailableResponse(outcome, request, conversation);
      Message tutorMsg =
          Message.deTutor(
              conversation.id(),
              response.message(),
              response.source().origin(),
              new Message.AuditMetadata(
                  request.attemptId(),
                  traceId,
                  null,
                  null,
                  outcome.latenciaMs(),
                  Message.INCIDENTE_PROVEEDOR_NO_DISPONIBLE));
      messages.save(tutorMsg);
      return new TurnResult(response, null);
    }
    var verdict =
        STATE_COMPLETED.equals(outcome.response().state())
            ? outputGuard.review(
                new AssistanceGuard.Review(request.assistance(), request.hintStep(), request.expectedSolution(),
                    request.riskLevel(), request.message(), request.language()),
                outcome.response().message())
            : null;
    if (verdict != null) {
      Guardrail guard = Guardrail.forOutput(verdict.reason());
      boolean isCodeHidden = verdict.reason() == OutputAntiLeakGuard.Reason.CODE_HIDDEN;
      String origen = isCodeHidden ? Message.ORIGEN_MODELO : Message.ORIGEN_GUARDARRAIL_SALIDA;
      String motivo = Message.incidenteDeSalida(verdict.reason());
      Response response =
          new Response(
              verdict.message(), STATE_COMPLETED, conversation.id(), new Source(origen, motivo));
      Message tutorMsg =
          Message.deTutor(
              conversation.id(),
              verdict.message(),
              origen,
              new Message.AuditMetadata(
                  request.attemptId(),
                  traceId,
                  outcome.model(),
                  outcome.promptVersion(),
                  outcome.latenciaMs(),
                  motivo));
      messages.save(tutorMsg);
      return new TurnResult(response, guard);
    }
    Response response = outcome.response().from(Message.ORIGEN_MODELO, null);
    Message tutorMsg =
        Message.deTutor(
            conversation.id(),
            response.message(),
            Message.ORIGEN_MODELO,
            new Message.AuditMetadata(
                request.attemptId(),
                traceId,
                outcome.model(),
                outcome.promptVersion(),
                outcome.latenciaMs(),
                null));
    messages.save(tutorMsg);
    return new TurnResult(response, null);
  }

  // Con el modelo caído: la pregunta del tutor sin IA si el modo está
  // encendido; si no, el aviso de no disponible de siempre.
  private Response unavailableResponse(
      InvocationOutcome outcome, Request request, Conversation conversation) {
    return rulesFallback
        .reply(
            request.message(),
            request.riskLevel(),
            request.expectedSolution(),
            () -> messages.findRecentByConversationId(conversation.id(), RULES_HISTORY))
        .map(
            question ->
                new Response(
                    question,
                    STATE_COMPLETED,
                    conversation.id(),
                    new Source(Message.ORIGEN_REGLAS, Message.INCIDENTE_PROVEEDOR_NO_DISPONIBLE)))
        .orElseGet(
            () ->
                outcome
                    .response()
                    .from(Message.ORIGEN_NO_DISPONIBLE, Message.INCIDENTE_PROVEEDOR_NO_DISPONIBLE));
  }

  private InvocationOutcome invokeModel(
      Request request,
      Conversation conversation,
      PromptInput input,
      Duration budget,
      CallerIdentity actor, UUID idempotencyKey) {
    var prompt =
        prompts.render(
            request.challengeId(),
            request.message(),
            input.history(),
            input.fragments(),
            request.language(),
            request.hintStep());
    String userPrompt = prompt.user();
    String system = prompt.system();
    long start = System.currentTimeMillis();
    try {
        var result = economy.model(actor, idempotencyKey, request.fingerprint(), budget,
            () -> ProviderSessionScope.with(conversation.id(),
                () -> models.invokeWithActor(ModelFunction.TUTOR, system, userPrompt, budget, actor)));
      long latenciaMs = Math.max(1L, System.currentTimeMillis() - start);
      return new InvocationOutcome(
          new Response(result.text(), STATE_COMPLETED, conversation.id()),
          result.model(),
          prompt.version(),
          latenciaMs,
          null);
    } catch (ModelTimeoutException
        | InvalidModelResponseException
        | ProviderUnavailableException
        | BudgetExceededException
        | EconomicFailure
        | ProviderException
        | IllegalStateException exception) {
      long latenciaMs = Math.max(1L, System.currentTimeMillis() - start);
      // Cualquier motivo por el que el modelo no pudo responder (timeout,
      // respuesta inválida, proveedor caído o con breaker abierto, key
      // vencida o rechazada, tope de presupuesto, función sin modelo
      // asignado) se le presenta a
      // Tema 05 igual: 200 + unavailable. Un error HTTP dejaría además
      // la Idempotency-Key reservada sin respuesta, y todo reintento con
      // la misma clave respondería "sigue en curso".
      // Solo el tipo: el mensaje de un proveedor puede traer el prompt, la respuesta
      // o la solución de referencia del desafío. Qué le pasó a cada modelo lo
      // registra el AI Gateway en las líneas "AI Gateway function=TUTOR" previas.
      var cause = TutorUnavailability.causeOf(exception);
      // El aviso va en el idioma en que el tutor habría respondido (es, en o pt).
      String replyLanguage =
          TutorPromptTemplate.responseLanguage(request.message(), input.history(), request.language());
      LOG.warn(
          "Tutor no disponible [attemptId={}, causa={}, motivo={}, modelo_ms={}, plazo_modelo_ms={}]",
          request.attemptId(),
          cause,
          failureKind(exception),
          latenciaMs,
          budget.toMillis());
      return new InvocationOutcome(
          new Response(
              TutorUnavailability.studentMessage(cause, replyLanguage),
              "unavailable",
              conversation.id()),
          null,
          null,
          latenciaMs,
          Message.INCIDENTE_PROVEEDOR_NO_DISPONIBLE);
    }
  }

  // De un error de proveedor suma la categoría, que es un enum propio.
  // No su código, que es texto libre.
  private static String failureKind(RuntimeException failure) {
    String type = failure.getClass().getSimpleName();
    return failure instanceof ProviderException provider ? type + "/" + provider.category() : type;
  }

  private String auditDetails(Request request, Response response, Guardrail guard) {
    return "{\"attemptId\":\""
        + request.attemptId()
        + "\",\"challengeId\":\""
        + request.challengeId()
        + "\",\"courseCohortId\":\""
        + request.courseCohortId()
        + "\",\"learnerId\":\""
        + request.learnerId()
        + "\",\"conversacionId\":\""
        + response.conversacionId()
        + "\",\"riskLevel\":\""
        + request.riskLevel()
        + "\",\"state\":\""
        + response.state()
        + "\",\"guardTriggered\":"
        + (guard != null)
        + (guard == null ? "" : ",\"guard\":\"" + guard.name().toLowerCase(Locale.ROOT) + "\"")
        + "}";
  }

  private Response parse(com.fasterxml.jackson.databind.JsonNode node) {
    try {
      return mapper.treeToValue(node, Response.class);
    } catch (Exception exception) {
      throw new IllegalStateException(
          "No se pudo leer la respuesta idempotente del tutor", exception);
    }
  }

  /** Solicitud de interacción del alumno con el tutor.
   * @param identity identificadores de la interacción
   * @param content mensaje y conversación asociada
   * @param safety riesgo y solución esperada para evaluación interna
   * @param documentIds selección opcional de documentos */
  public record Request(
      @JsonUnwrapped Identity identity,
      @JsonUnwrapped Content content,
      @JsonUnwrapped Safety safety, List<UUID> documentIds) {

    /** Conserva una copia inmutable de los documentos. */
    public Request {
      if (documentIds != null) {
        documentIds = List.copyOf(documentIds);
      }
    }

    /** Constructor de compatibilidad.
     * @param identityParam identidad
     * @param contentParam contenido
     * @param safetyParam seguridad */
    public Request(Identity identityParam, Content contentParam, Safety safetyParam) {
      this(identityParam, contentParam, safetyParam, null);
    }

    /** Identificadores de la interacción.
     * @param attemptId intento relacionado
     * @param challengeId desafío relacionado
     * @param courseCohortId cohorte propietaria
     * @param learnerId alumno solicitante
     * @param courseSectionId sección del curso donde está el desafío, o {@code null} */
    public record Identity(
        UUID attemptId,
        UUID challengeId,
        UUID courseCohortId,
        UUID learnerId,
        UUID courseSectionId) {

      /** Constructor de compatibilidad sin sección.
       * @param attemptIdParam intento relacionado
       * @param challengeIdParam desafío relacionado
       * @param courseCohortIdParam cohorte propietaria
       * @param learnerIdParam alumno solicitante */
      public Identity(
          UUID attemptIdParam,
          UUID challengeIdParam,
          UUID courseCohortIdParam,
          UUID learnerIdParam) {
        this(attemptIdParam, challengeIdParam, courseCohortIdParam, learnerIdParam, null);
      }
    }

    /** Mensaje y conversación asociada.
     * @param message consulta del alumno
     * @param conversacionId conversación existente, si la hay
     * @param language código de idioma de la plataforma o alumno */
    public record Content(String message, UUID conversacionId, String language) {
      /** Constructor de compatibilidad sin idioma (por defecto "es").
       * @param messageParam consulta del alumno
       * @param conversacionIdParam conversación existente, si la hay */
      public Content(String messageParam, UUID conversacionIdParam) {
        this(messageParam, conversacionIdParam, "es");
      }

      /** @return código de idioma normalizado */
      public String language() {
        return language != null && !language.isBlank() ? language : "es";
      }
    }

    /** Riesgo y dato de evaluación interna.
     * @param riskLevel nivel de riesgo aplicado
     * @param expectedSolution solución esperada, si fue provista
     * @param assistance level the request is served at, {@code null} meaning the
     *     socratic tutor
     * @param hintStep hint ladder rung requested, {@code null} meaning rung 1 */
    public record Safety(String riskLevel, String expectedSolution, Assistance assistance, Integer hintStep) {
      /** Safety without assistance level: today's socratic behaviour.
       * @param riskLevelParam nivel de riesgo aplicado
       * @param expectedSolutionParam solución esperada, si fue provista */
      public Safety(String riskLevelParam, String expectedSolutionParam) {
        this(riskLevelParam, expectedSolutionParam, null, null);
      }
    }

    /** @return assistance level of the request; absent means the socratic tutor */
    public Assistance assistance() {
      return safety.assistance() == null ? Assistance.SOCRATIC_TUTOR : safety.assistance();
    }

    /** @return hint ladder rung of the request; absent means 1 */
    public int hintStep() {
      return HintStep.orDefault(safety.hintStep());
    }

    /** @return intento relacionado */
    public UUID attemptId() {
      return identity.attemptId();
    }

    /** @return desafío relacionado */
    public UUID challengeId() {
      return identity.challengeId();
    }

    /** @return cohorte propietaria */
    public UUID courseCohortId() {
      return identity.courseCohortId();
    }

    /** @return alumno solicitante */
    public UUID learnerId() {
      return identity.learnerId();
    }

    /** @return identificador de sección del curso, o {@code null} */
    public UUID courseSectionId() {
      return identity.courseSectionId();
    }

    /** @return consulta del alumno */
    public String message() {
      return content.message();
    }

    /** @return nivel de riesgo */
    public String riskLevel() {
      return safety.riskLevel();
    }

    /** @return conversación existente */
    public UUID conversacionId() {
      return content.conversacionId();
    }

    /** @return solución esperada, si fue provista */
    public String expectedSolution() {
      return safety.expectedSolution();
    }

    /** @return idioma preferido del alumno ("es" o "en") */
    public String language() {
      return content != null ? content.language() : "es";
    }

    /** @return huella del pedido, para detectar una Idempotency-Key reusada */
    String fingerprint() {
      try {
        var digest = MessageDigest.getInstance("SHA-256");
        String canonical =
            attemptId()
                + "|"
                + challengeId()
                + "|"
                + courseCohortId()
                + "|"
                + learnerId()
                + "|"
                + message()
                + "|"
                + riskLevel()
                + "|"
                + conversacionId();
        var full = new StringBuilder(canonical);
        if (courseSectionId() != null) {
          full.append('|').append(courseSectionId());
        }
        if (documentIds != null) {
          full.append('|').append(documentIds.stream().distinct().sorted().toList());
        }
        if (hintStep() != HintStep.IDEA) {
          full.append("|hint=").append(hintStep());
        }
        return HexFormat.of().formatHex(digest.digest(full.toString().getBytes(StandardCharsets.UTF_8)));
      } catch (NoSuchAlgorithmException exception) {
        throw new IllegalStateException(exception);
      }
    }

    @Override
    public String toString() {
      return "Request[attemptId="
          + attemptId()
          + ", challengeId="
          + challengeId()
          + ", courseCohortId="
          + courseCohortId()
          + ", riskLevel="
          + riskLevel()
          + ", expectedSolution="
          + (expectedSolution() == null ? "null" : "[REDACTED]")
          + "]";
    }
  }

  /** De dónde salió el texto de una respuesta y, si hubo intervención, por qué.
   * @param origin uno de los orígenes de {@link Message}
   * @param incidentReason motivo de incidente, o {@code null} si no hubo */
  public record Source(String origin, String incidentReason) { }

  /** Espejo de `TutorInteractionResponse` del contrato v1.
   * @param message texto de la respuesta del tutor
   * @param state "completed", "blocked" o "unavailable"
   * @param conversacionId conversación a la que pertenece el turno
   * @param source origen y motivo; {@code null} en respuestas viejas */
  public record Response(String message, String state, UUID conversacionId, Source source) {

    /** Respuesta todavía sin origen: lo fija quien cierra el turno.
     * @param messageParam texto de la respuesta
     * @param stateParam estado de la respuesta
     * @param conversacionIdParam conversación del turno */
    public Response(String messageParam, String stateParam, UUID conversacionIdParam) {
      this(messageParam, stateParam, conversacionIdParam, null);
    }

    /** @param origin origen del texto
     * @param incidentReason motivo de incidente, o {@code null}
     * @return la misma respuesta con su origen */
    Response from(String origin, String incidentReason) {
      return new Response(message, state, conversacionId, new Source(origin, incidentReason));
    }
  }
}
