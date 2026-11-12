package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository.CourseSkillView;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository.EvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class EvaluatorSkillRepositoryTest {

  private JdbcTemplate jdbc;
  private EvaluatorSkillRepository repository;

  @BeforeEach
  void setUp() {
    jdbc = mock(JdbcTemplate.class);
    repository = new EvaluatorSkillRepository(jdbc,
        new SkillMarkdownSanitizer(SkillMarkdownSanitizer.defaultPolicy(4096)), ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    // Un guardado que afecta una fila: la skill quedó escrita.
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
  }

  @Test
  void listCatalog_returnsSkillsAndMapsRowsCorrectly() throws SQLException {
    EvaluatorSkill expected =
        new EvaluatorSkill(
            "rubric-alignment",
            "Alineación con Rúbrica",
            "Verifica criterios",
            "SYSTEM_PROMPT",
            "Instrucción de sistema",
            true);

    when(jdbc.query(anyString(), any(RowMapper.class), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of(expected));

    List<EvaluatorSkill> result = repository.listCatalog();

    assertThat(result).containsExactly(expected);

    // Verify row mapper
    ArgumentCaptor<RowMapper<EvaluatorSkill>> captor = ArgumentCaptor.forClass(RowMapper.class);
    verify(jdbc).query(anyString(), captor.capture(), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID));

    ResultSet rs = mock(ResultSet.class);
    when(rs.getString("skill_key")).thenReturn("rubric-alignment");
    when(rs.getString("name")).thenReturn("Alineación con Rúbrica");
    when(rs.getString("description")).thenReturn("Verifica criterios");
    when(rs.getString("tool_type")).thenReturn("SYSTEM_PROMPT");
    when(rs.getString("system_instruction")).thenReturn("Instrucción de sistema");
    when(rs.getBoolean("enabled_by_default")).thenReturn(true);

    EvaluatorSkill mapped = captor.getValue().mapRow(rs, 1);
    assertThat(mapped).isEqualTo(expected);
  }

  @Test
  void findCourseSkills_returnsViewWithCourseActiveState() throws SQLException {
    UUID courseId = UUID.randomUUID();
    CourseSkillView view =
        new CourseSkillView(
            "rag-context-check", "RAG Check", "Contexto", "SYSTEM_PROMPT", "Prompt", false);

    when(jdbc.query(anyString(), any(RowMapper.class), eq(courseId), eq(courseId))).thenReturn(List.of(view));

    List<CourseSkillView> result = repository.findCourseSkills(courseId);

    assertThat(result).containsExactly(view);
    ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
    verify(jdbc).query(sqlCaptor.capture(), any(RowMapper.class), eq(courseId), eq(courseId));
    assertThat(sqlCaptor.getValue()).contains("where (s.visibility = 'PUBLIC' or c.skill_key is not null) and");

    ArgumentCaptor<RowMapper<CourseSkillView>> captor = ArgumentCaptor.forClass(RowMapper.class);
    verify(jdbc).query(anyString(), captor.capture(), eq(courseId), eq(courseId));

    ResultSet rs = mock(ResultSet.class);
    when(rs.getString("skill_key")).thenReturn("rag-context-check");
    when(rs.getString("name")).thenReturn("RAG Check");
    when(rs.getString("description")).thenReturn("Contexto");
    when(rs.getString("tool_type")).thenReturn("SYSTEM_PROMPT");
    when(rs.getString("system_instruction")).thenReturn("Prompt");
    when(rs.getBoolean("is_active")).thenReturn(false);

    CourseSkillView mapped = captor.getValue().mapRow(rs, 1);
    assertThat(mapped).isEqualTo(view);
  }

  @Test
  void findActiveByCourse_and_findActiveSkillKeysByCourse() {
    UUID courseId = UUID.randomUUID();
    EvaluatorSkill s1 = new EvaluatorSkill("skill-1", "Skill 1", "Desc", "TOOL", "Inst", true);
    EvaluatorSkill s2 = new EvaluatorSkill("skill-2", "Skill 2", "Desc", "TOOL", "Inst", true);

    when(jdbc.query(anyString(), any(RowMapper.class), eq(courseId), eq(courseId))).thenReturn(List.of(s1, s2));

    List<EvaluatorSkill> skills = repository.findActiveByCourse(courseId);
    assertThat(skills).containsExactly(s1, s2);

    List<String> keys = repository.findActiveSkillKeysByCourse(courseId);
    assertThat(keys).containsExactly("skill-1", "skill-2");
  }

  @Test
  void hasCourseSkillAssignments_detectsExplicitSelections() {
    UUID courseId = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(courseId))).thenReturn(true);

    assertThat(repository.hasCourseSkillAssignments(courseId)).isTrue();
  }

  @Test
  void updateCourseSkills_updatesStateForEachCatalogSkill() {
    UUID courseId = UUID.randomUUID();
    EvaluatorSkill s1 = new EvaluatorSkill("skill-1", "Skill 1", "Desc", "TOOL", "Inst", true);
    EvaluatorSkill s2 = new EvaluatorSkill("skill-2", "Skill 2", "Desc", "TOOL", "Inst", true);

    when(jdbc.query(anyString(), any(RowMapper.class), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of(s1, s2));

    repository.updateCourseSkills(courseId, Set.of("skill-1"));

    // s1 should be active (true), s2 should be inactive (false)
    verify(jdbc).update(anyString(), eq(courseId), eq("skill-1"), eq(true));
    verify(jdbc).update(anyString(), eq(courseId), eq("skill-2"), eq(false));
  }

  @Test
  void findActiveByCourse_mapsRowCorrectly() throws SQLException {
    UUID courseId = UUID.randomUUID();
    EvaluatorSkill s1 = new EvaluatorSkill("skill-1", "Skill 1", "Desc", "TOOL", "Inst", true);
    when(jdbc.query(anyString(), any(RowMapper.class), eq(courseId), eq(courseId))).thenReturn(List.of(s1));

    repository.findActiveByCourse(courseId);

    ArgumentCaptor<RowMapper<EvaluatorSkill>> captor = ArgumentCaptor.forClass(RowMapper.class);
    verify(jdbc).query(anyString(), captor.capture(), eq(courseId), eq(courseId));

    ResultSet rs = mock(ResultSet.class);
    when(rs.getString("skill_key")).thenReturn("skill-1");
    when(rs.getString("name")).thenReturn("Skill 1");
    when(rs.getString("description")).thenReturn("Desc");
    when(rs.getString("tool_type")).thenReturn("TOOL");
    when(rs.getString("system_instruction")).thenReturn("Inst");
    when(rs.getBoolean("enabled_by_default")).thenReturn(true);

    EvaluatorSkill mapped = captor.getValue().mapRow(rs, 1);
    assertThat(mapped).isEqualTo(s1);
  }

  @Test
  void lockCourse_takesAnAdvisoryTransactionLockOnTheCourse() {
    UUID courseId = UUID.randomUUID();

    repository.lockCourse(courseId);

    verify(jdbc).queryForList(
        eq("select pg_advisory_xact_lock(hashtextextended(?, 0))"),
        eq("llm:evaluator-skills:" + courseId));
  }

  @Test
  void saveRunSkillsVersion_storesTheVersionInTheRun() {
    UUID runId = UUID.randomUUID();

    repository.saveRunSkillsVersion(runId, "abc123");

    verify(jdbc)
        .update(eq("update llm.calibration_runs set skills_version = ? where id = ?"),
            eq("abc123"), eq(runId));
  }

  @Test
  void findRunSkillsVersion_returnsTheStoredVersionOrEmpty() {
    UUID runId = UUID.randomUUID();
    when(jdbc.query(anyString(), any(RowMapper.class), eq(runId)))
        .thenReturn(List.of("abc123"))
        .thenReturn(java.util.Collections.singletonList(null))
        .thenReturn(List.of());

    assertThat(repository.findRunSkillsVersion(runId)).contains("abc123");
    assertThat(repository.findRunSkillsVersion(runId)).isEmpty();
    assertThat(repository.findRunSkillsVersion(runId)).isEmpty();
  }

  @Test
  void updateCourseSkills_handlesNullActiveKeys() {
    UUID courseId = UUID.randomUUID();
    EvaluatorSkill s1 = new EvaluatorSkill("skill-1", "Skill 1", "Desc", "TOOL", "Inst", true);
    when(jdbc.query(anyString(), any(RowMapper.class), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of(s1));

    repository.updateCourseSkills(courseId, null);

    verify(jdbc).update(anyString(), eq(courseId), eq("skill-1"), eq(false));
  }

  @Test
  void allKeysExist_validatesAgainstCatalog() {
    EvaluatorSkill s1 = new EvaluatorSkill("k1", "N1", "D", "T", "I", true);
    EvaluatorSkill s2 = new EvaluatorSkill("k2", "N2", "D", "T", "I", false);

    when(jdbc.query(anyString(), any(RowMapper.class), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of(s1, s2));

    assertThat(repository.allKeysExist(null)).isTrue();
    assertThat(repository.allKeysExist(List.of())).isTrue();
    assertThat(repository.allKeysExist(List.of("k1"))).isTrue();
    assertThat(repository.allKeysExist(List.of("k1", "k2"))).isTrue();
    assertThat(repository.allKeysExist(List.of("k1", "k_unknown"))).isFalse();
  }

  @Test
  void getSystemInstruction_queriesDatabaseWithFilter() {
    UUID userId = UUID.randomUUID();
    when(jdbc.query(anyString(), any(RowMapper.class), eq("k1"), eq(userId), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)))
        .thenReturn(List.of("instruction text"));

    var result = repository.getSystemInstruction("k1", userId);
    assertThat(result).contains("instruction text");
  }

  @Test
  void cloneSkill_persistsPrivateClone() {
    UUID authorId = UUID.randomUUID();
    UUID sourceVersionId = UUID.randomUUID();
    EvaluatorSkill origin = new EvaluatorSkill("orig", "Orig", "D", "PROMPT", "inst", true);
    when(jdbc.query(anyString(), any(RowMapper.class), eq("orig"), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of(origin));
    when(jdbc.query(contains("select v.skill_version_id"), any(RowMapper.class), eq("orig")))
        .thenReturn(List.of(sourceVersionId));

    EvaluatorSkill clone = repository.cloneSkill("orig", "orig-clone", "New Name", authorId);

    assertThat(clone.skillKey()).isEqualTo("orig-clone");
    assertThat(clone.name()).isEqualTo("New Name");
    assertThat(clone.visibility()).isEqualTo("PRIVATE");
    assertThat(clone.authorId()).isEqualTo(authorId);
    assertThat(clone.clonedFromSkillKey()).isEqualTo("orig");
    verify(jdbc).update(anyString(), eq("orig-clone"), eq("New Name"), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
  }

  @Test
  void favorites_and_tags_and_audit() {
    UUID userId = UUID.randomUUID();
    repository.addFavorite(userId, "k1", 2);
    verify(jdbc).update(contains("evaluator_skill_version_favorites"), eq(userId), eq("k1"), eq(2));

    repository.removeFavorite(userId, "k1");
    // La FK del historial es ON DELETE RESTRICT (V104): primero se borra el historial.
    InOrder removal = inOrder(jdbc);
    removal.verify(jdbc).update(contains("evaluator_skill_favorite_visibility_history"),
        eq(userId), eq("k1"));
    removal.verify(jdbc).update(startsWith("delete from llm.evaluator_skill_version_favorites"),
        eq(userId), eq("k1"));

    when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(userId), eq("k1"))).thenReturn(1);
    assertThat(repository.isFavorite(userId, "k1")).isTrue();

    repository.addTag("k1", "TAG1", "CENTRAL");
    verify(jdbc).update(contains("evaluator_skill_catalog_tags"), eq("TAG1"), eq("TAG1"), eq("CENTRAL"), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID));

    when(jdbc.query(anyString(), any(RowMapper.class), eq("k1"))).thenReturn(List.of("tag1"));
    assertThat(repository.findTags("k1")).containsExactly("tag1");

    when(jdbc.query(anyString(), any(RowMapper.class), eq(userId), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of("tag1"));
    assertThat(repository.listAvailableTags(userId)).containsExactly("tag1");

    when(jdbc.queryForObject(anyString(), eq(Integer.class), eq("k1"))).thenReturn(5);
    assertThat(repository.countCourseUsages("k1")).isEqualTo(5);

    repository.setAuditFlag("k1", true);
    verify(jdbc).update(anyString(), eq(true), eq("k1"));
  }

  @Test
  void findFavorites_mapsRowsCorrectly() throws SQLException {
    UUID userId = UUID.randomUUID();
    ArgumentCaptor<RowMapper<ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository.SkillFavoriteView>> captor =
        ArgumentCaptor.forClass(RowMapper.class);
    repository.findFavorites(userId);
    verify(jdbc).query(anyString(), captor.capture(), eq(userId));

    ResultSet rs = mock(ResultSet.class);
    when(rs.getObject("user_id", UUID.class)).thenReturn(userId);
    when(rs.getString("skill_key")).thenReturn("k1");
    when(rs.getInt("fav_version")).thenReturn(2);
    when(rs.getString("name")).thenReturn("Skill 1");
    when(rs.getString("description")).thenReturn("Desc");
    when(rs.getInt("current_version")).thenReturn(2);
    when(rs.getBoolean("is_available")).thenReturn(true);

    var fav = captor.getValue().mapRow(rs, 1);
    assertThat(fav.userId()).isEqualTo(userId);
    assertThat(fav.skillKey()).isEqualTo("k1");
    assertThat(fav.version()).isEqualTo(2);
    assertThat(fav.name()).isEqualTo("Skill 1");
    assertThat(fav.description()).isEqualTo("Desc");
    assertThat(fav.currentSkillVersion()).isEqualTo(2);
    assertThat(fav.isVersionMatching()).isTrue();
    assertThat(fav.isAvailable()).isTrue();
  }

  @Test
  void findClones_executesQuery() {
    repository.findClones("orig");
    verify(jdbc).query(anyString(), any(RowMapper.class), eq("orig"));
  }

  @Test
  void computeSha256_generatesHash() {
    String hash1 = EvaluatorSkillRepository.computeSha256("test instructions");
    String hash2 = EvaluatorSkillRepository.computeSha256("test instructions");
    assertThat(hash1).isNotEmpty().isEqualTo(hash2);
    assertThat(EvaluatorSkillRepository.computeSha256(null)).isEmpty();
  }

  @Test
  void listCatalog_withCallerAndOptionalTag() {
    UUID userId = UUID.randomUUID();
    EvaluatorSkill s1 = new EvaluatorSkill("k1", "N1", "D", "T", "I", true);
    when(jdbc.query(anyString(), any(RowMapper.class), eq(userId), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID), eq("tag1")))
        .thenReturn(List.of(s1));
    when(jdbc.query(anyString(), any(RowMapper.class), eq(userId), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)))
        .thenReturn(List.of(s1));

    var tagged = repository.listCatalog(userId, "tag1");
    assertThat(tagged).containsExactly(s1);

    var untagged = repository.listCatalog(userId, null);
    assertThat(untagged).containsExactly(s1);

    var emptyTag = repository.listCatalog(userId, "  ");
    assertThat(emptyTag).containsExactly(s1);
  }

  @Test
  void saveSkill_failsInsteadOfPretendingWhenTheKeyBelongsToAnotherOrganizationOrTheCatalog() {
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
    EvaluatorSkill taken = new EvaluatorSkill("taken", "N", "D", "T", "I", true);

    assertThatThrownBy(() -> repository.saveSkill(taken)).isInstanceOf(CodedException.class);
  }

  @Test
  void saveSkill_and_updateCourseSkills_withActiveKeys() {
    UUID courseId = UUID.randomUUID();
    EvaluatorSkill s1 = new EvaluatorSkill("k1", "N1", "D", "T", "I", true);
    when(jdbc.query(anyString(), any(RowMapper.class), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of(s1));

    repository.updateCourseSkills(courseId, List.of("k1"));
    verify(jdbc).update(anyString(), eq(courseId), eq("k1"), eq(true));

    EvaluatorSkill sWithHash = new EvaluatorSkill(
        "k2", "N2", "D", "T", "I", true, null, 1, "PUBLIC", "AVAILABLE", null, "custom-hash", 1, null, null, false);
    repository.saveSkill(sWithHash);
    verify(jdbc).update(
        anyString(),
        eq("k2"), eq("N2"), eq("D"), eq("T"), eq("I"), eq(true),
        any(), eq(1), eq("PUBLIC"), eq("AVAILABLE"), any(),
        eq("custom-hash"), eq(1), any(), any(), eq(false), any());
  }

  @Test
  void isFavorite_returnsFalseOnNullUser() {
    assertThat(repository.isFavorite(null, "k1")).isFalse();
  }

  @Test
  void countCourseUsages_returnsZeroWhenJdbcReturnsNull() {
    when(jdbc.queryForObject(anyString(), eq(Integer.class), eq("k1"))).thenReturn(null);
    assertThat(repository.countCourseUsages("k1")).isEqualTo(0);
  }

  @Test
  void cloneSkill_handlesBlankNameAndNullOrigin() {
    UUID authorId = UUID.randomUUID();
    UUID sourceVersionId = UUID.randomUUID();
    EvaluatorSkill origin = new EvaluatorSkill("orig", "Orig", "D", "PROMPT", "inst", true);
    when(jdbc.query(anyString(), any(RowMapper.class), eq("orig"), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of(origin));
    when(jdbc.query(contains("select v.skill_version_id"), any(RowMapper.class), eq("orig")))
        .thenReturn(List.of(sourceVersionId));

    EvaluatorSkill clone = repository.cloneSkill("orig", "clone-key", " ", authorId);
    assertThat(clone.name()).isEqualTo("Orig (Copia)");

    when(jdbc.query(anyString(), any(RowMapper.class), eq("missing"), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of());
    assertThatThrownBy(() -> repository.cloneSkill("missing", "clone-key", "name", authorId))
        .isInstanceOfSatisfying(
            CodedException.class,
            e ->
                assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value())
                    .isEqualTo("LLM_SKILL_ORIGIN_NOT_FOUND:422"));
  }

  @Test
  void cloneSkill_rejectsPrivateOrigin() {
    UUID authorId = UUID.randomUUID();
    EvaluatorSkill privateOrigin =
        new EvaluatorSkill(
            "orig", "Orig", "D", "PROMPT", "inst", true, authorId, 1, "PRIVATE", "AVAILABLE",
            null, "", 0, null, null, false);
    when(jdbc.query(anyString(), any(RowMapper.class), eq("orig"), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of(privateOrigin));

    // D-120: sólo se clonan skills públicas; clonar una privada filtraría su
    // contenido a quien no es su autor.
    assertThatThrownBy(() -> repository.cloneSkill("orig", "copy", "n", UUID.randomUUID()))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_SKILL_SOURCE_NOT_PUBLIC:422"))
        .hasMessageContaining("públicas");
  }

  @Test
  void cloneSkill_codesTheLegacyFailuresWithTheirParams() {
    UUID authorId = UUID.randomUUID();
    EvaluatorSkill privateOrigin =
        new EvaluatorSkill(
            "orig", "Orig", "D", "PROMPT", "inst", true, authorId, 1, "PRIVATE", "AVAILABLE",
            null, "", 0, null, null, false);
    when(jdbc.query(anyString(), any(RowMapper.class), eq("orig"), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of(privateOrigin));

    assertThatThrownBy(() -> repository.cloneSkill("orig", "copy", "n", authorId))
        .isInstanceOfSatisfying(
            CodedException.class,
            e ->
                assertThat(e.params())
                    .containsEntry("originKey", "orig")
                    .containsEntry("visibility", "PRIVATE"));
  }

  @Test
  void cloneSkill_reportsAMissingSourceVersionAsConflict() {
    EvaluatorSkill origin = new EvaluatorSkill("orig", "Orig", "D", "PROMPT", "inst", true);
    when(jdbc.query(anyString(), any(RowMapper.class), eq("orig"), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of(origin));
    when(jdbc.query(contains("select v.skill_version_id"), any(RowMapper.class), eq("orig")))
        .thenReturn(List.of());

    assertThatThrownBy(() -> repository.cloneSkill("orig", "copy", "n", UUID.randomUUID()))
        .hasMessage("SKILL_SOURCE_VERSION_NOT_FOUND")
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value())
                  .isEqualTo("SKILL_VERSION_NOT_FOUND:409");
              assertThat(e.params()).containsEntry("skillKey", "orig");
            });
  }

  @Test
  void cloneSkill_rejectsUnsafeOriginBeforePersistingRawContent() {
    UUID authorId = UUID.randomUUID();
    EvaluatorSkill origin = new EvaluatorSkill("unsafe", "Unsafe", "D", "PROMPT",
        "<script>alert('raw')</script>", true);
    when(jdbc.query(anyString(), any(RowMapper.class), eq("unsafe"), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of(origin));

    assertThatThrownBy(() -> repository.cloneSkill("unsafe", "copy", "Copy", authorId))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContentRejected.class);
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test
  void cloneSkill_rejectsTargetKeyAlreadyInUse() {
    UUID authorId = UUID.randomUUID();
    EvaluatorSkill origin = new EvaluatorSkill("orig", "Orig", "D", "PROMPT", "inst", true);
    EvaluatorSkill other = new EvaluatorSkill("taken", "Otra", "D", "PROMPT", "otro", true);
    when(jdbc.query(anyString(), any(RowMapper.class), eq("orig"), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of(origin));
    when(jdbc.query(anyString(), any(RowMapper.class), eq("taken"), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of(other));

    // saveSkill() hace upsert: sin esta comprobación, clonar sobre una clave
    // existente sobrescribía la skill de otro autor en lugar de fallar.
    assertThatThrownBy(() -> repository.cloneSkill("orig", "taken", "n", authorId))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_SKILL_TARGET_ALREADY_EXISTS:422"))
        .hasMessageContaining("ya está en uso");

    verify(jdbc, never()).update(anyString(), eq("taken"), any(), any(), any(), any(), any(), any(), any(),
        any(), any(), any(), any(), any(), any(), any(), any());
  }

  @Test
  void mapSkill_handlesNullDefaults() throws SQLException {
    ArgumentCaptor<RowMapper<EvaluatorSkill>> captor = ArgumentCaptor.forClass(RowMapper.class);
    when(jdbc.query(anyString(), captor.capture(), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn(List.of());
    repository.listCatalog();

    ResultSet rs = mock(ResultSet.class);
    when(rs.getString("skill_key")).thenReturn("k1");
    when(rs.getString("name")).thenReturn("N1");
    when(rs.getString("description")).thenReturn("D");
    when(rs.getString("tool_type")).thenReturn("T");
    when(rs.getString("system_instruction")).thenReturn("I");
    when(rs.getBoolean("enabled_by_default")).thenReturn(false);
    when(rs.getInt("version")).thenReturn(0);
    when(rs.getString("visibility")).thenReturn(null);
    when(rs.getString("state")).thenReturn(" ");
    when(rs.getString("content_hash")).thenReturn(null);
    when(rs.getTimestamp("published_at")).thenReturn(null);

    EvaluatorSkill mapped = captor.getValue().mapRow(rs, 1);
    assertThat(mapped.version()).isEqualTo(1);
    assertThat(mapped.visibility()).isEqualTo("PUBLIC");
    assertThat(mapped.state()).isEqualTo("AVAILABLE");
    assertThat(mapped.contentHash()).isEmpty();
    assertThat(mapped.publishedAt()).isNull();
  }

  @Test
  void mapCourseSkill_handlesNullDefaults() throws SQLException {
    UUID courseId = UUID.randomUUID();
    ArgumentCaptor<RowMapper<CourseSkillView>> captor = ArgumentCaptor.forClass(RowMapper.class);
    when(jdbc.query(anyString(), captor.capture(), eq(courseId), eq(courseId))).thenReturn(List.of());
    repository.findCourseSkills(courseId);

    ResultSet rs = mock(ResultSet.class);
    when(rs.getString("skill_key")).thenReturn("k1");
    when(rs.getString("name")).thenReturn("N1");
    when(rs.getString("description")).thenReturn("D");
    when(rs.getString("tool_type")).thenReturn("T");
    when(rs.getString("system_instruction")).thenReturn("I");
    when(rs.getBoolean("is_active")).thenReturn(true);
    when(rs.getInt("version")).thenReturn(-1);
    when(rs.getString("visibility")).thenReturn("");
    when(rs.getString("state")).thenReturn(null);
    when(rs.getString("content_hash")).thenReturn(null);
    when(rs.getTimestamp("published_at")).thenReturn(null);

    CourseSkillView mapped = captor.getValue().mapRow(rs, 1);
    assertThat(mapped.version()).isEqualTo(1);
    assertThat(mapped.visibility()).isEqualTo("PUBLIC");
    assertThat(mapped.state()).isEqualTo("AVAILABLE");
    assertThat(mapped.contentHash()).isEmpty();
    assertThat(mapped.publishedAt()).isNull();
  }
}
