package ar.edu.utn.frc.tup.piv.llm.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply.FinishReason;
import org.junit.jupiter.api.Test;

/** Los constructores compatibles de la SPI no inventan motivo de fin ni
 * razonamiento: quedan UNKNOWN y null. */
class ProviderReplyFinishReasonTest {

  @Test
  void compatibleConstructorsReportAnUnknownFinishAndNoReasoning() {
    var legacy = new ProviderReply("x", 1, 2, "fp");
    var withUsage = new ProviderReply("x", 1, 2, "fp", new ProviderReply.ReportedUsage(1, 2));
    var explicitNull = new ProviderReply("x", 1, 2, "fp", new ProviderReply.ReportedUsage(1, 2), null);

    assertThat(legacy.finishReason()).isEqualTo(FinishReason.UNKNOWN);
    assertThat(withUsage.finishReason()).isEqualTo(FinishReason.UNKNOWN);
    assertThat(explicitNull.finishReason()).isEqualTo(FinishReason.UNKNOWN);
    assertThat(legacy.reportedUsage().reasoningTokens()).isNull();
  }

  @Test
  void theFinishReasonAndReasoningAreKept() {
    var reply = new ProviderReply("x", 1, 9, "fp", new ProviderReply.ReportedUsage(1, 9, 7), FinishReason.LENGTH);

    assertThat(reply.finishReason()).isEqualTo(FinishReason.LENGTH);
    assertThat(reply.reportedUsage().reasoningTokens()).isEqualTo(7);
    assertThat(reply.usageReported()).isTrue();
  }

  @Test
  void negativeReasoningIsRejected() {
    assertThatThrownBy(() -> new ProviderReply.ReportedUsage(1, 2, -1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ProviderReply.ReportedUsage(-1, 2, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
