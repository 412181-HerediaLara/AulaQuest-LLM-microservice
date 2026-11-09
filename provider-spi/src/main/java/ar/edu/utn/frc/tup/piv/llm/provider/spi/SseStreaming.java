package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.concurrent.ScheduledFuture;
import java.util.stream.Stream;

/** Runs one streamed provider call: opens it, enforces the remaining deadline, feeds every event to the
 * provider parser and returns the assembled reply. */
@SuppressWarnings({"PMD.CommentSize", "PMD.SignatureDeclareThrowsException"})
public final class SseStreaming {
  private SseStreaming() { }

  /** Provider specific reading of the events of a stream. */
  public interface EventParser {
    /** @param event the event name, or {@code null}
     * @param data the event payload
     * @param assembler receives the decoded pieces
     * @throws Exception if the payload is malformed or is a provider error */
    void parse(String event, String data, ReplyAssembler assembler) throws Exception;

    /** Called once after the last event, before the reply is built.
     * @param assembler what was received
     * @throws Exception to reject an answer that ended in an invalid state */
    default void complete(ReplyAssembler assembler) throws Exception {
      // nothing to verify by default
    }
  }

  /** @param transport opens the HTTP call
   * @param request the streaming request
   * @param deadline time left, already validated as positive by the caller
   * @param control cancellation state
   * @param listener receives text, tool calls and usage
   * @param parser provider specific event reader
   * @return the assembled reply
   * @throws Exception provider failures, {@link StreamCancelledException} or
   * {@link InvocationDeadlineExceededException} */
  public static ProviderReply run(HttpStreamTransport transport, HttpRequest request, Duration deadline,
      StreamControl control, ProviderStreamListener listener, EventParser parser) throws Exception {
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
