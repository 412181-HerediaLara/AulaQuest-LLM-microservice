package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** El reaper no falla a los manuales que solo esperan turno mientras otro indexa. */
class HelpManualReaperIT extends AbstractIntegrationIT {

  @Autowired
  private HelpManualRepositoryPort manuals;

  @BeforeEach
  @AfterEach
  void clean() {
    jdbc.update("delete from llm.help_manuals");
  }

  private void indexing(String audience, Instant progressAt) {
    jdbc.update("insert into llm.help_manuals (id, scope, audience, version, status, file_name, file_size_bytes,"
        + " pdf_bytes, uploaded_by, progress_at) values (?, 'PLATFORM', ?, 1, 'INDEXING', 'm.pdf', 1, ?, ?,"
        + " ?)", UUID.randomUUID(), audience, new byte[] {1}, UUID.randomUUID(),
        java.sql.Timestamp.from(progressAt));
  }

  private int count(String status) {
    return jdbc.queryForObject("select count(*) from llm.help_manuals where status = ?", Integer.class, status);
  }

  @Test
  void aQueuedManualIsNotFailedWhileAnotherOneIsAdvancing() {
    Instant stale = Instant.now().minus(30, ChronoUnit.MINUTES);
    indexing("STUDENT", stale);
    indexing("PROFESSOR", Instant.now());

    int failed = manuals.failStaleIndexing(Instant.now().minus(15, ChronoUnit.MINUTES), "abandonada");

    assertThat(failed).isZero();
    assertThat(count("INDEXING")).isEqualTo(2);
  }

  @Test
  void whenNothingAdvancesEveryStaleManualIsFailed() {
    Instant stale = Instant.now().minus(30, ChronoUnit.MINUTES);
    indexing("STUDENT", stale);
    indexing("PROFESSOR", stale);

    int failed = manuals.failStaleIndexing(Instant.now().minus(15, ChronoUnit.MINUTES), "abandonada");

    assertThat(failed).isEqualTo(2);
    assertThat(count("FAILED")).isEqualTo(2);
  }
}
