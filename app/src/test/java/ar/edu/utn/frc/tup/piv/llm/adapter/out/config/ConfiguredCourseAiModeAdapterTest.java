package ar.edu.utn.frc.tup.piv.llm.adapter.out.config;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ConfiguredCourseAiModeAdapterTest {

  private static final UUID COURSE = UUID.randomUUID();

  @Test
  void defaultValueResolvesNoAi() {
    var adapter = new ConfiguredCourseAiModeAdapter("NO_AI");

    assertThat(adapter.modeOf(COURSE)).isEqualTo(CourseAiMode.NO_AI);
    assertThat(adapter.modeOf(COURSE).allowsAiSpend()).isFalse();
  }

  @Test
  void explicitAiEnabledIsCaseInsensitive() {
    var adapter = new ConfiguredCourseAiModeAdapter(" ai_enabled ");

    assertThat(adapter.modeOf(COURSE)).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(adapter.modeOf(COURSE).allowsAiSpend()).isTrue();
  }

  @Test
  void unrecognizedOrNullValueFallsBackToNoAi() {
    assertThat(new ConfiguredCourseAiModeAdapter("quizas").modeOf(COURSE))
        .isEqualTo(CourseAiMode.NO_AI);
    assertThat(new ConfiguredCourseAiModeAdapter(null).modeOf(COURSE))
        .isEqualTo(CourseAiMode.NO_AI);
  }

  @Test
  void missingCohortIsUnknownAndNeverAllowsSpend() {
    var adapter = new ConfiguredCourseAiModeAdapter("AI_ENABLED");

    assertThat(adapter.modeOf(null)).isEqualTo(CourseAiMode.UNKNOWN);
    assertThat(adapter.modeOf(null).allowsAiSpend()).isFalse();
  }

  @Test
  void unknownModeNeverAllowsSpend() {
    assertThat(CourseAiMode.UNKNOWN.allowsAiSpend()).isFalse();
    assertThat(CourseAiMode.NO_AI.allowsAiSpend()).isFalse();
  }
}
