package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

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
}
