package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Function;
import java.util.stream.Stream;

/** Runs one streamed provider call: opens it, enforces the remaining deadline,
 * feeds every event to the provider parser and returns the assembled reply. */
public final class SseStreaming {
  private SseStreaming() { }

  /** Provider specific reading of the events of a stream. */
  public interface EventParser {
    /** @param event the event name, or {@code null}
     * @param data the event payload
     * @param assembler receives the decoded pieces
     * @throws IOException if the payload is malformed or is a provider error */
    void parse(String event, String data, ReplyAssembler assembler) throws IOException;

    /** Called once after the last event, before the reply is built.
     * @param assembler what was received
     * @throws IOException to reject an answer that ended in an invalid state */
    default void complete(ReplyAssembler assembler) throws IOException {
      // nothing to verify by default
    }
  }

  /** The failure a streamed call ends with: a cancel or an expired deadline
   * goes up as is, so the caller can tell it apart; anything else is
   * translated by the adapter.
   * @param failure what the call threw
   * @param translate the adapter's translation of a provider failure
   * @return the exception to throw */
  public static RuntimeException failure(Exception failure,
      Function<Exception, ? extends RuntimeException> translate) {
    if (failure instanceof StreamCancelledException
        || failure instanceof InvocationDeadlineExceededException) {
      return (RuntimeException) failure;
    }
    return translate.apply(failure);
  }

  /** Where a stream goes.
   * @param transport opens the HTTP call
   * @param request the streaming request
   * @param deadline time left, already validated as positive by the caller */
  public record Target(HttpStreamTransport transport, HttpRequest request, Duration deadline) { }

  /** @param target transport, request and deadline of the call
   * @param control cancellation state
   * @param listener receives text, tool calls and usage
   * @param parser provider specific event reader
   * @return the assembled reply
   * @throws IOException a failure reading the stream */
  public static ProviderReply run(Target target, StreamControl control, ProviderStreamListener listener,
      EventParser parser) throws IOException {
    HttpStreamTransport transport = target.transport();
    HttpRequest request = target.request();
    Duration deadline = target.deadline();
    ReplyAssembler assembler = new ReplyAssembler(listener);
    ScheduledFuture<?> watchdog = control.expireAfter(deadline);
    try {
      control.throwIfStopped();
      try (Stream<String> lines = transport.open(request, control)) {
        SseReader.read(lines, control, (event, data) -> parser.parse(event, data, assembler));
      }
      parser.complete(assembler);
      return assembler.build();
    } finally {
      watchdog.cancel(false);
    }
  }
}
