package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** #6684 — tope de {@code mention_text} en el registro de menciones. */
class JdbcAgentMentionLogTest {

  @Test
  void aTextWithinTheLimitIsKeptAsIs() {
    assertThat(JdbcAgentMentionLog.truncate("hola", 4)).isEqualTo("hola");
    assertThat(JdbcAgentMentionLog.truncate(null, 4)).isNull();
  }

  @Test
  void aLongerTextIsCutAtTheLimit() {
    assertThat(JdbcAgentMentionLog.truncate("abcdef", 3)).isEqualTo("abc");
  }

  @Test
  @DisplayName("Cuenta code points: nunca parte un emoji a la mitad")
  void neverSplitsASurrogatePair() {
    String text = "ab😀cd";

    assertThat(JdbcAgentMentionLog.truncate(text, 3)).isEqualTo("ab😀");
    assertThat(JdbcAgentMentionLog.truncate(text, 2)).isEqualTo("ab");
  }

  @Test
  void aNonPositiveLimitIsRejectedAtStartup() {
    assertThatThrownBy(
            () -> new JdbcAgentMentionLog(mock(JdbcTemplate.class), new ObjectMapper(), 0, 60))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("mention-text-max-chars");
  }

  @Test
  void aNonPositiveClaimTtlIsRejectedAtStartup() {
    assertThatThrownBy(
            () -> new JdbcAgentMentionLog(mock(JdbcTemplate.class), new ObjectMapper(), 10, 0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("claim-ttl-seconds");
  }

  @Test
  void citationsPersistedBeforeTheEnrichmentAreReadWithNullNewFields() throws Exception {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    ResultSet rs = mock(ResultSet.class);
    UUID cohort = UUID.randomUUID();
    when(rs.getObject("course_cohort_id", UUID.class)).thenReturn(cohort);
    when(rs.getString("outcome")).thenReturn("ANSWERED");
    when(rs.getString("reply_text")).thenReturn("ok");
    when(rs.getString("citations"))
        .thenReturn(
            "[{\"documentId\":null,\"documentName\":\"apunte.pdf\",\"pageNumber\":3,"
                + "\"chunkIndex\":1,\"excerpt\":\"LIFO\"}]");
    when(rs.getObject("created_at", OffsetDateTime.class)).thenReturn(OffsetDateTime.now());
    when(jdbc.query(anyString(), any(RowMapper.class), any()))
        .thenAnswer(
            invocation -> {
              RowMapper<?> mapper = invocation.getArgument(1);
              return List.of(mapper.mapRow(rs, 0));
            });

    var log = new JdbcAgentMentionLog(jdbc, new ObjectMapper(), 2000, 60);
    var recorded = log.find("msg-1").orElseThrow();

    assertThat(recorded.citations())
        .singleElement()
        .satisfies(
            citation -> {
              assertThat(citation.documentName()).isEqualTo("apunte.pdf");
              assertThat(citation.pageType()).isNull();
              assertThat(citation.similarity()).isNull();
            });
  }

  @Test
  void fiveParameterCitationConstructorInitializesNullEnrichmentFields() {
    UUID docId = UUID.randomUUID();
    var citation = new AgentMentionLogPort.Citation(docId, "doc.pdf", 4, 2, "extracto");

    assertThat(citation.documentId()).isEqualTo(docId);
    assertThat(citation.documentName()).isEqualTo("doc.pdf");
    assertThat(citation.pageNumber()).isEqualTo(4);
    assertThat(citation.chunkIndex()).isEqualTo(2);
    assertThat(citation.excerpt()).isEqualTo("extracto");
    assertThat(citation.pageType()).isNull();
    assertThat(citation.similarity()).isNull();
  }
}
