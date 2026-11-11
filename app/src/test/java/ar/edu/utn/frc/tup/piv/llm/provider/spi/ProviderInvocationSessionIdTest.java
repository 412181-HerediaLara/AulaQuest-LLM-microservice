package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProviderInvocationSessionIdTest {
  private static final InferenceSettings SETTINGS = new InferenceSettings("test", null, null, null, null, false, 64);

  private static ProviderInvocation base() {
    return new ProviderInvocation("m", "hello", SETTINGS, Duration.ofSeconds(1));
  }

  @Test
  void bydefaultThereIsNoSession() {
    assertThat(base().sessionId()).isNull();
  }

  @Test
  void withSessionIdKeepsTheRest() {
    var original = base().withConversation(List.of(ChatMessage.user("q")), List.of());

    var copy = original.withSessionId("abc-1");

    assertThat(copy.sessionId()).isEqualTo("abc-1");
    assertThat(copy).usingRecursiveComparison().ignoringFields("sessionId").isEqualTo(original);
    assertThat(copy.withSessionId(null).sessionId()).isNull();
  }

  @Test
  void decisionAndConversationCopiesKeepTheSession() {
    var session = base().withSessionId("abc-1");

    var withDecision = session.withDecision(new DecisionRequest("s", "k", "i", java.util.Map.of("a", "x", "b", "y")));
    var withConversation = session.withConversation(List.of(ChatMessage.user("q")), List.of());

    assertThat(withDecision.sessionId()).isEqualTo("abc-1");
    assertThat(withConversation.sessionId()).isEqualTo("abc-1");
  }
}
