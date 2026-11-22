package ar.edu.utn.frc.tup.piv.llm.provider.codex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.codex.CodexTestSupport.Recorder;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ReplyAssembler;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import org.junit.jupiter.api.Test;

class ChatGptCodexStreamParserTest {
  private static final ObjectMapper JSON = new ObjectMapper();

  private static ChatGptCodexStreamParser parser() {
    return new ChatGptCodexStreamParser(JSON);
  }

  @Test
  void readsTextDeltasAndTheFinalUsage() throws Exception {
    var recorder = new Recorder();
    var assembler = new ReplyAssembler(recorder);

    parser().parse(null, "{\"type\":\"response.output_text.delta\",\"delta\":\"Hola \"}", assembler);
    parser().parse(null, "{\"type\":\"response.output_text.delta\",\"delta\":\"mundo\"}", assembler);
    parser().parse(null, "{\"type\":\"response.completed\",\"response\":{\"usage\":{"
        + "\"input_tokens\":120,\"output_tokens\":15,"
        + "\"input_tokens_details\":{\"cached_tokens\":100},"
        + "\"output_tokens_details\":{\"reasoning_tokens\":4}}}}", assembler);

    ProviderReply reply = assembler.build();

    assertThat(recorder.deltas()).containsExactly("Hola ", "mundo");
    assertThat(reply.text()).isEqualTo("Hola mundo");
    assertThat(reply.inputTokens()).isEqualTo(120);
    assertThat(reply.outputTokens()).isEqualTo(15);
    assertThat(reply.reportedUsage().cacheReadTokens()).isEqualTo(100);
    assertThat(reply.reportedUsage().reasoningTokens()).isEqualTo(4);
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.STOP);
  }

  @Test
  void usesTheEventNameWhenThePayloadDoesNotDeclareAType() throws Exception {
    var recorder = new Recorder();
    var assembler = new ReplyAssembler(recorder);

    parser().parse("response.output_text.delta", "{\"delta\":\"Hola\"}", assembler);

    assertThat(recorder.deltas()).containsExactly("Hola");
  }

  @Test
  void readsAFinishedFunctionCall() throws Exception {
    var recorder = new Recorder();
    var assembler = new ReplyAssembler(recorder);

    parser().parse(null, "{\"type\":\"response.output_item.done\",\"item\":{\"type\":\"function_call\","
        + "\"call_id\":\"call_9\",\"name\":\"read_file\",\"arguments\":\"{\\\"path\\\":\\\"Main.java\\\"}\"}}",
        assembler);

    assertThat(recorder.calls()).hasSize(1);
    assertThat(recorder.calls().get(0).id()).isEqualTo("call_9");
    assertThat(recorder.calls().get(0).name()).isEqualTo("read_file");
    assertThat(recorder.calls().get(0).argumentsJson()).isEqualTo("{\"path\":\"Main.java\"}");
    assertThat(assembler.build().finishReason()).isEqualTo(ProviderReply.FinishReason.TOOL_USE);
  }

  @Test
  void fallsBackToTheItemIdWhenTheCallHasNoCallId() throws Exception {
    var recorder = new Recorder();
    var assembler = new ReplyAssembler(recorder);

    parser().parse("response.output_item.done", "{\"item\":{\"type\":\"function_call\",\"id\":\"fc_1\","
        + "\"name\":\"read_file\",\"arguments\":\"{}\"}}", assembler);

    assertThat(recorder.calls()).hasSize(1);
    assertThat(recorder.calls().get(0).id()).isEqualTo("fc_1");
  }

  @Test
  void ignoresFinishedItemsThatAreNotToolCalls() throws Exception {
    var recorder = new Recorder();
    var assembler = new ReplyAssembler(recorder);

    parser().parse(null, "{\"type\":\"response.output_item.done\",\"item\":{\"type\":\"message\"}}", assembler);

    assertThat(recorder.calls()).isEmpty();
  }

  @Test
  void anIncompleteResponseKeepsTheLengthReason() throws Exception {
    var recorder = new Recorder();
    var assembler = new ReplyAssembler(recorder);

    parser().parse(null, "{\"type\":\"response.incomplete\",\"response\":{\"status\":\"incomplete\","
        + "\"incomplete_details\":{\"reason\":\"max_output_tokens\"},"
        + "\"usage\":{\"input_tokens\":10,\"output_tokens\":20}}}", assembler);

    ProviderReply reply = assembler.build();
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.LENGTH);
    assertThat(reply.inputTokens()).isEqualTo(10);
    assertThat(reply.outputTokens()).isEqualTo(20);
  }

  @Test
  void anIncompleteResponseWithAnotherReasonIsAStop() throws Exception {
    var recorder = new Recorder();
    var assembler = new ReplyAssembler(recorder);

    parser().parse(null, "{\"type\":\"response.incomplete\",\"response\":{"
        + "\"incomplete_details\":{\"reason\":\"content_filter\"}}}", assembler);

    assertThat(assembler.build().finishReason()).isEqualTo(ProviderReply.FinishReason.STOP);
  }

  @Test
  void aCompletedResponseWithoutUsageHasNoReportedCounts() throws Exception {
    var recorder = new Recorder();
    var assembler = new ReplyAssembler(recorder);

    parser().parse(null, "{\"type\":\"response.completed\",\"response\":{}}", assembler);

    var usage = assembler.build().reportedUsage();
    assertThat(usage.inputTokens()).isNull();
    assertThat(usage.outputTokens()).isNull();
  }

  @Test
  void aFailedResponseBecomesAProviderFailure() {
    assertThatThrownBy(() -> parser().parse(null, "{\"type\":\"response.failed\",\"response\":{"
        + "\"error\":{\"code\":\"server_error\",\"message\":\"provider detail\"}}}", new ReplyAssembler(new Recorder())))
        .isInstanceOfSatisfying(ProviderException.class, error -> {
          assertThat(error.code()).isEqualTo("PROVIDER_STREAM_FAILED");
          assertThat(error.category()).isEqualTo(ProviderFailureCategory.PROVIDER_FAILURE);
          assertThat(error.getMessage()).doesNotContain("provider detail");
        });
  }

  @Test
  void anErrorEventWithAUsageLimitIsQuota() {
    assertThatThrownBy(() -> parser().parse(null,
        "{\"type\":\"error\",\"code\":\"usage_limit_reached\",\"message\":\"provider detail\"}",
        new ReplyAssembler(new Recorder())))
        .isInstanceOfSatisfying(ProviderException.class, error -> {
          assertThat(error.code()).isEqualTo("PROVIDER_STREAM_FAILED");
          assertThat(error.category()).isEqualTo(ProviderFailureCategory.CAPACITY_LIMITED);
        });
  }

  @Test
  void ignoresBeatsThatCarryNoEvent() throws Exception {
    var recorder = new Recorder();
    var assembler = new ReplyAssembler(recorder);

    parser().parse(null, "[DONE]", assembler);
    parser().parse(null, "   ", assembler);
    parser().parse(null, null, assembler);

    assertThat(recorder.deltas()).isEmpty();
    assertThat(recorder.calls()).isEmpty();
  }

  @Test
  void aMalformedPayloadIsAnIoFailure() {
    var assembler = new ReplyAssembler(new Recorder());

    assertThatThrownBy(() -> parser().parse(null, "{", assembler)).isInstanceOf(IOException.class);
  }
}
