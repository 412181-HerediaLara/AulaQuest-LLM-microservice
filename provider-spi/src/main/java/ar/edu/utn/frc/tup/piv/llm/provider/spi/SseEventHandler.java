package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.io.IOException;

/** Handles one server-sent event. */
@FunctionalInterface
public interface SseEventHandler {
  /** @param event the {@code event:} name, or {@code null} when the stream sends
   *     only data
   * @param data the {@code data:} payload, lines joined with a line feed
   * @throws IOException if the payload cannot be read */
  void handle(String event, String data) throws IOException;
}
