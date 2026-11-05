package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ChatReplyMapperTest {
  @Test
  void cachedInputAndReasoningAreNotSubtractedOrCountedTwice() throws Exception {
    var response = new ObjectMapper().readTree("""
        {"choices":[{"message":{"content":"answer"},"finish_reason":"stop"}],
         "usage":{"prompt_tokens":100,"completion_tokens":30,
          "prompt_tokens_details":{"cached_tokens":80},
          "completion_tokens_details":{"reasoning_tokens":20}}}
        """);
    var reply = ChatReplyMapper.map(response);
    assertEquals(100, reply.reportedUsage().inputTokens());
    assertEquals(30, reply.reportedUsage().outputTokens());
    // The existing SPI does not separately expose cache usage in this mapper.
    assertNull(reply.reportedUsage().reasoningTokens());
  }

  @Test
  void detailsNeverInventMissingTotals() throws Exception {
    var response = new ObjectMapper().readTree("""
        {"usage":{"prompt_tokens_details":{"cached_tokens":80},
          "completion_tokens_details":{"reasoning_tokens":20}}}
        """);
    var reply = ChatReplyMapper.map(response);
    assertNull(reply.reportedUsage().inputTokens());
    assertNull(reply.reportedUsage().outputTokens());
  }
}
