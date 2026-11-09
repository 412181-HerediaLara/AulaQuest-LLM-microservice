package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.net.http.HttpRequest;
import java.util.stream.Stream;

/** Opens a streaming HTTP call and returns its response lines. Replaceable in tests. */
@FunctionalInterface
@SuppressWarnings("PMD.CommentSize")
public interface HttpStreamTransport {
  /** @param request the request to send
   * @param control registers how to abort the call
   * @return the response lines; closing the stream closes the connection */
  Stream<String> open(HttpRequest request, StreamControl control);
}
