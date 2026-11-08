package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Resolución de la corrida vigente y de si se calibró con el prompt docente. */
class CalibratedRubricAdapterTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private static final UUID VERSION = UUID.randomUUID();

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final CalibratedRubricAdapter adapter = new CalibratedRubricAdapter(jdbc);

  private void courseRun(boolean teacherPrompt) throws SQLException {
    ResultSet rs = mock(ResultSet.class);
    when(rs.getObject(1, UUID.class)).thenReturn(VERSION);
    when(rs.getBoolean("teacher_prompt_calibrated")).thenReturn(teacherPrompt);
    when(jdbc.query(contains("active_calibrations"), any(RowMapper.class), eq(COURSE), eq("PASSED")))
        .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(rs, 0)));
  }

  private void assignedRun(String state, boolean teacherPrompt) throws SQLException {
    ResultSet rs = mock(ResultSet.class);
    when(rs.getString(1)).thenReturn(state);
    when(rs.getObject(2, UUID.class)).thenReturn(VERSION);
    when(rs.getBoolean("teacher_prompt_calibrated")).thenReturn(teacherPrompt);
    when(jdbc.query(contains("challenge_calibration_assignments"), any(RowMapper.class),
        eq(CHALLENGE), eq(COURSE)))
        .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(rs, 0)));
  }

  @Test
  void aCourseRunCalibratedWithTheTeacherPromptUsesIt() throws SQLException {
    courseRun(true);

    assertThat(adapter.usesTeacherPrompt(null, COURSE)).isTrue();
    assertThat(adapter.rubricVersionOf(null, COURSE)).contains(VERSION);
  }

  @Test
  void aCourseRunCalibratedBeforeTheChangeDoesNotUseIt() throws SQLException {
    courseRun(false);

    assertThat(adapter.usesTeacherPrompt(null, COURSE)).isFalse();
    assertThat(adapter.rubricVersionOf(null, COURSE)).contains(VERSION);
  }

  @Test
  void withoutARunItIsNotUsed() {
    assertThat(adapter.usesTeacherPrompt(null, COURSE)).isFalse();
    assertThat(adapter.rubricVersionOf(null, COURSE)).isEmpty();
  }

  @Test
  void anApprovedChallengeAssignmentDecidesOverTheCourseRun() throws SQLException {
    assignedRun("PASSED", true);
    courseRun(false);

    assertThat(adapter.usesTeacherPrompt(CHALLENGE, COURSE)).isTrue();
  }

  @Test
  void anAssignmentThatIsNotApprovedDoesNotFallBackToTheCourseRun() throws SQLException {
    assignedRun("FAILED", true);
    courseRun(true);

    assertThat(adapter.usesTeacherPrompt(CHALLENGE, COURSE)).isFalse();
    assertThat(adapter.rubricVersionOf(CHALLENGE, COURSE)).isEmpty();
    verify(jdbc, never()).query(contains("active_calibrations"), any(RowMapper.class), eq(COURSE),
        eq("PASSED"));
  }
}
