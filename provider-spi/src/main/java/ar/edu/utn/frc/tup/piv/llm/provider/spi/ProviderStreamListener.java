package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.util.function.Consumer;

/** Receives what a provider streams, already normalized. Callbacks arrive on the calling thread, in order. */
@SuppressWarnings("PMD.CommentSize")
public interface ProviderStreamListener {
  /** @param delta next fragment of visible text */
  default void onTextDelta(String delta) {
    // ignored by default
  }

  /** @param call a complete tool call; its arguments are fully received */
  default void onToolCall(ToolCall call) {
    // ignored by default
  }

  /** @param usage the final usage counts, once, before the reply is returned */
  default void onUsage(ProviderReply.ReportedUsage usage) {
    // ignored by default
  }

  /** @param onDelta receiver of the text fragments
   * @return a listener that only forwards text */
  static ProviderStreamListener textOnly(Consumer<String> onDelta) {
    return new ProviderStreamListener() {
      @Override
      public void onTextDelta(String delta) {
        onDelta.accept(delta);
      }
    };
  }
}
