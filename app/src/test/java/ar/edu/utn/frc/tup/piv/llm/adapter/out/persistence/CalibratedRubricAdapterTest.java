package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.CertifiedDeployments;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort.GoverningCalibration;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.dao.DuplicateKeyException;

/** Resolución de la corrida vigente, de su rúbrica y de si se calibró con el
 * prompt docente; y el congelado dentro de un savepoint. */
class CalibratedRubricAdapterTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private static final UUID VERSION = UUID.randomUUID();
  private static final UUID RUN = UUID.randomUUID();

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final ChallengeCalibrationAssignmentRepository assignments =
      mock(ChallengeCalibrationAssignmentRepository.class);
  private final CalibratedRubricAdapter adapter = new CalibratedRubricAdapter(jdbc, assignments);

  private ResultSet row(boolean teacherPrompt) throws SQLException {
    ResultSet rs = mock(ResultSet.class);
    when(rs.getObject(1, UUID.class)).thenReturn(RUN);
    when(rs.getObject(2, UUID.class)).thenReturn(VERSION);
    when(rs.getBoolean("teacher_prompt_calibrated")).thenReturn(teacherPrompt);
    return rs;
  }

  private void courseRun(boolean teacherPrompt) throws SQLException {
    ResultSet rs = row(teacherPrompt);
    when(jdbc.query(contains("active_calibrations"), any(RowMapper.class), eq(COURSE), eq("PASSED")))
        .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(rs, 0)));
  }

  private void assignedRun(boolean teacherPrompt) throws SQLException {
    ResultSet rs = row(teacherPrompt);
    when(jdbc.query(contains("challenge_calibration_assignments"), any(RowMapper.class),
        eq(CHALLENGE), eq(COURSE), eq("PASSED")))
        .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(rs, 0)));
  }

  @Test
  void aCourseRunCalibratedWithTheTeacherPromptUsesIt() throws SQLException {
    courseRun(true);

    assertThat(adapter.governingOf(null, COURSE))
        .contains(new GoverningCalibration(VERSION, RUN, true));
  }

  @Test
  void aCourseRunCalibratedBeforeTheChangeDoesNotUseIt() throws SQLException {
    courseRun(false);

    assertThat(adapter.governingOf(null, COURSE))
        .contains(new GoverningCalibration(VERSION, RUN, false));
  }

  @Test
  void withoutARunItIsNotUsed() {
    assertThat(adapter.governingOf(null, COURSE)).isEmpty();
    assertThat(adapter.governingOf(CHALLENGE, COURSE)).isEmpty();
  }

  @Test
  void anApprovedOrFrozenChallengeAssignmentDecidesOverTheCourseRun() throws SQLException {
    assignedRun(true);
    courseRun(false);

    assertThat(adapter.governingOf(CHALLENGE, COURSE))
        .contains(new GoverningCalibration(VERSION, RUN, true));
    verify(jdbc, never()).query(contains("active_calibrations"), any(RowMapper.class), eq(COURSE),
        eq("PASSED"));
  }

  @Test
  void anAssignmentThatIsNeitherApprovedNorFrozenFallsBackToTheCourseRun() throws SQLException {
    // La consulta de la asignación no devuelve filas (vencida y sin congelar):
    // rige la activa del curso, nunca la institucional.
    courseRun(true);

    assertThat(adapter.governingOf(CHALLENGE, COURSE))
        .contains(new GoverningCalibration(VERSION, RUN, true));
  }

  @Test
  void theFreezeReportsTheOutcome() {
    UUID attempt = UUID.randomUUID();
    when(assignments.freezeOnFirstGradedAttempt(COURSE, CHALLENGE, attempt, RUN)).thenReturn(true);

    assertThat(adapter.freezeOnFirstGradedAttempt(COURSE, CHALLENGE, attempt, RUN)).isTrue();

    when(assignments.freezeOnFirstGradedAttempt(COURSE, CHALLENGE, attempt, RUN)).thenReturn(false);
    assertThat(adapter.freezeOnFirstGradedAttempt(COURSE, CHALLENGE, attempt, RUN)).isFalse();
  }

  @Test
  void aRaceOnTheUniqueRowIsRetriedOnce() {
    UUID attempt = UUID.randomUUID();
    when(assignments.freezeOnFirstGradedAttempt(COURSE, CHALLENGE, attempt, RUN))
        .thenThrow(new DuplicateKeyException("otro intento ganó"))
        .thenReturn(false);

    assertThat(adapter.freezeOnFirstGradedAttempt(COURSE, CHALLENGE, attempt, RUN)).isFalse();
    verify(assignments, org.mockito.Mockito.times(2))
        .freezeOnFirstGradedAttempt(COURSE, CHALLENGE, attempt, RUN);
  }

  @Test
  void anyOtherFailureWhileFreezingPropagates() {
    UUID attempt = UUID.randomUUID();
    when(assignments.freezeOnFirstGradedAttempt(COURSE, CHALLENGE, attempt, RUN))
        .thenThrow(new IllegalStateException("db"));

    assertThatThrownBy(() -> adapter.freezeOnFirstGradedAttempt(COURSE, CHALLENGE, attempt, RUN))
        .isInstanceOf(IllegalStateException.class);
  }

  private void certifiedRow(UUID runDeployment, String memberB, String memberArbiter) throws SQLException {
    ResultSet rs = mock(ResultSet.class);
    when(rs.getObject("model_deployment_id", UUID.class)).thenReturn(runDeployment);
    when(rs.getString("member_b")).thenReturn(memberB);
    when(rs.getString("member_arbiter")).thenReturn(memberArbiter);
    when(jdbc.query(contains("from llm.calibration_runs where id = ?"), any(RowMapper.class), eq(RUN)))
        .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(rs, 0)));
  }

  @Test
  void theCertifiedDeploymentsAreTheOneOfTheRunAndTheMembersOfItsTeam() throws SQLException {
    UUID a = UUID.randomUUID();
    UUID b = UUID.randomUUID();
    UUID arbiter = UUID.randomUUID();
    certifiedRow(a, b.toString(), arbiter.toString());

    assertThat(adapter.certifiedDeploymentsOf(RUN)).isEqualTo(new CertifiedDeployments(a, b, arbiter));
  }

  @Test
  void aRunWithoutTeamOrWithAnUnreadableMemberCertifiesOnlyWhatItCan() throws SQLException {
    UUID a = UUID.randomUUID();
    certifiedRow(a, null, "no-es-un-uuid");

    var certified = adapter.certifiedDeploymentsOf(RUN);

    assertThat(certified).isEqualTo(new CertifiedDeployments(a, null, null));
    assertThat(certified.teamCertified()).isFalse();
  }

  @Test
  void withoutARunOrWithAnUnknownOneNothingIsCertified() {
    assertThat(adapter.certifiedDeploymentsOf(null)).isEqualTo(CertifiedDeployments.NONE);
    assertThat(adapter.certifiedDeploymentsOf(UUID.randomUUID())).isEqualTo(CertifiedDeployments.NONE);
  }
}
