package ar.edu.utn.frc.tup.piv.llm.provider.codex;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.HttpStreamTransport;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderStreamListener;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Base64;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** Test doubles for the Codex adapter: a transport that replays a recorded SSE
 * fixture and a listener that records what it receives. */
final class CodexTestSupport {
  private static final ObjectMapper JSON = new ObjectMapper();

  private CodexTestSupport() { }

  static String fixture(String path) {
    try (InputStream in = CodexTestSupport.class.getResourceAsStream("/provider-fixtures/" + path)) {
      if (in == null) {
        throw new IllegalStateException("Missing fixture " + path);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException exception) {
      throw new IllegalStateException(exception);
    }
  }

  static String jwt(String payloadJson) {
    String payload = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
    return "eyJhbGciOiJub25lIn0." + payload + ".signature";
  }

  static String body(HttpRequest request) {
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
        // the body is already accumulated
      }
    });
    return out.toString(StandardCharsets.UTF_8);
  }

  static JsonNode jsonBody(HttpRequest request) {
    try {
      return JSON.readTree(body(request));
    } catch (IOException exception) {
      throw new IllegalStateException(exception);
    }
  }

  /** Transport that replays a recorded stream. */
  static final class Replay implements HttpStreamTransport {
    private final String content;
    private final AtomicReference<HttpRequest> request = new AtomicReference<>();
    private final AtomicBoolean aborted = new AtomicBoolean();

    Replay(String fixture) {
      this.content = fixture(fixture);
    }

    @Override
    public Stream<String> open(HttpRequest requestParam, StreamControl control) {
      request.set(requestParam);
      control.attach(() -> aborted.set(true));
      return content.lines();
    }

    HttpRequest request() {
      return request.get();
    }

    boolean aborted() {
      return aborted.get();
    }
  }

  /** Records every callback in order. */
  static final class Recorder implements ProviderStreamListener {
    private final List<String> deltas = new ArrayList<>();
    private final List<ToolCall> calls = new ArrayList<>();
    private final List<ProviderReply.ReportedUsage> usages = new ArrayList<>();
    private final Consumer<String> onDelta;

    Recorder() {
      this(delta -> { });
    }

    Recorder(Consumer<String> onDeltaParam) {
      this.onDelta = onDeltaParam;
    }

    @Override
    public void onTextDelta(String delta) {
      deltas.add(delta);
      onDelta.accept(delta);
    }

    @Override
    public void onToolCall(ToolCall call) {
      calls.add(call);
    }

    @Override
    public void onUsage(ProviderReply.ReportedUsage usage) {
      usages.add(usage);
    }

    List<String> deltas() {
      return deltas;
    }

    List<ToolCall> calls() {
      return calls;
    }

    List<ProviderReply.ReportedUsage> usages() {
      return usages;
    }
  }
}
