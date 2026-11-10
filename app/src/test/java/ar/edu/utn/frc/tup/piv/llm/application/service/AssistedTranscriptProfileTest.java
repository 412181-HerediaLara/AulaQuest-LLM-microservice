package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class AssistedTranscriptProfileTest {
  private static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void summarizesLevelBlocksToolsKeptEditsAndTime() throws Exception {
    var transcript = JSON.readTree("[{\"profile\":\"ask\",\"returned_blocks\":[{},{}],"
        + "\"at\":\"2026-11-09T10:00:00Z\"},{\"profile\":\"agent\",\"actions\":[{\"tool_name\":\"apply_patch\","
        + "\"classification\":\"AGENT_APPLIED_THEN_EDITED\"},{\"tool_name\":\"run\",\"classification\":\"STUDENT\"}],"
        + "\"at\":\"2026-11-09T10:10:00Z\"},{\"at\":\"not a date\"}]");

    var profile = AssistedTranscriptProfile.of(EvaluableTranscript.select(transcript).usable());

    assertThat(profile.highestLevel()).isEqualTo(Assistance.AGENT);
    assertThat(profile.turns()).isEqualTo(3);
    assertThat(profile.codeBlocksReturned()).isEqualTo(2);
    assertThat(profile.toolCalls()).isEqualTo(2);
    assertThat(profile.keptEdits()).isEqualTo(1);
    assertThat(profile.toolNames()).containsExactlyInAnyOrder("apply_patch", "run");
    assertThat(profile.span()).isEqualTo(Duration.ofMinutes(10));
    assertThat(profile.usedCodeAssistance()).isTrue();
  }

  @Test
  void aTutorOnlyOrEmptyTranscriptIsSocraticWithZeros() throws Exception {
    var tutor = AssistedTranscriptProfile.of(JSON.readTree("[{\"question\":\"hola\"}]"));
    assertThat(tutor.highestLevel()).isEqualTo(Assistance.SOCRATIC_TUTOR);
    assertThat(tutor.usedCodeAssistance()).isFalse();
    assertThat(tutor.span()).isEqualTo(Duration.ZERO);
    assertThat(AssistedTranscriptProfile.of(null).turns()).isZero();
  }
}
