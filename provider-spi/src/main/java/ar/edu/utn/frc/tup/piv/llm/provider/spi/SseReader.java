package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.stream.Stream;

/** Splits the lines of a server-sent-event response into events. */
public final class SseReader {
  /** Prefix of the event name line. */
  private static final String EVENT_FIELD = "event:";
  /** Prefix of a data line. */
  private static final String DATA_FIELD = "data:";

  private SseReader() { }

  /** Reads until the lines end, dispatching every event.
   * @param lines response lines
   * @param control cancellation and deadline state, checked between lines
   * @param handler receiver of each event
   * @throws IOException what the handler throws, or the stop signal */
  public static void read(Stream<String> lines, StreamControl control, SseEventHandler handler) throws IOException {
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
  private static final class PendingEvent {
    /** Name from the last {@code event:} line, empty when none. */
    private String event = "";
    /** Data lines seen so far. */
    private final List<String> data = new ArrayList<>();

    void accept(String line) {
      if (line.startsWith(EVENT_FIELD)) {
        event = line.substring(EVENT_FIELD.length()).strip();
      } else if (line.startsWith(DATA_FIELD)) {
        String value = line.substring(DATA_FIELD.length());
        data.add(value.startsWith(" ") ? value.substring(1) : value);
      }
    }

    void dispatch(SseEventHandler handler) throws IOException {
      if (!data.isEmpty()) {
        handler.handle(event.isEmpty() ? null : event, String.join("\n", data));
      }
      event = "";
      data.clear();
    }
  }
}
