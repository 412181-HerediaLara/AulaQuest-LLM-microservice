package ar.edu.utn.frc.tup.piv.llm.provider;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Contrato de uso contra transporte simulado, sin llamadas comerciales. */
public abstract class ProviderUsageContract {
  protected ProviderUsageContract() {
    // Contrato reutilizado por los tres adapters HTTP.
  }

  protected abstract ProviderReply invoke(Integer input, Integer output);

  @Test
  void capturesReportedTokensAndPreservesText() {
    var reply = invoke(31, 17);
    assertEquals("synthetic-response", reply.text());
    assertEquals(31, reply.inputTokens());
    assertEquals(17, reply.outputTokens());
    assertTrue(reply.usageReported());
  }

  @Test
  void zeroReportedUsageIsDifferentFromAbsentUsage() {
    var zero = invoke(0, 0);
    var absent = invoke(null, null);
    assertTrue(zero.usageReported());
    assertFalse(absent.usageReported());
    assertEquals(0, absent.inputTokens());
    assertEquals(0, absent.outputTokens());
  }

  @Test
  void incompleteUsageNeverClaimsACompleteReportedCount() {
    var partial = invoke(5, null);
    assertFalse(partial.usageReported());
    assertEquals(5, partial.reportedUsage().inputTokens());
    assertNull(partial.reportedUsage().outputTokens());
    assertFalse(invoke(null, 5).usageReported());
  }

  @Test
  void compatibleConstructorsDoNotAllowContradictoryOrNegativeUsage() {
    var legacy = new ProviderReply("synthetic-sensitive-answer", 5, 7, "fingerprint");
    assertTrue(legacy.usageReported());
    assertFalse(legacy.toString().contains("synthetic-sensitive-answer"));
    assertThrows(IllegalArgumentException.class, () -> new ProviderReply("", -1, 0, null));
    assertThrows(IllegalArgumentException.class,
        () -> new ProviderReply("", 1, 0, null, new ProviderReply.ReportedUsage(null, null)));
    assertThrows(IllegalArgumentException.class, () -> new ProviderReply.ReportedUsage(1, -1));
    assertFalse(new ProviderReply("", 0, 0, null, null).usageReported());
  }

}
