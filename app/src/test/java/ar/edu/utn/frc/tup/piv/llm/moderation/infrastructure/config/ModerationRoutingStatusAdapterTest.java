package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingStatus;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class ModerationRoutingStatusAdapterTest {

  @Test
  void withPriorityOnlyTheFirstRegisteredProviderDecides() {
    var status = adapter(ModerationRoutingMode.PRIORITY, Map.of("llama-guard", 1800L),
        classifier("omni-moderation", "omni-moderation-latest"),
        classifier("llama-guard", "openai/gpt-oss-safeguard-20b")).status();

    assertThat(status.mode()).isEqualTo(ModerationRoutingMode.PRIORITY);
    assertThat(status.providers()).containsExactly(
        new ModerationRoutingStatus.Provider("llama-guard", "openai/gpt-oss-safeguard-20b", 1,
            new ModerationRoutingStatus.State(true, true, "CLOSED", 1800L)),
        new ModerationRoutingStatus.Provider("omni-moderation", "omni-moderation-latest", 2,
            new ModerationRoutingStatus.State(false, true, "OPEN", null)));
  }

  @Test
  void aProviderWithoutKeyIsListedUnregisteredAndTheNextOneDecides() {
    var status = adapter(ModerationRoutingMode.PRIORITY, Map.of(),
        classifier("omni-moderation", "omni-moderation-latest")).status();

    assertThat(status.providers()).containsExactly(
        new ModerationRoutingStatus.Provider("llama-guard", null, 1,
            new ModerationRoutingStatus.State(false, false, "CLOSED", null)),
        new ModerationRoutingStatus.Provider("omni-moderation", "omni-moderation-latest", 2,
            new ModerationRoutingStatus.State(true, true, "OPEN", null)));
  }

  @Test
  void withRoundRobinEveryRegisteredProviderDecidesAndExtrasGoLast() {
    var status = adapter(ModerationRoutingMode.ROUND_ROBIN, Map.of(),
        classifier("llama-guard", "safeguard"), classifier("omni-moderation", "omni"),
        new ModerationClassifierPort() {
          @Override
          public ClassificationResult classify(ClassificationRequest request) {
            return null;
          }

          @Override
          public String providerId() {
            return "grabado";
          }
        }).status();

    assertThat(status.providers()).extracting(ModerationRoutingStatus.Provider::provider)
        .containsExactly("llama-guard", "omni-moderation", "grabado");
    assertThat(status.providers()).allMatch(p -> p.state().deciding());
    var extra = status.providers().get(2);
    assertThat(extra.position()).isNull();
    assertThat(extra.model()).isNull();
    assertThat(extra.state().registered()).isTrue();
  }

  @Test
  void withAnAssignmentTheCardShowsItsProvidersInItsOrder() {
    var routing = new ModerationRoutingProperties();
    routing.setMode(ModerationRoutingMode.PRIORITY);
    routing.setCallTimeoutMs(new java.util.HashMap<>(Map.of("llama-guard", 1800L)));
    var source = ModerationClassifierSource.of(
        List.of(classifier("omni-moderation", "omni-moderation-latest")), routing,
        () -> Optional.of(List.of(classifier("llama-guard", "openai/gpt-oss-safeguard-20b"))));

    var status = new ModerationRoutingStatusAdapter(source, routing, provider -> "CLOSED").status();

    assertThat(status.providers()).containsExactly(
        new ModerationRoutingStatus.Provider("llama-guard", "openai/gpt-oss-safeguard-20b", 1,
            new ModerationRoutingStatus.State(true, true, "CLOSED", 1800L)));
  }

  @Test
  void theSnapshotDoesNotChangeWhenTheSourceListDoes() {
    var providers = new java.util.ArrayList<ModerationRoutingStatus.Provider>();
    var status = new ModerationRoutingStatus(ModerationRoutingMode.PRIORITY, providers);
    providers.add(new ModerationRoutingStatus.Provider("x", null, null,
            new ModerationRoutingStatus.State(false, false, "CLOSED", null)));

    assertThat(status.providers()).isEmpty();
  }

  @SuppressWarnings("unchecked")
  private static ModerationRoutingStatusAdapter adapter(ModerationRoutingMode mode,
      Map<String, Long> timeouts, ModerationClassifierPort... registered) {
    ObjectProvider<ModerationClassifierPort> classifiers = mock(ObjectProvider.class);
    when(classifiers.stream()).thenAnswer(invocation -> List.of(registered).stream());
    var routing = new ModerationRoutingProperties();
    routing.setMode(mode);
    routing.setCallTimeoutMs(new java.util.HashMap<>(timeouts));
    return new ModerationRoutingStatusAdapter(classifiers, routing,
        provider -> "omni-moderation".equals(provider) ? "OPEN" : "CLOSED");
  }

  private static ModerationClassifierPort classifier(String id, String model) {
    return new ModerationClassifierPort() {
      @Override
      public ClassificationResult classify(ClassificationRequest request) {
        return null;
      }

      @Override
      public String providerId() {
        return id;
      }

      @Override
      public Optional<ProviderConfig> config() {
        return Optional.of(new ProviderConfig(id, model, "huella"));
      }
    };
  }
}
