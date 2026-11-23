package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCallMarkupEvents;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/** Counts the tool calls that a model leaked as plain text, as reported by the
 * provider adapters through {@link ToolCallMarkupEvents}. */
@Component
public class ToolCallMarkupMetrics {
  /** Counter name, following the {@code <area>_<what>_total} convention. */
  public static final String METRIC = "llm_tool_call_markup_total";

  /** Registry the counter is registered in. */
  private final MeterRegistry meters;
  /** The sink handed to the adapters, kept to unregister only our own. */
  private final Consumer<ToolCallMarkupEvents.Event> sink = this::record;

  /** @param metersParam registry of the application */
  public ToolCallMarkupMetrics(MeterRegistry metersParam) {
    this.meters = metersParam;
    ToolCallMarkupEvents.register(sink);
  }

  /** @param event detection reported by a provider adapter */
  void record(ToolCallMarkupEvents.Event event) {
    Counter.builder(METRIC)
        .description("Tool calls returned as text markup instead of tool_calls")
        .tag("provider", tag(event.provider()))
        .tag("model", tag(event.model()))
        .tag("dialect", tag(event.dialect()))
        .tag("outcome", event.outcome().name().toLowerCase(Locale.ROOT))
        .register(meters)
        .increment();
  }

  private static String tag(String value) {
    return value == null || value.isBlank() ? "unknown" : value;
  }
}
