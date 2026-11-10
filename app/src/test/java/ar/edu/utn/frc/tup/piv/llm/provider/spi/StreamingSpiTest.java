package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class StreamingSpiTest {
  private HttpServer server;

  @AfterEach
  void stopServer() {
    if (server != null) {
      server.stop(0);
    }
  }

  @Test
  void readerSplitsEventsJoinsDataLinesAndIgnoresCommentsAndUnknownFields() throws Exception {
    var events = new ArrayList<String>();

    SseReader.read(Stream.of(": keep-alive", "event: a", "data: one", "data: two", "id: 7", "",
        "data:three", "", "data: tail"), new StreamControl(), (event, data) -> events.add(event + "|" + data));

    assertThat(events).containsExactly("a|one\ntwo", "null|three", "null|tail");
  }

  @Test
  void readerStopsBetweenLinesWhenCancelled() {
    var control = new StreamControl();
    var seen = new ArrayList<String>();

    assertThatThrownBy(() -> SseReader.read(Stream.of("data: 1", "", "data: 2", "", "data: 3", ""), control,
        (event, data) -> {
          seen.add(data);
          control.cancel();
        })).isInstanceOf(StreamCancelledException.class);

    assertThat(seen).containsExactly("1");
  }

  @Test
  void assemblerBuildsTheReplyFromFragmentsAndForwardsEachPiece() {
    var deltas = new ArrayList<String>();
    var calls = new ArrayList<ToolCall>();
    var usages = new ArrayList<ProviderReply.ReportedUsage>();
    var assembler = new ReplyAssembler(new ProviderStreamListener() {
      @Override
      public void onTextDelta(String delta) {
        deltas.add(delta);
      }

      @Override
      public void onToolCall(ToolCall call) {
        calls.add(call);
      }

      @Override
      public void onUsage(ProviderReply.ReportedUsage usage) {
        usages.add(usage);
      }
    });

    assembler.text("a");
    assembler.text("");
    assembler.toolDelta(0, "id1", "run", "{\"x\":");
    assembler.toolDelta(0, null, null, "1}");
    assembler.toolDone(0);
    assembler.toolDone(5);
    assembler.toolComplete("id2", "other", null);
    assembler.usage(10, null, null, null, null);
    assembler.usage(null, 4, 1, 2, 3);
    assembler.finish(ProviderReply.FinishReason.STOP);
    assembler.finish(null);
    assembler.fingerprint("  fp ");
    ProviderReply reply = assembler.build();

    assertThat(deltas).containsExactly("a");
    assertThat(calls).extracting(ToolCall::id).containsExactly("id1", "id2");
    assertThat(calls.get(0).argumentsJson()).isEqualTo("{\"x\":1}");
    assertThat(calls.get(1).argumentsJson()).isEqualTo(ToolCall.NO_ARGUMENTS);
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.TOOL_USE);
    assertThat(reply.inputTokens()).isEqualTo(10);
    assertThat(reply.outputTokens()).isEqualTo(4);
    assertThat(reply.reportedUsage().cacheWriteTokens()).isEqualTo(3);
    assertThat(reply.providerFingerprint()).isEqualTo("fp");
    assertThat(usages).hasSize(1);
    assertThat(assembler.hasContent()).isTrue();
  }

  @Test
  void aLengthFinishIsKeptEvenWithToolCalls() {
    var assembler = new ReplyAssembler(new ProviderStreamListener() { });
    assembler.toolComplete("id", "run", "{}");
    assembler.finish(ProviderReply.FinishReason.LENGTH);

    assertThat(assembler.build().finishReason()).isEqualTo(ProviderReply.FinishReason.LENGTH);
  }

  @Test
  void theDefaultStreamReplaysAnInvokeAsDeltaToolCallsAndUsage() {
    var call = new ToolCall("c", "run", "{}");
    var reply = new ProviderReply("hola", 1, 2, null, new ProviderReply.ReportedUsage(1, 2),
        ProviderReply.FinishReason.TOOL_USE, List.of(call));
    var events = new ArrayList<String>();

    ProviderReply result = adapterReturning(reply).stream(null, null, new ProviderStreamListener() {
      @Override
      public void onTextDelta(String delta) {
        events.add("text:" + delta);
      }

      @Override
      public void onToolCall(ToolCall toolCall) {
        events.add("call:" + toolCall.name());
      }

      @Override
      public void onUsage(ProviderReply.ReportedUsage usage) {
        events.add("usage");
      }
    }, new StreamControl());

    assertThat(result).isSameAs(reply);
    assertThat(events).containsExactly("text:hola", "call:run", "usage");
  }

  @Test
  void theDefaultStreamHonoursACancelledControl() {
    var control = new StreamControl();
    control.cancel();

    assertThatThrownBy(() -> adapterReturning(null).stream(null, null, new ProviderStreamListener() { }, control))
        .isInstanceOf(StreamCancelledException.class);
  }

  @Test
  void cancellingClosesTheRealConnectionAndUnblocksTheReader() throws Exception {
    var serverSawClose = new CountDownLatch(1);
    startServer(serverSawClose, 200, "text/event-stream");
    var control = new StreamControl();
    var reader = new AtomicReference<Throwable>();
    var firstEvent = new CountDownLatch(1);
    var transport = new JdkHttpStreamTransport(HttpClient.newHttpClient(),
        (status, body) -> new IllegalStateException("unexpected " + status), "down");

    Thread thread = new Thread(() -> {
      try (Stream<String> lines = transport.open(request(), control)) {
        SseReader.read(lines, control, (event, data) -> firstEvent.countDown());
      } catch (Exception failure) {
        reader.set(failure);
      }
    });
    thread.start();
    assertThat(firstEvent.await(5, TimeUnit.SECONDS)).isTrue();
    control.cancel();
    thread.join(5000);

    assertThat(thread.isAlive()).isFalse();
    assertThat(reader.get()).isInstanceOf(StreamCancelledException.class);
    assertThat(serverSawClose.await(5, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void theDeadlineWatchdogAbortsAStalledStream() throws Exception {
    startServer(new CountDownLatch(1), 200, "text/event-stream");
    var control = new StreamControl();
    var transport = new JdkHttpStreamTransport(HttpClient.newHttpClient(),
        (status, body) -> new IllegalStateException("unexpected " + status), "down");

    try (Stream<String> lines = transport.open(request(), control)) {
      var watchdog = control.expireAfter(Duration.ofMillis(300));
      assertThatThrownBy(() -> SseReader.read(lines, control, (event, data) -> { }))
          .isInstanceOf(InvocationDeadlineExceededException.class);
    }
    assertThat(control.isExpired()).isTrue();
  }

  @Test
  void aNonSuccessStatusIsMappedWithItsBody() throws Exception {
    startServer(new CountDownLatch(1), 429, "application/json");
    var transport = new JdkHttpStreamTransport(HttpClient.newHttpClient(),
        (status, body) -> new IllegalStateException(status + ":" + body), "down");

    assertThatThrownBy(() -> transport.open(request(), new StreamControl()))
        .isInstanceOf(IllegalStateException.class).hasMessage("429:{\"error\":\"slow down\"}");
  }

  @Test
  void anUnreachableProviderIsAConnectionFailure() {
    var transport = new JdkHttpStreamTransport(HttpClient.newHttpClient(),
        (status, body) -> new IllegalStateException("unexpected"), "down");
    HttpRequest unreachable = HttpRequest.newBuilder(URI.create("http://127.0.0.1:1/")).build();

    assertThatThrownBy(() -> transport.open(unreachable, new StreamControl()))
        .isInstanceOf(ProviderException.class)
        .extracting(thrown -> ((ProviderException) thrown).code()).isEqualTo("PROVIDER_CONNECTION_FAILED");
  }

  @Test
  void aCancelledControlWinsOverTheConnectionFailure() {
    var control = new StreamControl();
    control.cancel();
    var transport = new JdkHttpStreamTransport(HttpClient.newHttpClient(),
        (status, body) -> new IllegalStateException("unexpected"), "down");
    HttpRequest unreachable = HttpRequest.newBuilder(URI.create("http://127.0.0.1:1/")).build();

    assertThatThrownBy(() -> transport.open(unreachable, control)).isInstanceOf(StreamCancelledException.class);
  }

  private HttpRequest request() {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/stream"))
        .GET().build();
  }

  private void startServer(CountDownLatch clientGone, int status, String type) throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/stream", exchange -> {
      exchange.getResponseHeaders().add("Content-Type", type);
      if (status != 200) {
        byte[] body = "{\"error\":\"slow down\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
        return;
      }
      exchange.sendResponseHeaders(status, 0);
      try (OutputStream out = exchange.getResponseBody()) {
        out.write("data: hello\n\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        out.flush();
        while (true) {
          Thread.sleep(50);
          out.write(": ping\n\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
          out.flush();
        }
      } catch (IOException | InterruptedException closed) {
        clientGone.countDown();
      }
    });
    server.start();
  }

  private static AiProviderAdapter adapterReturning(ProviderReply reply) {
    return new AiProviderAdapter() {
      @Override
      public ProviderDescriptor descriptor() {
        return null;
      }

      @Override
      public void validate(ProviderCredentialMaterial credential) { }

      @Override
      public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
        return List.of();
      }

      @Override
      public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
        return reply;
      }
    };
  }
}
