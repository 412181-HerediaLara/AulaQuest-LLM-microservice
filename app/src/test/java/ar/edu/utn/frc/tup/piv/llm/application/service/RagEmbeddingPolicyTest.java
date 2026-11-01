package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class RagEmbeddingPolicyTest {

  @Test
  void generatesEmbeddingsWhenEnabled() {
    AtomicBoolean called = new AtomicBoolean(false);

    List<EmbeddingResult> result =
        RagEmbeddingPolicy.whenEnabled(
            true,
            () -> {
              called.set(true);
              return List.of(new EmbeddingResult(new float[768], "fake", "fake-768"));
            });

    assertThat(called).isTrue();
    assertThat(result).hasSize(1);
  }

  @Test
  void skipsTheProviderWhenDisabled() {
    AtomicBoolean called = new AtomicBoolean(false);

    List<EmbeddingResult> result =
        RagEmbeddingPolicy.whenEnabled(
            false,
            () -> {
              called.set(true);
              return List.of();
            });

    assertThat(called).isFalse();
    assertThat(result).isNull();
  }

  @Test
  void tutorUserIsNotInheritedByRag() {
    UUID course = UUID.randomUUID();
    assertScope(new AiCallAttribution(AiCallDomain.TUTOR, course, UUID.randomUUID()), course, null);
  }

  @Test
  void ragUserFromAnotherCourseIsNotInherited() {
    assertScope(new AiCallAttribution(AiCallDomain.RAG, UUID.randomUUID(), UUID.randomUUID()),
        UUID.randomUUID(), null);
  }

  @Test
  void ragUserFromTheSameCourseIsInherited() {
    UUID course = UUID.randomUUID();
    UUID user = UUID.randomUUID();
    assertScope(new AiCallAttribution(AiCallDomain.RAG, course, user), course, user);
  }

  private static void assertScope(AiCallAttribution outer, UUID course, UUID expectedUser) {
    AiCallScope.with(outer, () -> {
      var scoped = RagEmbeddingPolicy.withCourseScope(course, AiCallScope::current);
      assertThat(scoped).isEqualTo(new AiCallAttribution(AiCallDomain.RAG, course, expectedUser));
      assertThat(AiCallScope.current()).isEqualTo(outer);
      return null;
    });
  }
}
