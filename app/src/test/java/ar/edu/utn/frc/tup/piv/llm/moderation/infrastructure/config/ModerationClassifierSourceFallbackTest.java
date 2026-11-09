package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.AssignedModerationClassifiers;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqSafeguardAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.OpenAiModerationAdapter;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** P1: an organization without its own assignment moderates only with the free
 * classifiers; the ones paid with the platform's environment key are left out
 * of the chat fallback, though administration still sees them. */
class ModerationClassifierSourceFallbackTest {

  @Test
  @SuppressWarnings("unchecked")
  void withoutAnAssignmentOnlyTheFreeClassifiersRemain() {
    var free = mock(ModerationClassifierPort.class);
    when(free.providerId()).thenReturn("onnx-toxicity");
    var registered = (ObjectProvider<ModerationClassifierPort>) mock(ObjectProvider.class);
    when(registered.stream()).thenAnswer(call ->
        Stream.of(paid(GroqSafeguardAdapter.class, "llama-guard"), paid(OpenAiModerationAdapter.class, "omni-moderation"), free));
    var assigned = mock(AssignedModerationClassifiers.class);
    when(assigned.current()).thenReturn(Optional.empty());
    var assignedProvider = (ObjectProvider<AssignedModerationClassifiers>) mock(ObjectProvider.class);
    when(assignedProvider.getIfAvailable()).thenReturn(assigned);

    var source = new ModerationClassifierSource(registered, new ModerationRoutingProperties(), assignedProvider);

    assertThat(source.ordered()).containsExactly(free);
    assertThat(source.all()).as("administrar y calibrar la política ve todos").hasSize(3);
  }

  private static ModerationClassifierPort paid(Class<? extends ModerationClassifierPort> type, String id) {
    ModerationClassifierPort classifier = mock(type);
    when(classifier.providerId()).thenReturn(id);
    return classifier;
  }
}
