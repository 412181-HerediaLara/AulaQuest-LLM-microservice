package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.BiFunction;
import java.util.stream.Stream;

/** {@link HttpStreamTransport} over the JDK client: cancelling the control
 * cancels the exchange and closes the connection, which also unblocks a reader
 * waiting for the next line. */
public final class JdkHttpStreamTransport implements HttpStreamTransport {
  /** First status code treated as success. */
  private static final int SUCCESS_LOWER = 200;
  /** First status code above the success range. */
  private static final int SUCCESS_UPPER = 300;
  /** Most of an error body that is read to classify the failure. */
  private static final int ERROR_BODY_LIMIT = 16_384;

  /** HTTP client that sends the streaming calls. */
  private final HttpClient client;
  /** Builds the failure for a non-success status and its body. */
  private final BiFunction<Integer, String, RuntimeException> errorMapper;
  /** Message of the failure when the provider cannot be reached. */
  private final String connectionMessage;

  /** @param clientParam HTTP client
   * @param errorMapperParam builds the failure for a non-2xx status and its body
   * @param connectionMessageParam message of the failure when the provider cannot
   *     be reached */
  public JdkHttpStreamTransport(HttpClient clientParam,
      BiFunction<Integer, String, RuntimeException> errorMapperParam, String connectionMessageParam) {
    this.client = clientParam;
    this.errorMapper = errorMapperParam;
    this.connectionMessage = connectionMessageParam;
  }

  // The connection is closed by whoever closes the returned stream (onClose) or by
  // aborting the control.
  @Override
  public Stream<String> open(HttpRequest request, StreamControl control) {
    CompletableFuture<HttpResponse<InputStream>> future =
        client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
    control.attach(() -> future.cancel(true));
    HttpResponse<InputStream> response = await(future, control);
    control.attach(() -> {
      future.cancel(true);
      close(response.body());
    });
    if (response.statusCode() < SUCCESS_LOWER || response.statusCode() >= SUCCESS_UPPER) {
      throw errorMapper.apply(response.statusCode(), errorBody(response.body()));
    }
    return lines(response.body());
  }

  // The lines own the body: closing them closes the connection.
  private static Stream<String> lines(InputStream body) {
    return new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8)).lines()
        .onClose(() -> close(body));
  }

  private HttpResponse<InputStream> await(CompletableFuture<HttpResponse<InputStream>> future,
      StreamControl control) {
    try {
      return future.get();
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      control.throwIfStopped();
      throw new ProviderException("PROVIDER_CONNECTION_FAILED", connectionMessage, interrupted);
    } catch (ExecutionException | CancellationException failed) {
      control.throwIfStopped();
      throw new ProviderException("PROVIDER_CONNECTION_FAILED", connectionMessage, failed);
    }
  }

  private static String errorBody(InputStream body) {
    try (body) {
      return new String(body.readNBytes(ERROR_BODY_LIMIT), StandardCharsets.UTF_8);
    } catch (IOException unreadable) {
      return "";
    }
  }

  private static void close(InputStream body) {
    try {
      body.close();
    } catch (IOException ignored) {
      // The connection is going away anyway.
    }
  }
}
