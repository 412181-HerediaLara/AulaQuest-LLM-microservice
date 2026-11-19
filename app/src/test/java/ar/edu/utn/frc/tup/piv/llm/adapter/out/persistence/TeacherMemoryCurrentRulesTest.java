package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Las reglas vigentes salen de la última versión del curso, no de una foto de corrida. */
class TeacherMemoryCurrentRulesTest {
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final TeacherMemoryReadAdapter adapter = new TeacherMemoryReadAdapter(jdbc, new ObjectMapper(), 1000);

  @Test
  @SuppressWarnings("unchecked")
  void leeLaUltimaVersionDelCursoYMapeaCadaRegla() throws Exception {
    UUID course = UUID.randomUUID();
    UUID ruleId = UUID.randomUUID();
    ResultSet row = mock(ResultSet.class);
    when(row.getObject("rule_id", UUID.class)).thenReturn(ruleId);
    when(row.getString("dimension")).thenReturn("claridad");
    when(row.getString("criterion")).thenReturn("Premiar la precisión");
    when(jdbc.query(anyString(), any(RowMapper.class), eq(course))).thenAnswer(call -> List.of(
        ((RowMapper<FrozenRule>) call.getArgument(1)).mapRow(row, 0)));

    List<FrozenRule> rules = adapter.currentRulesFor(course);

    assertThat(rules).containsExactly(new FrozenRule(ruleId, "claridad", "Premiar la precisión"));
    var sql = ArgumentCaptor.forClass(String.class);
    verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(course));
    assertThat(sql.getValue()).contains("max(s.version)").doesNotContain("calibration_teacher_rule_sets");
  }
}
