package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderStreamListener;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import java.util.function.Supplier;

/** Asks the model adapter to stream the answer instead of waiting for it.
 * @param attempts opens each provider attempt with its own listener and
 *     control; it throws when an earlier attempt already sent data, so a
 *     fallback never repeats or glues text */
public record AssistantStreaming(Supplier<Attempt> attempts) {
  /** One provider attempt of the stream.
   * @param listener receives text deltas, tool calls and the usage
   * @param control cancels the HTTP call of this attempt */
  public record Attempt(ProviderStreamListener listener, StreamControl control) { }

  /** @return the listener and control of a new provider attempt */
  public Attempt begin() {
    return attempts.get();
  }
}
