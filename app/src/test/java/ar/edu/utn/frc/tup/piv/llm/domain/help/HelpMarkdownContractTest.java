package ar.edu.utn.frc.tup.piv.llm.domain.help;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HelpMarkdownContractTest {
  @Test
  void legacyManualDefaultsToPdfAndPreservesFormatOnStatusChange() {
    UUID user = UUID.randomUUID();
    HelpManual manual = new HelpManual(UUID.randomUUID(), HelpScope.PLATFORM, null,
        HelpAudience.STUDENT, 1, HelpManualStatus.INDEXING, "manual.pdf", 1, 1, 0,
        new byte[] {1}, null, user, Instant.now(), null, HelpSourceFormat.PDF, null);
    assertEquals(HelpSourceFormat.PDF, manual.sourceFormat());
    assertNull(manual.report());
    assertEquals(HelpSourceFormat.PDF, manual.withStatus(HelpManualStatus.ACTIVE, null, Instant.now()).sourceFormat());
  }
}
