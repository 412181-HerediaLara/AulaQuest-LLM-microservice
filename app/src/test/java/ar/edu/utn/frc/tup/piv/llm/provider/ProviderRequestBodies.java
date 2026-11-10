package ar.edu.utn.frc.tup.piv.llm.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Flow;

/** Test helper: reads the JSON body an adapter put in a captured {@link HttpRequest}, and loads fixtures. */
public final class ProviderRequestBodies {
  private static final ObjectMapper JSON = new ObjectMapper();

  private ProviderRequestBodies() { }

  /** @param request captured request with a body
   * @return the parsed JSON body */
  public static JsonNode json(HttpRequest request) {
    try {
      return JSON.readTree(text(request));
    } catch (IOException exception) {
      throw new IllegalStateException(exception);
    }
  }

  /** @param request captured request with a body
   * @return the body as text */
  public static String text(HttpRequest request) {
    var out = new ByteArrayOutputStream();
    request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
      @Override
      public void onSubscribe(Flow.Subscription subscription) {
        subscription.request(Long.MAX_VALUE);
      }

      @Override
      public void onNext(ByteBuffer item) {
        byte[] bytes = new byte[item.remaining()];
        item.get(bytes);
        out.write(bytes, 0, bytes.length);
      }

      @Override
      public void onError(Throwable throwable) {
        throw new IllegalStateException(throwable);
      }

      @Override
      public void onComplete() {
        // nothing to release
      }
    });
    return out.toString(StandardCharsets.UTF_8);
  }

  /** @param path classpath path under {@code provider-fixtures/}
   * @return the fixture text */
  public static String fixture(String path) {
    try (InputStream in = ProviderRequestBodies.class.getResourceAsStream("/provider-fixtures/" + path)) {
      if (in == null) {
        throw new IllegalStateException("Missing fixture " + path);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException exception) {
      throw new IllegalStateException(exception);
    }
  }

  /** @param path classpath path under {@code provider-fixtures/}
   * @return the fixture parsed as JSON */
  public static JsonNode fixtureJson(String path) {
    try {
      return JSON.readTree(fixture(path));
    } catch (IOException exception) {
      throw new IllegalStateException(exception);
    }
  }
}
