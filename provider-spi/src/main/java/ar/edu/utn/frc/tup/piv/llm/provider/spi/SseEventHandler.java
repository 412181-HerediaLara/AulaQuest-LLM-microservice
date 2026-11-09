package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** Handles one server-sent event. */
@FunctionalInterface
@SuppressWarnings({"PMD.CommentSize", "PMD.SignatureDeclareThrowsException"})
public interface SseEventHandler {
  /** @param event the {@code event:} name, or {@code null} when the stream sends only data
   * @param data the {@code data:} payload, lines joined with a line feed
   * @throws Exception if the payload cannot be processed */
  void handle(String event, String data) throws Exception;
}
