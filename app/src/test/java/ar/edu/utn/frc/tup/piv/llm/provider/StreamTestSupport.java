package ar.edu.utn.frc.tup.piv.llm.provider;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.HttpStreamTransport;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderStreamListener;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Test doubles for the streaming adapters: a transport that replays a recorded SSE fixture and a listener
 * that records what it receives. */
public final class StreamTestSupport {
  private StreamTestSupport() { }

  /** What a transport saw. */
  public static final class Replay implements HttpStreamTransport {
    private final String fixture;
    private final AtomicReference<HttpRequest> request = new AtomicReference<>();
    private final AtomicBoolean aborted = new AtomicBoolean();

    /** @param fixtureParam path of the recorded stream under {@code provider-fixtures/} */
    public Replay(String fixtureParam) {
      this.fixture = fixtureParam;
    }

    @Override
    public java.util.stream.Stream<String> open(HttpRequest requestParam, StreamControl control) {
      request.set(requestParam);
      control.attach(() -> aborted.set(true));
      return ProviderRequestBodies.fixture(fixture).lines();
    }

    /** @return the request the adapter built */
    public HttpRequest request() {
      return request.get();
    }

    /** @return whether the control aborted the call */
    public boolean aborted() {
      return aborted.get();
    }
  }

  /** Records every callback in order. */
  public static final class Recorder implements ProviderStreamListener {
    private final List<String> deltas = new ArrayList<>();
    private final List<ToolCall> calls = new ArrayList<>();
    private final List<ProviderReply.ReportedUsage> usages = new ArrayList<>();
    private final Consumer<String> onDelta;

    /** Records without reacting. */
    public Recorder() {
      this(delta -> { });
    }

    /** @param onDeltaParam runs after each text delta is recorded */
    public Recorder(Consumer<String> onDeltaParam) {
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

    /** @return text fragments in arrival order */
    public List<String> deltas() {
      return deltas;
    }

    /** @return tool calls in arrival order */
    public List<ToolCall> calls() {
      return calls;
    }

    /** @return usage notifications */
    public List<ProviderReply.ReportedUsage> usages() {
      return usages;
    }
  }
}
