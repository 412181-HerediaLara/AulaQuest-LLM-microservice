package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ProviderSessionScopeTest {
  private static final UUID CONVERSATION = UUID.randomUUID();

  private static String derived(UUID id) {
    return UUID.nameUUIDFromBytes(("tutor-conversation:" + id).getBytes(StandardCharsets.UTF_8)).toString();
  }

  private static String inThread(java.util.function.Supplier<String> body) throws InterruptedException {
    var result = new AtomicReference<String>();
    Thread thread = new Thread(() -> result.set(body.get()));
    thread.start();
    thread.join();
    return result.get();
  }

  @Test
  void outsideTheScopeThereIsNoSession() {
    assertThat(ProviderSessionScope.current()).isNull();
  }

  @Test
  void insideItIsTheDerivedStableIdNeverTheOriginal() {
    String first = ProviderSessionScope.with(CONVERSATION, ProviderSessionScope::current);
    String again = ProviderSessionScope.with(CONVERSATION, ProviderSessionScope::current);
    String other = ProviderSessionScope.with(UUID.randomUUID(), ProviderSessionScope::current);

    assertThat(first).isEqualTo(derived(CONVERSATION)).isEqualTo(again).isNotEqualTo(other);
    assertThat(first).isNotEqualTo(CONVERSATION.toString());
    assertThat(ProviderSessionScope.current()).isNull();
  }

  @Test
  void nestedScopesRestoreThePreviousOne() {
    UUID inner = UUID.randomUUID();
    String after = ProviderSessionScope.with(CONVERSATION, () -> {
      ProviderSessionScope.with(inner, () -> {
        assertThat(ProviderSessionScope.current()).isEqualTo(derived(inner));
        return null;
      });
      return ProviderSessionScope.current();
    });

    assertThat(after).isEqualTo(derived(CONVERSATION));
  }

  @Test
  void itIsClearedEvenWhenTheBodyThrows() {
    assertThatThrownBy(() -> ProviderSessionScope.with(CONVERSATION, () -> {
      throw new IllegalStateException("boom");
    })).isInstanceOf(IllegalStateException.class);

    assertThat(ProviderSessionScope.current()).isNull();
  }

  @Test
  void aNullConversationRunsWithoutSession() {
    String inside = ProviderSessionScope.with(CONVERSATION,
        () -> ProviderSessionScope.with(null, ProviderSessionScope::current));

    assertThat(inside).isNull();
  }

  @Test
  void propagateCarriesTheSessionToAnotherThread() throws InterruptedException {
    var task = ProviderSessionScope.with(CONVERSATION,
        () -> ProviderSessionScope.propagate(ProviderSessionScope::current));

    assertThat(inThread(ProviderSessionScope::current)).isNull();
    assertThat(inThread(task)).isEqualTo(derived(CONVERSATION));
  }

  @Test
  void aiCallScopePropagateCarriesItToo() throws InterruptedException {
    var task = ProviderSessionScope.with(CONVERSATION,
        () -> AiCallScope.propagate(ProviderSessionScope::current));

    assertThat(inThread(task)).isEqualTo(derived(CONVERSATION));
  }
}
