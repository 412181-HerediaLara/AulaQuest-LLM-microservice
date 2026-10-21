package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;

/** Selecciona el protocolo funcional adecuado sin mezclarlo con la generación. */
final class MentionExecution {
  /** Frecuencia histórica de consulta del resultado en proceso. */
  private static final Duration POLL_INTERVAL = Duration.ofMillis(100);
  /** Idempotencia histórica. */
  private final Optional<MentionIdempotency> legacy;
  /** Protocolo financiero opt-in. */
  private final ProtectedMentionExecutor finance;

  MentionExecution(AgentMentionService.UsageTracking usage) {
    finance = usage.finance();
    legacy = Optional.ofNullable(usage.mentionLog()).map(log -> new MentionIdempotency(log,
        new MentionReplay(usage.quotaRegistry(), Clock.systemUTC()), usage.inFlightWait(), POLL_INTERVAL));
  }

  boolean enabled(AgentMentionService.Request request) {
    return finance != null && finance.enabled(request);
  }

  boolean controls(AgentMentionService.Request request) {
    return finance != null && finance.controls(request);
  }

  Optional<AgentMentionService.Response> stored(AgentMentionService.Request request, CallerIdentity actor) {
    if (enabled(request)) {
      return finance.stored(request, actor);
    }
    validateExemption(request, actor);
    return legacy.flatMap(protocol -> protocol.stored(request));
  }

  Optional<AgentMentionService.Response> run(AgentMentionService.Request request, CallerIdentity actor,
      Duration timeout, AgentMentionLogPort.Entry pending, Supplier<Optional<AgentMentionService.Response>> body) {
    if (enabled(request)) {
      return finance.execute(pending, request, actor, timeout, body);
    }
    validateExemption(request, actor);
    return legacy.map(protocol -> protocol.run(request, pending, body)).orElseGet(body);
  }

  boolean record(AgentMentionLogPort.Entry entry) {
    return finance != null && finance.record(entry);
  }

  private void validateExemption(AgentMentionService.Request request, CallerIdentity actor) {
    if (controls(request)) {
      finance.validateActor(request, actor);
    }
  }
}
