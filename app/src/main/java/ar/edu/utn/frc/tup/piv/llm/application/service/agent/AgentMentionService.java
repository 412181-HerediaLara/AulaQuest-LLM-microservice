package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Orquestador principal de menciones al @agente (HU LLM-S18-H01). Implementa
 * recuperación RAG aislada por cohorte, abstención explícita BLOCKED_NO_SOURCE,
 * moderación previa síncrona, control de cuotas y guardarraíles. */
@Service
public class AgentMentionService {

  /** Logger para guardarraíles activados y decisiones de moderación sobre la
   * mención. */
  private static final Logger LOG = LoggerFactory.getLogger(AgentMentionService.class);

  /** La mención se respondió normalmente, con fuentes. */
  public static final String STATUS_OK = "OK";
  /** No se encontró material indexado suficiente: se respondió con abstención
   * explícita. */
  public static final String STATUS_BLOCKED_NO_SOURCE = "BLOCKED_NO_SOURCE";
  /** Timeout por defecto de invocación al modelo cuando no se inyecta uno
   * explícito. */
  private static final long DEFAULT_MODEL_TIMEOUT_MS = 8000L;
  /** Espera por defecto del mismo mensaje en proceso (#6686): menor al corte
   * de 3 s del API Gateway. */
  private static final Duration DEFAULT_IN_FLIGHT_WAIT = Duration.ofMillis(2500);
  /** Cantidad de fragmentos RAG a recuperar por consulta. */
  private static final int RAG_TOP_K = 4;
  /** Fragmentos cercanos (sin respaldo) que orientan al modo conversacional. */
  private static final int NEARBY_MAX = 3;
  /** La respuesta generada fue bloqueada por moderación previa. */
  public static final String STATUS_BLOCKED = "BLOCKED";

  /** Mensaje de abstención cuando no hay fuentes en el material del curso. */
  public static final String ABSTENTION_MESSAGE =
      "No encontré esto en el material de tu curso, así que no puedo responderte con una fuente"
          + " confiable. Probá reformular tu pregunta sobre un tema del material indexado.";

  /** Mensaje mostrado cuando la respuesta generada fue bloqueada por moderación. */
  public static final String MODERATION_BLOCKED_MESSAGE =
      "El contenido generado por el asistente fue bloqueado por las políticas de moderación de la"
          + " cátedra.";

  /** Mensaje cuando la moderación no pudo decidir (PENDING/PENDING_REVIEW): el
   * contrato prohíbe publicar sin un ALLOW. */
  public static final String MODERATION_HELD_MESSAGE =
      "La respuesta del asistente quedó retenida para revisión de moderación.";

  /** Recuperación RAG por cohorte, con la SupportPolicy compartida (#4044) y
   * el filtro de material público cuando corresponde. */
  private final Retrieval retrieval;
  /** Invocación al modelo, pasando siempre por el AI Gateway (M1). */
  private final ModelInvocationService modelInvocationService;
  /** Resolución de la función del agente; por defecto hereda del Tutor. */
  private AgentModelSelection agentModelSelection = course -> ModelFunction.TUTOR;
  /** Moderación previa síncrona de la respuesta generada. */
  private final ModerationDecisionUseCase moderationDecisionUseCase;
  /** Control de cuotas diarias por alumno y función. */
  private final QuotaRegistry quotaRegistry;
  /** Sanitiza auto-menciones al @agente dentro de la respuesta generada. */
  private final AgentSelfMentionSanitizer selfMentionSanitizer;
  /** Valida la consulta antes de llegar al RAG/LLM (anti-jailbreak, formato). */
  private final RagQueryGuardrail ragQueryGuardrail;
  /** Detecta intentos de jailbreak en el texto de la mención antes de consumir
   * cuota. */
  private final InputGuard inputGuard = new InputGuard();
  /** Repositorio de auditoría opcional; {@code null} si no está disponible en el
   * contexto. */
  private final AuditLoggingPort auditRepository;
  /** Timeout aplicado a la invocación del modelo. */
  private final Duration modelTimeout;
  /** Métricas de resultado de cada mención, por curso (#4051). */
  private final AgentMentionMetrics metrics;
  /** Registro persistente de menciones (#4049); {@code null} si no hay base. */
  private final AgentMentionLogPort mentionLog;
  /** Una sola ejecución por {@code message_id} (#6686); {@code null} si no
   * hay registro. */
  private final MentionExecution execution;
  /** Sin respaldo, charla u orienta con aviso en vez de abstenerse; apagado en
   * los fixtures que no lo inyectan. */
  private boolean conversational;

  /** Recuperación del material: RAG por cohorte y contexto con la SupportPolicy.
   * Sin {@code ragContext} (solo fixtures) usa el umbral de RagQueryService.
   * @param ragQueryService recuperación aislada por cohorte
   * @param ragContext contexto con la SupportPolicy compartida (#4044)
   * @param publicMaterial documentos citables en público, o {@code null} */
  public record Retrieval(
      RagQueryService ragQueryService, TutorRagContextPort ragContext, PublicMaterialService publicMaterial) {
    /** @param ragQueryServiceParam recuperación aislada por cohorte
     * @param ragContextParam contexto con la SupportPolicy compartida */
    public Retrieval(RagQueryService ragQueryServiceParam, TutorRagContextPort ragContextParam) {
      this(ragQueryServiceParam, ragContextParam, null);
    }

    /** Fragmentos que respaldan la respuesta según la SupportPolicy compartida
     * con tutor y chat RAG; sin respaldo, los cercanos que no alcanzaron.
     * @param request mención con la cohorte y la pregunta
     * @return evidencia de mayor a menor puntaje, o vacía con los cercanos */
    Retrieved retrieve(Request request) {
      UUID cohortUuid = request.cohortUuid();
      if (ragContext == null) {
        if (publicMaterial != null) {
          // Sin TutorRagContextPort no se puede aplicar el filtro de material
          // público: se abstiene antes que buscar en todo el material del curso.
          LOG.warn("Sin contexto RAG compartido no se puede filtrar el material público; se abstiene.");
          return Retrieved.NOTHING;
        }
        return new Retrieved(
            ragQueryService.queryCohortContext(cohortUuid, request.text(), RAG_TOP_K), List.of());
      }
      TutorRagContextPort.RagContext context = publicMaterial == null
          ? ragContext.contextFor(cohortUuid, request.text())
          : ragContext.contextFor(cohortUuid, request.text(), publicMaterial.documentsFor(cohortUuid));
      return switch (context.support()) {
        case SupportAssessment.Supported supported -> new Retrieved(supported.evidence(), List.of());
        case SupportAssessment.InsufficientSupport insufficient -> {
          LOG.info(
              "Respaldo insuficiente para la mención: {} de {} fragmentos requeridos.",
              insufficient.supportingChunks(),
              insufficient.requiredChunks());
          yield new Retrieved(List.of(), context.nearby());
        }
      };
    }
  }

  /** @param evidence fragmentos que respaldan la respuesta; vacía sin respaldo
   * @param nearby lo recuperado que no alcanzó el respaldo, de mayor a menor */
  record Retrieved(List<DocumentChunk> evidence, List<DocumentChunk> nearby) {
    /** Sin respaldo ni fragmentos cercanos. */
    static final Retrieved NOTHING = new Retrieved(List.of(), List.of());
  }

  /** Guardarraíles previos a invocar el modelo: auto-mención y validación de la
   * consulta RAG.
   * @param selfMentionSanitizer sanitiza auto-menciones al @agente
   * @param ragQueryGuardrail valida la consulta antes de llegar al RAG/LLM */
  public record Guardrails(
      AgentSelfMentionSanitizer selfMentionSanitizer, RagQueryGuardrail ragQueryGuardrail) { }

  /** @param quotaRegistry control de cuotas diarias por alumno y función
   * @param auditRepository repositorio de auditoría, o {@code null}
   * @param metrics métricas de resultado por curso (#4051)
   * @param mentionLog registro persistente de menciones (#4049), o {@code null}
   * @param inFlightWait tope de espera por el mismo mensaje en proceso (#6686)
   * @param finance recorrido monetario opt-in, o null en fixtures */
  public record UsageTracking(
      QuotaRegistry quotaRegistry,
      AuditLoggingPort auditRepository,
      AgentMentionMetrics metrics,
      AgentMentionLogPort mentionLog,
      Duration inFlightWait,
      ProtectedMentionExecutor finance) {
    /** Compatibilidad sin activación financiera.
     * @param quota cuotas
     * @param audit auditoría
     * @param meters métricas
     * @param log registro
     * @param wait espera */
    public UsageTracking(QuotaRegistry quota, AuditLoggingPort audit, AgentMentionMetrics meters,
        AgentMentionLogPort log, Duration wait) {
      this(quota, audit, meters, log, wait, null);
    }
    /** Sin registro de métricas cuenta en uno nulo; sin espera, la default. */
    public UsageTracking {
      metrics = Objects.requireNonNullElseGet(metrics, AgentMentionMetrics::new);
      inFlightWait = Objects.requireNonNullElse(inFlightWait, DEFAULT_IN_FLIGHT_WAIT);
    }

    /** @param quotaRegistryParam control de cuotas diarias por alumno y función
     * @param auditRepositoryParam repositorio de auditoría, o {@code null}
     * @param metricsParam métricas de resultado por curso
     * @param mentionLogParam registro persistente de menciones, o {@code null} */
    public UsageTracking(
        QuotaRegistry quotaRegistryParam,
        AuditLoggingPort auditRepositoryParam,
        AgentMentionMetrics metricsParam,
        AgentMentionLogPort mentionLogParam) {
      this(quotaRegistryParam, auditRepositoryParam, metricsParam, mentionLogParam, null);
    }

    /** @param quotaRegistryParam control de cuotas diarias por alumno y función
     * @param auditRepositoryParam repositorio de auditoría, o {@code null} */
    public UsageTracking(
        QuotaRegistry quotaRegistryParam, AuditLoggingPort auditRepositoryParam) {
      this(quotaRegistryParam, auditRepositoryParam, null, null, null);
    }
  }

  /** @param retrievalParam RAG por cohorte y contexto con la SupportPolicy
   * @param modelInvocationServiceParam invocación al modelo vía AI Gateway
   * @param moderationDecisionUseCaseParam moderación previa síncrona
   * @param usageTracking cuotas, auditoría, métricas y registro
   * @param guardrails guardarraíles de auto-mención y validación de consulta
   * @param modelTimeoutMs timeout de invocación al modelo, en milisegundos */
  @Autowired
  public AgentMentionService(
      Retrieval retrievalParam,
      ModelInvocationService modelInvocationServiceParam,
      ModerationDecisionUseCase moderationDecisionUseCaseParam,
      UsageTracking usageTracking,
      Guardrails guardrails,
      @Value("${llm.tutor.invocation-timeout-ms:8000}") long modelTimeoutMs) {
    this.retrieval = retrievalParam;
    this.modelInvocationService = modelInvocationServiceParam;
    this.moderationDecisionUseCase = moderationDecisionUseCaseParam;
    this.quotaRegistry = usageTracking.quotaRegistry();
    this.selfMentionSanitizer = guardrails.selfMentionSanitizer();
    this.ragQueryGuardrail = guardrails.ragQueryGuardrail();
    this.auditRepository = usageTracking.auditRepository();
    this.metrics = usageTracking.metrics();
    this.mentionLog = usageTracking.mentionLog();
    this.execution = new MentionExecution(usageTracking);
    this.modelTimeout = Duration.ofMillis(modelTimeoutMs);
  }

  /** Inyecta la resolución real; los fixtures sin ella heredan del Tutor.
   * @param selectionParam resolución del modelo del agente */
  @Autowired(required = false)
  public void setAgentModelSelection(AgentModelSelection selectionParam) {
    if (selectionParam != null) {
      this.agentModelSelection = selectionParam;
    }
  }

  /** Modo conversacional: sin respaldo en el material, el agente charla,
   * rechaza con amabilidad lo ajeno al curso u orienta con un aviso de que no
   * sale del material, en vez de la abstención fija.
   * @param enabled {@code llm.agent.conversational.enabled} */
  @Autowired
  public void setConversational(@Value("${llm.agent.conversational.enabled:true}") boolean enabled) {
    this.conversational = enabled;
  }

  /** @param ragQueryServiceParam recuperación de contexto RAG aislada
   * @param modelInvocationServiceParam invocación al modelo vía AI Gateway
   * @param moderationDecisionUseCaseParam moderación previa síncrona
   * @param usageTracking cuotas, auditoría, métricas y registro
   * @param guardrails guardarraíles de auto-mención y validación de consulta
   * @param modelTimeoutMs timeout de invocación al modelo, en milisegundos */
  public AgentMentionService(
      RagQueryService ragQueryServiceParam,
      ModelInvocationService modelInvocationServiceParam,
      ModerationDecisionUseCase moderationDecisionUseCaseParam,
      UsageTracking usageTracking,
      Guardrails guardrails,
      long modelTimeoutMs) {
    // Sin SupportPolicy: usa el umbral propio de RagQueryService (tests).
    this(
        new Retrieval(ragQueryServiceParam, null),
        modelInvocationServiceParam,
        moderationDecisionUseCaseParam,
        usageTracking,
        guardrails,
        modelTimeoutMs);
  }

  /** @param ragQueryServiceParam recuperación RAG
   * @param modelInvocationServiceParam invocación al modelo
   * @param moderationDecisionUseCaseParam decisión de moderación
   * @param quotaRegistryParam registro de cuotas
   * @param selfMentionSanitizerParam sanitizador de automenciones
   * @param ragQueryGuardrailParam guardarraíl de consultas */
  public AgentMentionService(
      RagQueryService ragQueryServiceParam,
      ModelInvocationService modelInvocationServiceParam,
      ModerationDecisionUseCase moderationDecisionUseCaseParam,
      QuotaRegistry quotaRegistryParam,
      AgentSelfMentionSanitizer selfMentionSanitizerParam,
      RagQueryGuardrail ragQueryGuardrailParam) {
    this(
        ragQueryServiceParam,
        modelInvocationServiceParam,
        moderationDecisionUseCaseParam,
        new UsageTracking(quotaRegistryParam, null),
        new Guardrails(selfMentionSanitizerParam, ragQueryGuardrailParam),
        DEFAULT_MODEL_TIMEOUT_MS);
  }

  /** Procesa la mención una sola vez por {@code message_id} (#6686): la
   * reserva, la procesa y guarda el resultado; un reintento recibe ese
   * resultado sin RAG, cuota ni modelo, y uno simultáneo lo espera (o 409).
   * @param request datos de la mención (texto, cohorte, alumno, hilo)
   * @param actor identidad del actor, para auditoría (puede ser {@code null})
   * @return respuesta generada, repetida, de abstención o de bloqueo */
  public Optional<Response> processMention(Request request, CallerIdentity actor) {
    return execution.run(request, actor, modelTimeout.multipliedBy(2),
        entry(AgentMentionLogPort.PROCESSING, request, actor, null, List.of()),
        () -> process(request, actor));
  }

  /** Resultado ya guardado de la mención, sin esperar ni procesar: deja que
   * el controlador conteste un reintento antes del anti-bucle.
   * @param request mención recibida
   * @return la respuesta de la primera vez, o vacía si no hay una repetible */
  public Optional<Response> storedResult(Request request) {
    return execution.stored(request, null);
  }

  /** @param request mención
   * @return si la cohorte exige validar también una exención docente */
  public boolean requiresBudgetIdentity(Request request) {
    return execution.controls(request);
  }

  /** @param request mención
   * @param actor identidad autenticada antes del replay
   * @return resultado original */
  public Optional<Response> storedResult(Request request, CallerIdentity actor) {
    return execution.stored(request, actor);
  }

  /** Procesa la mención al agente una vez validado el remitente y el hilo:
   * guardarraíles de entrada, cuota, recuperación RAG por cohorte, abstención
   * si no hay fuentes, generación, sanitización de auto-mención y moderación.
   * @param request datos de la mención (texto, cohorte, alumno, hilo)
   * @param actor identidad del actor, para auditoría (puede ser {@code null})
   * @return respuesta generada (o de abstención/bloqueo), siempre presente */
  private Optional<Response> process(Request request, CallerIdentity actor) {
    // 1. Guardarraíles de entrada anti-jailbreak (CA4, T5) — se evalúa antes
    //    de descontar cuota
    if (inputGuard.isJailbreak(request.text())) {
      LOG.warn(
          "Jailbreak detectado en mención de alumno '{}': abortando antes de RAG/LLM.",
          request.studentId());
      finish(AgentMentionMetrics.Outcome.GUARDRAIL_BLOCKED, request, actor, null, List.of());
      throw new CodedException(
          CatalogCodes.LLM_AGENT_GUARDRAIL_BLOCKED, "Intento de manipulación bloqueado");
    }

    if (ragQueryGuardrail != null) {
      var guardrailResult = ragQueryGuardrail.validate(request.text(), request.studentId());
      if (!guardrailResult.valid()) {
        LOG.warn("Guardarraíl RAG activado en mención: status='{}'", guardrailResult.status());
        finish(AgentMentionMetrics.Outcome.GUARDRAIL_BLOCKED, request, actor, null, List.of());
        throw new CodedException(
            CatalogCodes.LLM_AGENT_GUARDRAIL_BLOCKED, guardrailResult.userMessage());
      }
    }

    // 2. Cuota diaria (CA5, T5): se verifica antes del RAG y se descuenta solo
    //    si se va a invocar al modelo; una abstención no gasta cuota (#4044)
    consumeQuota(request, actor, false);

    // 3. Recuperación RAG aislada estrictamente por cohorte (CA1, T2)
    Retrieved retrieved = retrieval.retrieve(request);
    List<DocumentChunk> chunks = retrieved.evidence();

    // 4. Con el modo conversacional el agente charla como un ayudante de
    //    cátedra, con o sin respaldo; sin él, abstención explícita si no hay
    //    respaldo suficiente (CA2, T3)
    if (conversational) {
      return converse(request, actor, chunks, retrieved.nearby());
    }
    if (chunks.isEmpty()) {
      return abstain(request, actor);
    }
    consumeQuota(request, actor, true);

    // 5. Extracción de citas (documento, página, extracto). Se agrupa por
    //    página: una sola cita por (documento, página), con el fragmento de
    //    mayor similitud y un extracto de prosa en lugar de la tabla cruda.
    List<Citation> citations = AgentCitationBuilder.build(chunks, request.text(), metrics);

    // 6. Generación con LLM fundamentada en las fuentes, para un lugar público
    // 7. Sanitización de auto-mención (LLM-S18-H02 · CA3 / T2) y largo de la
    // respuesta: se acota antes de moderar, que es lo que se publica.
    String userPrompt =
        AgentPromptBuilder.userPrompt(citations, request.context().background(), request.text());
    String sanitizedReply = AgentAnswerLength.shorten(
        generate(request, actor, AgentPromptBuilder.SYSTEM_PROMPT, userPrompt),
        AgentMentionLimits.ANSWER_MAX_CHARS);

    // 8. Interceptor síncrono de moderación previa (CA3, Escenario 3, T4)
    return moderated(request, actor, sanitizedReply, citations);
  }

  /** Abstención explícita (BLOCKED_NO_SOURCE), sin invocar al modelo.
   * @param request mención sin respaldo
   * @param actor identidad del actor, o {@code null}
   * @return el mensaje fijo de abstención */
  private Optional<Response> abstain(Request request, CallerIdentity actor) {
    LOG.info(
        "Abstención explícita (BLOCKED_NO_SOURCE) para consulta en cohorte '{}': 0 tokens LLM"
            + " consumidos.",
        request.cohortId());
    finish(AgentMentionMetrics.Outcome.ABSTAINED, request, actor, null, List.of());
    return Optional.of(new Response(ABSTENTION_MESSAGE, List.of(), STATUS_BLOCKED_NO_SOURCE));
  }

  /** Modo conversacional: responde con el material si lo respalda, con lo que
   * sabe sobre un tema del curso (con el aviso), charla o rechaza con
   * amabilidad lo ajeno al curso. Solo una respuesta del material lleva citas;
   * gasta cuota y pasa por la moderación como toda respuesta.
   * @param request mención
   * @param actor identidad del actor, o {@code null}
   * @param evidence fragmentos que respaldan la mención (vacía sin respaldo)
   * @param nearby fragmentos cercanos que no alcanzaron el respaldo
   * @return la respuesta moderada, o la abstención si el modelo no dijo nada */
  private Optional<Response> converse(Request request, CallerIdentity actor,
      List<DocumentChunk> evidence, List<DocumentChunk> nearby) {
    consumeQuota(request, actor, true);
    boolean supported = !evidence.isEmpty();
    List<Citation> material = supported
        ? AgentCitationBuilder.build(evidence, request.text(), metrics)
        : nearby.stream().limit(NEARBY_MAX).map(Citation::of).toList();
    String userPrompt = AgentPromptBuilder.conversationalUserPrompt(
        material, supported, request.context().background(), request.text());
    AgentReply.Parsed parsed = AgentReply.parse(
        generate(request, actor, AgentPromptBuilder.CONVERSATIONAL_SYSTEM_PROMPT, userPrompt),
        supported);
    if (parsed.text().isBlank()) {
      return abstain(request, actor);
    }
    String body = fit(request, actor, parsed.text(),
        AgentReply.bodyBudget(parsed.kind(), AgentMentionLimits.ANSWER_MAX_CHARS));
    LOG.info("Mención respondida como {} en la cohorte '{}'.", parsed.kind(), request.cohortId());
    return moderated(request, actor, AgentReply.publishable(parsed.kind(), body),
        parsed.kind() == AgentReply.Kind.MATERIAL ? material : List.of());
  }

  /** Controla el largo antes de publicar: si la respuesta no entra, le pide al
   * modelo que la condense y solo si igual no entra la corta en una oración.
   * @param request mención
   * @param actor identidad del actor, o {@code null}
   * @param reply respuesta del modelo, sin etiquetas
   * @param maxChars largo máximo
   * @return la respuesta dentro del largo */
  private String fit(Request request, CallerIdentity actor, String reply, int maxChars) {
    if (reply.length() <= maxChars) {
      return reply;
    }
    String condensed = AgentReply.clean(generate(request, actor,
        AgentPromptBuilder.condenseSystemPrompt(maxChars),
        AgentPromptBuilder.condenseUserPrompt(reply)));
    LOG.info("Respuesta del agente de {} caracteres condensada a {} (máximo {}).",
        reply.length(), condensed.length(), maxChars);
    return AgentAnswerLength.shorten(condensed.isBlank() ? reply : condensed, maxChars);
  }

  // Invoca al modelo y saca las auto-menciones al @agente de lo que devuelve.
  private String generate(
      Request request, CallerIdentity actor, String systemPrompt, String userPrompt) {
    ModelFunction modelFunction = agentModelSelection.functionFor(request.cohortUuid());
    var modelResult =
        AiCallScope.with(
            AiCallAttribution.lenient(
                AiCallDomain.AGENT, request.cohortId(), request.studentId()),
            () ->
                modelInvocationService.invokeWithActor(
                    modelFunction, systemPrompt, userPrompt, modelTimeout, actor));
    String reply = modelResult != null ? modelResult.text() : "";
    return selfMentionSanitizer != null ? selfMentionSanitizer.sanitizeText(reply) : reply;
  }

  /** Moderación previa síncrona: solo un ALLOW se publica (#4045).
   * @param request mención
   * @param actor identidad del actor, o {@code null}
   * @param sanitizedReply respuesta ya acotada, que es lo que se publica
   * @param citations fuentes de la respuesta
   * @return la respuesta, o el mensaje de bloqueo o de retención */
  private Optional<Response> moderated(
      Request request, CallerIdentity actor, String sanitizedReply, List<Citation> citations) {
    ModerationDecisionCommand modCommand =
        new ModerationDecisionCommand(
            "agent-" + request.messageId(),
            request.cohortId(),
            "system",
            sanitizedReply,
            Map.of("source", "agent-mention"));
    ModerationDecision decision = ProviderCostScope.with(null, () -> moderationDecisionUseCase.decide(modCommand));

    if (decision.getDecision() == ModerationDecisionEnum.BLOCK) {
      LOG.warn(
          "Respuesta generada por el agente BLOQUEADA por moderación para mensaje '{}'.",
          request.messageId());
      recordAuditIfAvailable(
          "agent.mention.moderation.blocked", request, actor, decision.getReasonCode());
      finish(AgentMentionMetrics.Outcome.MODERATION_BLOCKED, request, actor, null, List.of());
      return Optional.of(new Response(MODERATION_BLOCKED_MESSAGE, List.of(), STATUS_BLOCKED));
    }
    if (decision.getDecision() != ModerationDecisionEnum.ALLOW) {
      // PENDING/PENDING_REVIEW: sin ALLOW no se publica (#4045)
      LOG.warn(
          "Respuesta del agente RETENIDA: la moderación devolvió {} para el mensaje '{}'.",
          decision.getDecision(),
          request.messageId());
      recordAuditIfAvailable(
          "agent.mention.moderation.held", request, actor, decision.getReasonCode());
      finish(AgentMentionMetrics.Outcome.MODERATION_HELD, request, actor, null, List.of());
      return Optional.of(new Response(MODERATION_HELD_MESSAGE, List.of(), STATUS_BLOCKED));
    }

    recordAuditIfAvailable("agent.mention.answered", request, actor, "OK");
    finish(AgentMentionMetrics.Outcome.ANSWERED, request, actor, sanitizedReply, citations);

    return Optional.of(new Response(sanitizedReply, citations, STATUS_OK));
  }

  /** Verifica (sin descontar) o descuenta la cuota diaria del agente, y cuenta
   * el corte por cuota en las métricas.
   * @param request mención con el alumno y la cohorte
   * @param actor identidad del actor, para el registro
   * @param consume {@code true} para descontar, {@code false} para verificar */
  private void consumeQuota(Request request, CallerIdentity actor, boolean consume) {
    try {
      if (consume) {
        quotaRegistry.consume(QuotaRegistry.FUNCTION_AGENT, request.studentId());
      } else {
        quotaRegistry.ensureAvailable(QuotaRegistry.FUNCTION_AGENT, request.studentId());
      }
    } catch (QuotaExceededException exceeded) {
      finish(AgentMentionMetrics.Outcome.QUOTA_EXCEEDED, request, actor, null, List.of());
      throw exceeded;
    }
  }

  /** Registra una mención descartada antes de llegar a este servicio (hoy
   * solo el bucle; rol y curso sin agente no se guardan, #6684), sin
   * contarla de nuevo en las métricas.
   * @param request mención descartada
   * @param actor identidad del actor, o {@code null}
   * @param outcome motivo del descarte */
  public void logDiscarded(Request request, CallerIdentity actor, AgentMentionMetrics.Outcome outcome) {
    persist(outcome, request, actor, null, List.of());
  }

  /** Cierra la mención: la cuenta en las métricas y la registra (#4049, #4051).
   * @param outcome resultado
   * @param request mención
   * @param actor identidad del actor, o {@code null}
   * @param replyText respuesta publicada, solo si fue respondida
   * @param citations citas de la respuesta publicada */
  private void finish(
      AgentMentionMetrics.Outcome outcome,
      Request request,
      CallerIdentity actor,
      String replyText,
      List<Citation> citations) {
    metrics.recordOutcome(outcome, request.cohortId());
    persist(outcome, request, actor, replyText, citations);
  }

  private void persist(
      AgentMentionMetrics.Outcome outcome,
      Request request,
      CallerIdentity actor,
      String replyText,
      List<Citation> citations) {
    if (mentionLog == null) {
      return;
    }
    var result = entry(outcome.tag(), request, actor, replyText, citations);
    if (execution.record(result)) {
      return;
    }
    try {
      mentionLog.record(result);
    } catch (RuntimeException e) {
      // El registro no debe tumbar la mención: se avisa y se sigue.
      LOG.warn("No se pudo registrar la mención al agente: {}", e.getMessage());
    }
  }

  private static AgentMentionLogPort.Entry entry(
      String outcome,
      Request request,
      CallerIdentity actor,
      String replyText,
      List<Citation> citations) {
    return new AgentMentionLogPort.Entry(
        new AgentMentionLogPort.Mention(
            request.messageId(),
            request.cohortUuid(),
            request.threadId(),
            request.senderRole(),
            actor != null ? actor.delegatedUserId() : null,
            request.text(),
            new AgentMentionLogPort.Place(request.context().source().storedValue(),
                request.context().type(), request.context().id(), request.context().triggerMessageId())),
        outcome,
        replyText,
        citations.stream()
            .map(c -> new AgentMentionLogPort.Citation(
                c.documentId(), c.documentName(), c.pageNumber(), c.chunkIndex(), c.excerpt(),
                c.pageType(), c.similarity()))
            .toList(),
        actor != null ? actor.requestId() : null,
        actor != null ? actor.traceparent() : null);
  }

  private void recordAuditIfAvailable(
      String action, Request request, CallerIdentity actor, String detail) {
    if (auditRepository != null && actor != null) {
      try {
        auditRepository.record(
            action,
            "agent-mention",
            UUID.randomUUID(),
            actor,
            "{\"messageId\":\""
                + request.messageId()
                + "\",\"cohortId\":\""
                + request.cohortId()
                + "\",\"detail\":\""
                + detail
                + "\"}");
      } catch (Exception e) {
        LOG.warn("No se pudo registrar auditoría de mención: {}", e.getMessage());
      }
    }
  }

  public record Request(
      String messageId,
      String cohortId,
      String threadId,
      String senderRole,
      String studentId,
      String text,
      MentionContext context) {
    /** Sin contexto: llegó por HTTP desde chat. */
    public Request {
      context = Objects.requireNonNullElse(context, MentionContext.NONE);
    }

    /** @param messageIdParam id del mensaje (idempotencia)
     * @param cohortIdParam cohorte
     * @param threadIdParam hilo
     * @param senderRoleParam rol declarado
     * @param studentIdParam remitente
     * @param textParam texto de la mención */
    public Request(String messageIdParam, String cohortIdParam, String threadIdParam,
        String senderRoleParam, String studentIdParam, String textParam) {
      this(messageIdParam, cohortIdParam, threadIdParam, senderRoleParam, studentIdParam, textParam,
          MentionContext.NONE);
    }

    /** @return {@link #cohortId} parseado como UUID, o un UUID determinístico */
    public UUID cohortUuid() {
      if (cohortId == null) {
        return null;
      }
      try {
        return UUID.fromString(cohortId);
      } catch (IllegalArgumentException e) {
        return UUID.nameUUIDFromBytes(cohortId.getBytes(StandardCharsets.UTF_8));
      }
    }
  }

  public record Response(String replyText, List<Citation> citations, String status) {
    /** Normaliza {@code citations} nulo a lista vacía. */
    public Response {
      if (citations == null) {
        citations = List.of();
      }
    }
  }

  public record Citation(
      UUID documentId,
      String documentName,
      int pageNumber,
      Integer chunkIndex,
      String excerpt,
      String pageType,
      Double similarity) {

    /** Compatibilidad con citas persistidas antes de enriquecer el registro.
     * @param documentIdParam documento citado
     * @param documentNameParam nombre del documento
     * @param pageNumberParam página del documento
     * @param chunkIndexParam índice del fragmento en la página
     * @param excerptParam extracto citado */
    public Citation(
        UUID documentIdParam,
        String documentNameParam,
        int pageNumberParam,
        Integer chunkIndexParam,
        String excerptParam) {
      this(documentIdParam, documentNameParam, pageNumberParam, chunkIndexParam, excerptParam,
          null, null);
    }

    /** @param documentNameParam documento citado
     * @param page página
     * @param excerptParam extracto */
    public Citation(String documentNameParam, int page, String excerptParam) {
      this(null, documentNameParam, page, null, excerptParam, null, null);
    }

    /** @param chunk fragmento recuperado
     * @return su cita, con un nombre genérico si el documento no tiene */
    static Citation of(DocumentChunk chunk) {
      String docName =
          chunk.documentName() != null ? chunk.documentName() : "Documento de la cátedra";
      return new Citation(chunk.documentId(), docName, chunk.pageNumber(), chunk.chunkIndex(),
          chunk.contentText());
    }
  }
}
