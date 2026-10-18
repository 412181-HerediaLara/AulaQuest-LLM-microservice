package ar.edu.utn.frc.tup.piv.llm.application.model;

import static org.assertj.core.api.Assertions.*;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

class CalibrationReplyEvidenceTest {
  @Test
  void invalidParserCannotBecomeValidAndItsOriginalErrorIsPreserved() {
    var outcomes = new ArrayList<Boolean>();
    var reply = new CalibrationProviderReply("malformed", 0, 0, null, outcomes::add);
    var invalid = new IllegalArgumentException("existing parser");
    assertThatThrownBy(() -> reply.parsed(() -> { throw invalid; })).isSameAs(invalid);
    assertThat(outcomes).containsExactly(false);
    var failedWrite = new CalibrationProviderReply("malformed", 0, 0, null, valid -> {
      throw new IllegalStateException("SQL");
    });
    assertThatThrownBy(() -> failedWrite.parsed(() -> { throw invalid; })).isSameAs(invalid);
    assertThat(invalid.getSuppressed()).hasSize(1);
    assertThat(new CalibrationProviderReply("legacy", 1, 1, null).parsed(() -> "ok")).isEqualTo("ok");
  }
}
