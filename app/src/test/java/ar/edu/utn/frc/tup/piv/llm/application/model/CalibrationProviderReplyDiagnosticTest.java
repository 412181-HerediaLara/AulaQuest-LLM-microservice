package ar.edu.utn.frc.tup.piv.llm.application.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CalibrationProviderReplyDiagnosticTest {
  @Test
  void aReplyWithoutFinishReasonSaysSoAndKeepsCompatibleConstructors() {
    var reply = new CalibrationProviderReply("no es json", 0, 0, null);

    assertThat(reply.finishReason()).isNull();
    assertThat(reply.diagnostic()).isEqualTo("finish_reason=no informado, extracto=\"no es json\"");
  }

  @Test
  void theFiveArgumentConstructorKeepsTheValidationAndLeavesTheFinishReasonNull() {
    var outcomes = new java.util.ArrayList<Boolean>();
    var reply = new CalibrationProviderReply("{}", 1, 1, "fp", outcomes::add);

    assertThat(reply.finishReason()).isNull();
    assertThat(reply.parsed(() -> "ok")).isEqualTo("ok");
    assertThat(outcomes).containsExactly(true);
  }

  @Test
  void theDiagnosticCarriesTheFinishReasonGivenByTheProvider() {
    var reply = new CalibrationProviderReply("{\"scores\":[", 3, 2, "fp", null, "LENGTH");

    assertThat(reply.diagnostic()).isEqualTo("finish_reason=LENGTH, extracto=\"{\"scores\":[\"");
  }

  @Test
  void theExcerptIsTruncatedToFiveHundredCharactersAndHoldsNoPrompt() {
    String prompt = "PROMPT-SECRETO-DEL-CASO";
    String longReply = "x".repeat(600);
    var reply = new CalibrationProviderReply(longReply, 3, 2, "fp", null, "LENGTH");

    String diagnostic = reply.diagnostic();

    String excerpt = diagnostic.substring(diagnostic.indexOf("extracto=\"") + "extracto=\"".length(),
        diagnostic.length() - 1);
    assertThat(excerpt).hasSize(500).isEqualTo("x".repeat(500));
    assertThat(diagnostic).doesNotContain(prompt);
  }

  @Test
  void lineBreaksInTheRawReplyDoNotSplitTheLogLine() {
    var reply = new CalibrationProviderReply("{\r\n\"a\":1\n}", 0, 0, null, null, "STOP");

    assertThat(reply.diagnostic()).isEqualTo("finish_reason=STOP, extracto=\"{  \"a\":1 }\"");
  }

  @Test
  void aNullRawReplyYieldsAnEmptyExcerpt() {
    var reply = new CalibrationProviderReply(null, 0, 0, null, null, null);

    assertThat(reply.diagnostic()).isEqualTo("finish_reason=no informado, extracto=\"\"");
  }
}
