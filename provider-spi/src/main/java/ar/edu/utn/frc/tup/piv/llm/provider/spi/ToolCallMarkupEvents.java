package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.util.Objects;
import java.util.function.Consumer;

/** Process-wide channel through which provider adapters report that a model
 * leaked a tool call as plain text. Provider modules carry no metrics library:
 * the application registers one sink (for example a Micrometer counter) and
 * adapters publish to it. Publishing never fails the call. */
public final class ToolCallMarkupEvents {
  /** Receiver of the events; a no-op until the application registers one. */
  private static volatile Consumer<Event> sink = event -> { };

  private ToolCallMarkupEvents() { }

  /** What happened to the leaked markup. */
  public enum Outcome {
    /** The markup was turned into structured tool calls. */
    NORMALIZED,
    /** The markup could not be turned into valid calls; the call fails. */
    UNPARSED
  }

  /** One detection.
   * @param provider provider key of the adapter
   * @param model model id of the request
   * @param dialect markup dialect that was recognised
   * @param outcome what was done with it */
  public record Event(String provider, String model, String dialect, Outcome outcome) { }

  /** @param receiver sink that replaces the current one; {@code null} restores
   *     the no-op sink */
  public static void register(Consumer<Event> receiver) {
    sink = receiver == null ? event -> { } : receiver;
  }

  /** @param event detection to report; a failing sink is ignored */
  public static void publish(Event event) {
    try {
      sink.accept(Objects.requireNonNull(event, "event"));
    } catch (RuntimeException ignored) {
      // Observability must never change the outcome of a provider call.
    }
  }
}
