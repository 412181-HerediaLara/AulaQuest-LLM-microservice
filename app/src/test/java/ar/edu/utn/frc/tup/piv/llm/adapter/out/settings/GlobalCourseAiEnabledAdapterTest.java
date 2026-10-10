package ar.edu.utn.frc.tup.piv.llm.adapter.out.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class GlobalCourseAiEnabledAdapterTest {

  @Test
  void answersWithTheGlobalSettingForAnyCourse() {
    assertThat(new GlobalCourseAiEnabledAdapter(true).findAiEnabled(UUID.randomUUID())).contains(true);
    assertThat(new GlobalCourseAiEnabledAdapter(false).findAiEnabled(UUID.randomUUID())).contains(false);
  }
}
