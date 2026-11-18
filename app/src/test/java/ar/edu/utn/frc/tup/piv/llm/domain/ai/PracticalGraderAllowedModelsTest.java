package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.PracticalGraderAllowedModels.Model;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PracticalGraderAllowedModelsTest {
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID OTHER = UUID.randomUUID();

  private static PracticalGraderAllowedModels lists(Map<UUID, List<Model>> byOrganization) {
    return new PracticalGraderAllowedModels() {
      @Override
      public List<Model> list(UUID organizationId) {
        return byOrganization.getOrDefault(organizationId, List.of());
      }

      @Override
      public void replace(UUID organizationId, List<Model> models, UUID actor, Instant at) {
        throw new UnsupportedOperationException();
      }
    };
  }

  @Test
  void anEmptyListAdmitsAnyChatModel() {
    var allowed = lists(Map.of());

    assertThat(allowed.admits(ORGANIZATION, "openai-compatible", "anything")).isTrue();
  }

  @Test
  void aListAdmitsOnlyItsModelsComparedWithoutCaseOrSpaces() {
    var allowed = lists(Map.of(ORGANIZATION, List.of(new Model("openai-compatible", "DeepSeek-V4.1-Flash"))));

    assertThat(allowed.admits(ORGANIZATION, " OpenAI-Compatible ", "deepseek-v4.1-flash")).isTrue();
    assertThat(allowed.admits(ORGANIZATION, "openai-compatible", "other")).isFalse();
    assertThat(allowed.admits(ORGANIZATION, "gemini", "deepseek-v4.1-flash")).isFalse();
    assertThat(allowed.admits(ORGANIZATION, null, null)).isFalse();
  }

  @Test
  void theListIsPerOrganization() {
    var allowed = lists(Map.of(ORGANIZATION, List.of(new Model("p", "m"))));

    assertThat(allowed.admits(OTHER, "p", "x")).isTrue();
    assertThat(allowed.admits(ORGANIZATION, "p", "x")).isFalse();
  }
}
