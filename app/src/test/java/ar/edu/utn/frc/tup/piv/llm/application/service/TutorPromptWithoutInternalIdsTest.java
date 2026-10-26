package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** El tutor no debe ver ni repetir identificadores internos del desafío. */
class TutorPromptWithoutInternalIdsTest {

  private static final Pattern UUID_PATTERN =
      Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
  private static final String RULE = "Nunca menciones identificadores internos";

  @ParameterizedTest
  @ValueSource(strings = {"es", "en"})
  void userPromptNeverCarriesTheChallengeId(String language) {
    UUID challengeId = UUID.fromString("2cdef546-2a9e-45df-8ee3-63fbd774ac06");
    TutorPrompts prompts = new TutorPrompts();

    for (List<String> material : List.of(List.<String>of(), List.of("fragmento"))) {
      String user = prompts.render(challengeId, "hola", List.of(), material, language).user();

      assertThat(user).doesNotContain(challengeId.toString());
      assertThat(UUID_PATTERN.matcher(user).find()).isFalse();
    }
  }

  @Test
  void everyTutorSystemPromptForbidsInternalIds() {
    assertThat(TutorPromptTemplate.DEFAULT_SYSTEM_PROMPT).contains(RULE);
    assertThat(new TutorPromptTemplate("system-v1.txt", "user-v1.txt").buildSystemPrompt())
        .contains(RULE);
    assertThat(new TutorPromptTemplate("system-v2.txt", "user-v2.txt").buildSystemPrompt())
        .contains(RULE);
  }
}
