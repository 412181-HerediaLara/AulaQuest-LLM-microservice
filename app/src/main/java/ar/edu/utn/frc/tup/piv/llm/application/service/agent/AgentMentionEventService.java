package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.MentionLoopCircuitBreaker;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

/** Resuelve una mención al agente que llegó por evento (chat o comunidad,
 * aprobado 2026-10-22). Aplica la misma política de admisión que el endpoint
 * HTTP (rol, curso con IA, agente habilitado) más el freno de bucles, y
 * siempre devuelve un resultado: por evento no hay a quién contestarle un
 * error. */
@Service
public class AgentMentionEventService {
  /** Registro de diagnóstico. */
  private static final Logger LOG = LoggerFactory.getLogger(AgentMentionEventService.class);
  /** Rechazos de identidad o membresía: la mención no corresponde. */
  private static final Set<String> NOT_ADMITTED = Set.of(CatalogCodes.LLM_STUDENT_NOT_ACTIVE,
      CatalogCodes.LLM_COURSE_NOT_TEACHER, CatalogCodes.LLM_DELEGATED_IDENTITY_INVALID,
      CatalogCodes.FORBIDDEN);

  /** Resolución de la mención (RAG, modelo, moderación, registro). */
  private final AgentMentionService service;
  /** Política de admisión compartida con el endpoint HTTP. */
  private final MentionAdmissionPolicy admission;
  /** Freno de bucles por lugar. */
  private final MentionLoopCircuitBreaker loopBreaker;
  /** Métricas de menciones. */
  private final AgentMentionMetrics metrics;

  /** @param serviceParam resolución de la mención
   * @param courseAiGuardParam curso con IA
   * @param enablementParam agente habilitado en el curso
   * @param loopBreakerParam freno de bucles
   * @param metricsParam métricas */
  public AgentMentionEventService(
      AgentMentionService serviceParam,
      CourseAiGuard courseAiGuardParam,
      AgentEnablementService enablementParam,
      MentionLoopCircuitBreaker loopBreakerParam,
      AgentMentionMetrics metricsParam) {
    this.service = serviceParam;
    this.admission = new MentionAdmissionPolicy(enablementParam, courseAiGuardParam);
    this.loopBreaker = loopBreakerParam;
    this.metrics = metricsParam;
  }

  /** Resultado de una mención por evento, tal como sale en AGENT_MENTION_RESOLVED. */
  public enum Status {
    /** Respondió con material. */
    ANSWERED,
    /** No encontró material: se abstiene. */
    NO_SOURCE,
    /** La moderación o un guardarraíl frenó la respuesta. */
    BLOCKED,
    /** No corresponde responder: agente apagado, curso sin IA, rol o membresía. */
    DISCARDED,
    /** Cuota agotada. */
    QUOTA_EXCEEDED,
    /** Demasiadas menciones seguidas en el mismo lugar. */
    LOOP_SUSPECTED,
    /** El modelo o una dependencia no está disponible. */
    FAILED
  }

  /** @param status resultado
   * @param replyText respuesta o abstención; {@code null} en los demás casos
   * @param citations fuentes de la respuesta
   * @param retryAfterSeconds segundos de espera con cuota agotada, o {@code null}
   * @param reasonCode motivo seguro de máquina; nunca un mensaje del proveedor */
  public record Resolution(
      Status status, String replyText, List<AgentMentionService.Citation> citations, Long retryAfterSeconds, String reasonCode) {
    /** Compatibilidad para resoluciones sin motivo adicional.
     * @param statusParam resultado
     * @param replyTextParam texto seguro
     * @param citationsParam citas
     * @param retryAfterSecondsParam espera operativa */
    public Resolution(Status statusParam, String replyTextParam,
        List<AgentMentionService.Citation> citationsParam, Long retryAfterSecondsParam) {
      this(statusParam, replyTextParam, citationsParam, retryAfterSecondsParam, null);
    }
    /** Normaliza las citas nulas. */
    public Resolution {
      citations = List.copyOf(Objects.requireNonNullElse(citations, List.of()));
    }

    static Resolution of(Status status) {
      return new Resolution(status, null, List.of(), null);
    }

    static Resolution of(Status status, String reason) {
      return new Resolution(status, null, List.of(), null, reason);
    }
  }

  /** @param request mención, con su request_id como {@code messageId}
   * @param actor servicio que la publicó y alumno o docente que mencionó
   * @return el resultado, siempre presente */
  public Resolution resolve(AgentMentionService.Request request, CallerIdentity actor) {
    metrics.recordReceived(request.cohortId());
    try {
      Optional<Resolution> refused = refusal(request);
      if (refused.isPresent()) {
        return refused.get();
      }
      return answer(request, actor);
    } catch (RuntimeException failure) {
      return fromFailure(request, actor, failure);
    }
  }

  // Rol no admitido, curso sin IA o agente apagado: se descarta sin
  // llamar al modelo.
  private Optional<Resolution> refusal(AgentMentionService.Request request) {
    return switch (admission.decide(request.senderRole(), request.cohortUuid())) {
      case DROP_ROLE -> Optional.of(discard(AgentMentionMetrics.Outcome.DROPPED_ROLE, request));
      case AI_DISABLED -> Optional.of(discard(AgentMentionMetrics.Outcome.AI_DISABLED, request));
      case COURSE_DISABLED -> Optional.of(discard(AgentMentionMetrics.Outcome.COURSE_DISABLED, request));
      case ADMIT -> Optional.empty();
    };
  }

  private Resolution answer(AgentMentionService.Request request, CallerIdentity actor) {
    Optional<AgentMentionService.Response> stored = service.storedResult(request, actor);
    if (stored.isPresent()) {
      return toResolution(stored.get());
    }
    var loop = loopBreaker.evaluateMention(request.threadId());
    if (!loop.allowed()) {
      if (loop.loopSuspected()) {
        metrics.recordLoopSuspected(request.cohortId());
        service.logDiscarded(request, actor, AgentMentionMetrics.Outcome.LOOP_SUSPECTED);
      } else {
        metrics.recordLoopRejected(request.cohortId());
      }
      return Resolution.of(Status.LOOP_SUSPECTED);
    }
    return service.processMention(request, actor)
        .map(AgentMentionEventService::toResolution)
        .orElseGet(() -> Resolution.of(Status.DISCARDED));
  }

  private Resolution fromFailure(
      AgentMentionService.Request request, CallerIdentity actor, RuntimeException failure) {
    if (failure instanceof DataAccessException || failure instanceof TransactionException
        || failure instanceof EconomicFailure economic && economic.reason() == EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE) {
      throw failure;
    }
    if (failure instanceof QuotaExceededException exceeded) {
      long wait = exceeded.getRetryAfterSeconds();
      return new Resolution(Status.QUOTA_EXCEEDED, null, List.of(), wait > 0 ? wait : null, "quota_exceeded");
    }
    if (failure instanceof StudentBudgetRejected rejected) {
      return switch (rejected.code()) {
        case AI_BALANCE_EXHAUSTED -> Resolution.of(Status.QUOTA_EXCEEDED, "ai_balance_exhausted");
        case AI_PRICING_UNAVAILABLE -> Resolution.of(Status.FAILED, "ai_pricing_unavailable");
        case DEPENDENCY_UNAVAILABLE, OPERATION_UNAVAILABLE -> throw rejected;
      };
    }
    if (failure instanceof CodedException coded) {
      if (CatalogCodes.LLM_AGENT_GUARDRAIL_BLOCKED.equals(coded.code())) {
        return Resolution.of(Status.BLOCKED, coded.code());
      }
      if (NOT_ADMITTED.contains(coded.code())) {
        return Resolution.of(Status.DISCARDED, coded.code());
      }
    }
    return failed(request, actor, failure);
  }

  private Resolution discard(AgentMentionMetrics.Outcome outcome, AgentMentionService.Request request) {
    metrics.recordOutcome(outcome, request.cohortId());
    return Resolution.of(Status.DISCARDED, outcome.name().toLowerCase(java.util.Locale.ROOT));
  }

  private Resolution failed(AgentMentionService.Request request, CallerIdentity actor, RuntimeException cause) {
    LOG.warn("La mención {} al agente falló [tipo={}]", request.messageId(), cause.getClass().getSimpleName());
    metrics.recordOutcome(AgentMentionMetrics.Outcome.FAILED, request.cohortId());
    service.logDiscarded(request, actor, AgentMentionMetrics.Outcome.FAILED);
    return Resolution.of(Status.FAILED, "provider_unavailable");
  }

  private static Resolution toResolution(AgentMentionService.Response response) {
    return switch (response.status()) {
      case AgentMentionService.STATUS_OK ->
          new Resolution(Status.ANSWERED, response.replyText(), response.citations(), null);
      case AgentMentionService.STATUS_BLOCKED_NO_SOURCE ->
          new Resolution(Status.NO_SOURCE, response.replyText(), List.of(), null);
      case AgentMentionService.STATUS_BLOCKED -> Resolution.of(Status.BLOCKED);
      default -> {
        // Un estado que no conocemos no se publica como BLOCKED: se avisa como
        // fallo.
        LOG.warn("Estado de mención desconocido '{}'; se publica FAILED", response.status());
        yield Resolution.of(Status.FAILED);
      }
    };
  }
}
