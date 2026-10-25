package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.MDC;

/** Explicit context crossing a thread boundary; moderation is institutional. */
public final class ModerationExecutionContext {
  private ModerationExecutionContext() { }

  /** @param <T> result type
   * @param body task
   * @return task retaining correlation and attribution, without a student payer */
  public static <T> Supplier<T> capture(Supplier<T> body) {
    Map<String, String> captured = MDC.getCopyOfContextMap();
    AiCallAttribution current = AiCallScope.current();
    AiCallAttribution moderation = new AiCallAttribution(
        AiCallDomain.MODERATION, current.courseCohortId(), current.userId());
    return () -> {
      Map<String, String> previous = MDC.getCopyOfContextMap();
      TraceContext.restoreMdc(captured);
      try {
        return ProviderCostScope.with(null, () -> AiCallScope.with(moderation, body));
      } finally {
        TraceContext.restoreMdc(previous);
      }
    };
  }
}
