package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionSettingsPort.Stored;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseBounds;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionDefaults;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookResetTime;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Una fila por organización; sin fila, el curso toma los valores del servicio. */
class JdbcNotebookInstitutionSettingsTest {
  private static final long MB = NotebookFileLimits.BYTES_PER_MB;
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ADMIN = UUID.randomUUID();
  private static final OffsetDateTime AT = OffsetDateTime.parse("2026-11-20T12:00:00Z");

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final NotebookInstitutionDefaults defaults = new NotebookInstitutionDefaults(
      new NotebookCourseBounds(new NotebookFileLimits(20 * MB, 10), new NotebookFileLimits(24 * MB, 50),
          Map.of(InteractionPeriod.DAILY, 40, InteractionPeriod.WEEKLY, 200, InteractionPeriod.MONTHLY, 800),
          Map.of(InteractionPeriod.DAILY, 200, InteractionPeriod.WEEKLY, 1000, InteractionPeriod.MONTHLY, 3000)),
      true);
  private final JdbcNotebookInstitutionSettings settings = new JdbcNotebookInstitutionSettings(jdbc, defaults);

  private static ResultSet row() throws Exception {
    var rs = mock(ResultSet.class);
    when(rs.getBoolean("notebook_enabled")).thenReturn(false);
    when(rs.getBoolean("student_key_enabled")).thenReturn(true);
    when(rs.getString("interaction_period")).thenReturn("MONTHLY");
    when(rs.getObject("reset_day", Integer.class)).thenReturn(0);
    when(rs.getInt("reset_hour")).thenReturn(23);
    when(rs.getInt("reset_minute")).thenReturn(45);
    when(rs.getInt("interaction_limit")).thenReturn(500);
    when(rs.getInt("max_files")).thenReturn(5);
    when(rs.getLong("max_file_bytes")).thenReturn(10 * MB);
    when(rs.getInt("max_links_and_notes")).thenReturn(8);
    when(rs.getInt("ceiling_daily")).thenReturn(100);
    when(rs.getInt("ceiling_weekly")).thenReturn(400);
    when(rs.getInt("ceiling_monthly")).thenReturn(1500);
    when(rs.getInt("ceiling_max_files")).thenReturn(20);
    when(rs.getLong("ceiling_file_bytes")).thenReturn(24 * MB);
    when(rs.getInt("ceiling_links_and_notes")).thenReturn(30);
    when(rs.getInt("student_key_daily_limit")).thenReturn(200);
    when(rs.getObject("updated_by", UUID.class)).thenReturn(ADMIN);
    when(rs.getObject("updated_at", OffsetDateTime.class)).thenReturn(AT);
    return rs;
  }

  @Test
  @SuppressWarnings("unchecked")
  void itReadsTheRowOfTheOrganization() throws Exception {
    ArgumentCaptor<RowMapper<Stored>> mapper = ArgumentCaptor.forClass(RowMapper.class);
    when(jdbc.query(anyString(), mapper.capture(), any(Object[].class))).thenReturn(List.of());

    assertThat(settings.find(ORG)).isEmpty();

    verify(jdbc).query(contains("where s.organization_id = ?"), any(RowMapper.class), eq(ORG));
    var stored = mapper.getValue().mapRow(row(), 0);
    var policy = stored.policy();
    assertThat(policy.switches().notebookEnabled()).isFalse();
    assertThat(policy.switches().studentKeyAllowed()).isTrue();
    assertThat(policy.switches().studentKeyDailyLimit()).isEqualTo(200);
    assertThat(policy.reset()).isEqualTo(new NotebookResetTime(0, 23, 45));
    assertThat(policy.defaults().interactions().limit()).isEqualTo(500);
    assertThat(policy.defaults().files().maxFileMb()).isEqualTo(10);
    assertThat(policy.defaults().files().maxLinksAndNotes()).isEqualTo(8);
    assertThat(policy.bounds().fileCeiling().maxLinksAndNotes()).isEqualTo(30);
    assertThat(policy.bounds().interactionCeilings()).containsEntry(InteractionPeriod.MONTHLY, 1500);
    assertThat(policy.bounds().interactionDefaults()).containsEntry(InteractionPeriod.MONTHLY, 500)
        .containsEntry(InteractionPeriod.WEEKLY, 200).containsEntry(InteractionPeriod.DAILY, 40);
    assertThat(stored.updatedBy()).isEqualTo(ADMIN);
    assertThat(stored.updatedAt()).isEqualTo(AT);
  }

  @Test
  void aCourseWithoutARowTakesTheServiceValues() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

    var policy = settings.forCourse(COURSE);

    verify(jdbc).query(contains("join llm.course_organizations"), any(RowMapper.class), eq(COURSE));
    assertThat(policy).isEqualTo(defaults.fallback());
    assertThat(policy.switches().studentKeyAllowed()).isTrue();
  }

  @Test
  @SuppressWarnings("unchecked")
  void aCourseWithARowTakesTheOrganizationValues() throws Exception {
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(call ->
        List.of(((RowMapper<Stored>) call.getArgument(1)).mapRow(row(), 0)));

    assertThat(settings.forCourse(COURSE).reset()).isEqualTo(new NotebookResetTime(0, 23, 45));
  }

  @Test
  @SuppressWarnings("unchecked")
  void itUpsertsEveryColumn() throws Exception {
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(call ->
        List.of(((RowMapper<Stored>) call.getArgument(1)).mapRow(row(), 0)));
    var policy = settings.forCourse(COURSE);

    var saved = settings.save(ORG, policy, ADMIN, false);

    verify(jdbc).query(contains("on conflict (organization_id) do update"), any(RowMapper.class), eq(ORG),
        eq(false), eq(true), eq("MONTHLY"), eq(0), eq(23), eq(45), eq(500), eq(5), eq(10 * MB), eq(8), eq(100),
        eq(400), eq(1500), eq(20), eq(24 * MB), eq(30), eq(200), eq(ADMIN), eq(false));
    assertThat(saved.policy()).isEqualTo(policy);
  }

  @Test
  void itListsTheCoursesWithTheirOwnValues() {
    when(jdbc.queryForList(anyString(), eq(UUID.class), any(Object[].class))).thenReturn(List.of(COURSE));

    assertThat(settings.customizedCourses(ORG)).containsExactly(COURSE);
    verify(jdbc).queryForList(contains("from llm.notebook_course_settings"), eq(UUID.class), eq(ORG));
  }
}
