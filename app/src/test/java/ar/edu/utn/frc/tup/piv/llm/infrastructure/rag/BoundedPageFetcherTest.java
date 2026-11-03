package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagErrorClassifier;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class BoundedPageFetcherTest {
  @Test
  void truncatedSuccessfulResponseIsTransient() throws Exception {
    try (ServerSocket server = new ServerSocket(0)) {
      CompletableFuture<Void> response = CompletableFuture.runAsync(() -> {
        try (var socket = server.accept()) {
          socket.getInputStream().readNBytes(1);
          socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n"
              + "Connection: close\r\n\r\nshort").getBytes(StandardCharsets.US_ASCII));
        } catch (Exception failure) {
          throw new IllegalStateException(failure);
        }
      });
      BoundedPageFetcher fetcher = new BoundedPageFetcher(3000, 1024);
      Throwable failure = catchThrowable(() -> fetcher.get("http://localhost:" + server.getLocalPort(), 3000));
      response.join();
      assertThat(failure).isInstanceOf(HtmlExtractionException.class);
      assertThat(new RagErrorClassifier().isTransient(failure)).isTrue();
    }
  }
}
