package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.io.UncheckedIOException;
import java.util.Iterator;
import java.util.stream.Stream;

/** Splits the lines of a server-sent-event response into events. */
@SuppressWarnings({"PMD.CommentSize", "PMD.SignatureDeclareThrowsException"})
public final class SseReader {
  /** Prefix of the event name line. */
  private static final String EVENT_FIELD = "event:";
  /** Prefix of a data line. */
  private static final String DATA_FIELD = "data:";

  private SseReader() { }

  /** Reads until the lines end, dispatching every event; checks the control between lines.
   * @param lines response lines
   * @param control cancellation and deadline state
   * @param handler receiver of each event
   * @throws Exception whatever the handler throws, or the stop signal of the control */
  public static void read(Stream<String> lines, StreamControl control, SseEventHandler handler) throws Exception {
    PendingEvent pending = new PendingEvent();
    try {
      Iterator<String> iterator = lines.iterator();
      while (iterator.hasNext()) {
        control.throwIfStopped();
        String line = iterator.next();
        if (line.isEmpty()) {
          pending.dispatch(handler);
        } else {
          pending.accept(line);
        }
      }
      control.throwIfStopped();
    } catch (UncheckedIOException closed) {
      // Aborting the HTTP call surfaces here as an I/O error: report the real reason.
      control.throwIfStopped();
      throw closed;
    }
    pending.dispatch(handler);
  }

  /** The event being read: its name and the data lines seen so far. */
  @SuppressWarnings("PMD.AvoidStringBufferField")
  private static final class PendingEvent {
    /** Name from the last {@code event:} line, empty when none. */
    private String event = "";
    /** Data lines joined with a line feed. */
    private final StringBuilder data = new StringBuilder();
    /** Whether any data line was seen. */
    private boolean hasData;

    void accept(String line) {
      if (line.startsWith(EVENT_FIELD)) {
        event = line.substring(EVENT_FIELD.length()).strip();
      } else if (line.startsWith(DATA_FIELD)) {
        String value = line.substring(DATA_FIELD.length());
        if (hasData) {
          data.append('\n');
        }
        data.append(value.startsWith(" ") ? value.substring(1) : value);
        hasData = true;
      }
    }

    void dispatch(SseEventHandler handler) throws Exception {
      if (hasData) {
        handler.handle(event.isEmpty() ? null : event, data.toString());
      }
      event = "";
      data.setLength(0);
      hasData = false;
    }
  }
}
