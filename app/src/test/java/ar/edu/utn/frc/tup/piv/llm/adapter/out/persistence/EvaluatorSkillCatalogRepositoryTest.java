package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository.AttachedSkill;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository.CourseSkillView;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository.EvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class EvaluatorSkillCatalogRepositoryTest {

  private JdbcTemplate jdbc;
  private EvaluatorSkillCatalogRepository repository;

  @BeforeEach
  void setUp() {
    jdbc = mock(JdbcTemplate.class);
    repository = new EvaluatorSkillCatalogRepository(jdbc,
        new SkillMarkdownSanitizer(SkillMarkdownSanitizer.defaultPolicy(4096)),
        TestOrganization.scope());
  }

  private static EvaluatorSkill skill(String key, String visibility) {
    return new EvaluatorSkill(key, "Nombre " + key, "Desc", "TOOL", "Instrucción " + key, null, 1,
        visibility, "AVAILABLE", null, "", 0, null, null, false);
  }

  @Test
  void listCatalog_readsArtifactsAndLatestVersionOnly() throws SQLException {
    EvaluatorSkill expected = skill("rubric-alignment", "PUBLIC");
    when(jdbc.query(anyString(), any(RowMapper.class), eq(TestOrganization.ID))).thenReturn(List.of(expected));

    assertThat(repository.listCatalog()).containsExactly(expected);

    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<RowMapper<EvaluatorSkill>> mapper = ArgumentCaptor.forClass(RowMapper.class);
    verify(jdbc).query(sql.capture(), mapper.capture(), eq(TestOrganization.ID));
    assertThat(sql.getValue()).contains("llm.evaluator_skill_artifacts a")
        .contains("v.version_number = (select max(v2.version_number)")
        .doesNotContain("llm.evaluator_skills ");

    ResultSet rs = mock(ResultSet.class);
    when(rs.getString("skill_key")).thenReturn("rubric-alignment");
    when(rs.getString("name")).thenReturn("Alineación con Rúbrica");
    when(rs.getString("description")).thenReturn("Verifica criterios");
    when(rs.getString("tool_type")).thenReturn("SYSTEM_PROMPT");
    when(rs.getString("system_instruction")).thenReturn("Instrucción de sistema");
    when(rs.getString("visibility")).thenReturn("PUBLIC");
    when(rs.getString("state")).thenReturn("AVAILABLE");
    when(rs.getString("content_hash")).thenReturn("abc");
    when(rs.getInt("version")).thenReturn(3);
    when(rs.getInt("execution_order")).thenReturn(2);
    when(rs.getBoolean("is_audit_flagged")).thenReturn(false);

    EvaluatorSkill mapped = mapper.getValue().mapRow(rs, 1);
    assertThat(mapped.version()).isEqualTo(3);
    assertThat(mapped.systemInstruction()).isEqualTo("Instrucción de sistema");
    assertThat(mapped.executionOrder()).isEqualTo(2);
  }

  @Test
  void findCourseSkills_marksAttachedSkillsAndScopesToCourse() throws SQLException {
    UUID courseId = UUID.randomUUID();
    CourseSkillView view = new CourseSkillView(
        "rag-context-check", "RAG Check", "Contexto", "SYSTEM_PROMPT", "Prompt", false,
        null, 1, "PUBLIC", "AVAILABLE", null, "", 0);
    when(jdbc.query(anyString(), any(RowMapper.class), eq(courseId), eq(courseId), eq(courseId)))
        .thenReturn(List.of(view));

    assertThat(repository.findCourseSkills(courseId)).containsExactly(view);

    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(courseId), eq(courseId), eq(courseId));
    assertThat(sql.getValue()).contains("llm.evaluator_skill_attachments att")
        .contains("att.challenge_id is null and att.is_active = true");
  }

  @Test
  void findAttachedSkills_returnsPinnedVersionsAndDirectivesFollowTheSameSource() {
    UUID courseId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    AttachedSkill attached = new AttachedSkill("code_quality", "Calidad", "Instrucción", versionId, 1);
    when(jdbc.query(anyString(), any(RowMapper.class), eq(courseId), eq(courseId)))
        .thenReturn(List.of(attached));

    assertThat(repository.findAttachedSkills(courseId)).containsExactly(attached);
    assertThat(repository.findActiveDirectives(courseId))
        .containsExactly(new EvaluatorSkillDirective("code_quality", "Calidad", "Instrucción"));
    assertThat(repository.findActiveSkills(courseId)).hasSize(1);
    assertThat(repository.findActiveCalibrationSkills(courseId)).hasSize(1);
  }

  @Test
  void findActiveDirectives_withoutAttachments_returnsNothing() {
    UUID courseId = UUID.randomUUID();
    when(jdbc.query(anyString(), any(RowMapper.class), eq(courseId), eq(courseId)))
        .thenReturn(List.of());

    assertThat(repository.findActiveDirectives(courseId)).isEmpty();
    assertThat(repository.findActiveSkills(courseId)).isEmpty();
  }

  @Test
  void hasCourseSkillAssignments_detectsAnyCourseAttachment() {
    UUID courseId = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(courseId))).thenReturn(true);

    assertThat(repository.hasCourseSkillAssignments(courseId)).isTrue();
  }

  @Test
  void updateCourseSkills_attachesActiveKeysAndDetachesTheRest() {
    UUID courseId = UUID.randomUUID();
    when(jdbc.query(anyString(), any(RowMapper.class), eq(TestOrganization.ID)))
        .thenReturn(List.of(skill("a", "PUBLIC"), skill("b", "PUBLIC")));

    repository.updateCourseSkills(courseId, List.of("a"), null);

    verify(jdbc).update(contains("insert into llm.evaluator_skill_attachments"),
        eq(courseId), eq("a"), eq(courseId));
    verify(jdbc).update(contains("set is_active = false, detached_at = now()"), eq(courseId), eq("b"));
    verify(jdbc).update(contains("insert into llm.evaluator_skill_attachments"),
        eq(courseId), eq("b"), eq(courseId));
    verify(jdbc, never()).update(contains("set is_active = false"), eq(courseId), eq("a"));
  }

  @Test
  void updateCourseSkills_handlesNullActiveKeys() {
    UUID courseId = UUID.randomUUID();
    when(jdbc.query(anyString(), any(RowMapper.class), eq(TestOrganization.ID)))
        .thenReturn(List.of(skill("a", "PUBLIC")));

    repository.updateCourseSkills(courseId, null);

    // Sin claves activas, la skill solo se desactiva.
    verify(jdbc).update(contains("set is_active = false, detached_at = now()"), eq(courseId), eq("a"));
  }

  @Test
  void lockCourse_takesAnAdvisoryTransactionLockOnTheCourse() {
    UUID courseId = UUID.randomUUID();
    repository.lockCourse(courseId);
    verify(jdbc).queryForList("select pg_advisory_xact_lock(hashtextextended(?, 0))",
        "llm:evaluator-skills:" + courseId);
  }

  @Test
  void calibrationRunVersion_roundTrips() {
    UUID runId = UUID.randomUUID();
    repository.saveCalibrationSkillsVersion(runId, "hash-1");
    verify(jdbc).update("update llm.calibration_runs set skills_version = ? where id = ?", "hash-1", runId);

    when(jdbc.query(anyString(), any(RowMapper.class), eq(runId))).thenReturn(List.of("hash-1"));
    assertThat(repository.findCalibrationSkillsVersion(runId)).contains("hash-1");
  }

  @Test
  void allKeysExist_validatesAgainstVisibleCatalog() {
    when(jdbc.query(anyString(), any(RowMapper.class), eq(TestOrganization.ID)))
        .thenReturn(List.of(skill("a", "PUBLIC")));

    assertThat(repository.allKeysExist(List.of("a"))).isTrue();
    assertThat(repository.allKeysExist(List.of("a", "missing"))).isFalse();
    assertThat(repository.allKeysExist(null)).isTrue();
  }

  @Test
  void getSystemInstruction_queriesLatestVersionWithVisibilityFilter() {
    UUID caller = UUID.randomUUID();
    when(jdbc.query(anyString(), any(RowMapper.class), eq("code_quality"), eq(caller),
        eq(TestOrganization.ID))).thenReturn(List.of("Contenido"));

    assertThat(repository.getSystemInstruction("code_quality", caller)).contains("Contenido");
  }

  @Test
  void cloneSkill_missingOrigin_isRejected() {
    when(jdbc.query(anyString(), any(RowMapper.class), eq("missing"), eq(TestOrganization.ID)))
        .thenReturn(List.of());

    assertThatThrownBy(() -> repository.cloneSkill("missing", "copy", null, UUID.randomUUID()))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void cloneSkill_privateOrigin_isRejected() {
    when(jdbc.query(anyString(), any(RowMapper.class), eq("secret"), eq(TestOrganization.ID)))
        .thenReturn(List.of(skill("secret", "PRIVATE")));

    assertThatThrownBy(() -> repository.cloneSkill("secret", "copy", null, UUID.randomUUID()))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void computeSha256_isDeterministic() {
    String hash1 = EvaluatorSkillCatalogRepository.computeSha256("test instructions");
    String hash2 = EvaluatorSkillCatalogRepository.computeSha256("test instructions");
    assertThat(hash1).isEqualTo(hash2).hasSize(64);
    assertThat(EvaluatorSkillCatalogRepository.computeSha256(null)).isEmpty();
  }
}
