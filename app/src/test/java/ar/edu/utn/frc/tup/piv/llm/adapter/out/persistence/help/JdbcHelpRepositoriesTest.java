package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatMessage;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSession;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import com.pgvector.PGvector;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class JdbcHelpRepositoriesTest {

  private static final HelpSectionRef SECTION =
      new HelpSectionRef(12, "Monitoreo", "12.2", "Configurar umbrales", HelpBlockType.PROCEDIMIENTO);

  @Test
  void helpManualRepositoryExecutesExpectedQueries() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var repo = new JdbcHelpManualRepository(jdbc);

    UUID id = UUID.randomUUID();
    UUID userId = UUID.randomUUID();
    HelpManual manual = new HelpManual(
        id, HelpScope.PLATFORM, null, HelpAudience.STUDENT, 1,
        HelpManualStatus.INDEXING, "manual.pdf", 500, 2, 4, new byte[] {1, 2}, null, userId, Instant.now(), null, HelpSourceFormat.PDF, null);

    // save
    repo.save(manual);
    verify(jdbc).update(
        contains("INSERT INTO llm.help_manuals"),
        eq(id), eq("PLATFORM"), isNull(), eq("STUDENT"), eq(1), eq("INDEXING"),
        eq("manual.pdf"), eq(500L), eq(2), eq(4), any(byte[].class), isNull(), eq(userId),
        any(Timestamp.class), isNull(), eq("PDF"), isNull());

    // findById
    when(jdbc.queryForObject(contains("SELECT * FROM llm.help_manuals WHERE id = ?"), any(RowMapper.class), eq(id)))
        .thenReturn(manual);
    assertThat(repo.findById(id)).contains(manual);

    // findById not found
    when(jdbc.queryForObject(contains("SELECT * FROM llm.help_manuals WHERE id = ?"), any(RowMapper.class), eq(UUID.randomUUID())))
        .thenThrow(new EmptyResultDataAccessException(1));
    assertThat(repo.findById(UUID.randomUUID())).isEmpty();

    // nextVersion
    when(jdbc.queryForObject(contains("organization_id IS NULL"), eq(Integer.class), eq("STUDENT")))
        .thenReturn(2);
    assertThat(repo.nextVersion(HelpAudience.STUDENT, null)).isEqualTo(2);

    UUID orgId = UUID.randomUUID();
    when(jdbc.queryForObject(contains("organization_id = ?"), eq(Integer.class), eq("STUDENT"), eq(orgId)))
        .thenReturn(3);
    assertThat(repo.nextVersion(HelpAudience.STUDENT, orgId)).isEqualTo(3);

    // findActive
    when(jdbc.queryForObject(contains("organization_id IS NULL"), any(RowMapper.class), eq("STUDENT")))
        .thenReturn(manual);
    assertThat(repo.findActive(HelpAudience.STUDENT, null)).contains(manual);

    when(jdbc.queryForObject(contains("organization_id = ?"), any(RowMapper.class), eq("STUDENT"), eq(orgId)))
        .thenReturn(manual);
    assertThat(repo.findActive(HelpAudience.STUDENT, orgId)).contains(manual);

    // activateIfIndexing
    repo.activateIfIndexing(id, Instant.now());
    verify(jdbc).update(contains("SET status = 'ACTIVE'"), any(Timestamp.class), eq(id));

    // deleteSuperseded
    UUID keepId = UUID.randomUUID();
    repo.deleteSuperseded(HelpAudience.STUDENT, null, keepId);
    verify(jdbc).update(contains("DELETE FROM llm.help_manuals WHERE audience = ? AND id <> ? AND status <> 'INDEXING' AND organization_id IS NULL"), eq("STUDENT"), eq(keepId));
    repo.deleteSuperseded(HelpAudience.STUDENT, orgId, keepId);
    verify(jdbc).update(contains("AND organization_id = ?"), eq("STUDENT"), eq(keepId), eq(orgId));

    // deleteById
    repo.deleteById(id);
    verify(jdbc).update(contains("DELETE FROM llm.help_manuals WHERE id = ?"), eq(id));

    // existsIndexing
    when(jdbc.queryForObject(contains("status = 'INDEXING' AND organization_id IS NULL"), eq(Integer.class), eq("STUDENT")))
        .thenReturn(1);
    when(jdbc.queryForObject(contains("status = 'INDEXING' AND organization_id = ?"), eq(Integer.class), eq("STUDENT"), eq(orgId)))
        .thenReturn(0);
    assertThat(repo.existsIndexing(HelpAudience.STUDENT, null)).isTrue();
    assertThat(repo.existsIndexing(HelpAudience.STUDENT, orgId)).isFalse();

    // touchProgress
    repo.touchProgress(id, Instant.now());
    verify(jdbc).update(contains("SET progress_at = ?"), any(Timestamp.class), eq(id));

    // updateStatus
    Instant activatedAt = Instant.now();
    repo.updateStatus(id, HelpManualStatus.ACTIVE, null, activatedAt);
    verify(jdbc).update(contains("UPDATE llm.help_manuals SET status = ?"), eq("ACTIVE"), isNull(), any(Timestamp.class), eq(id));

    // updateCounts
    repo.updateCounts(id, 5, 10);
    verify(jdbc).update(contains("UPDATE llm.help_manuals SET page_count = ?"), eq(5), eq(10), eq(id));

    // failStaleIndexing
    Instant cutoff = Instant.now();
    repo.failStaleIndexing(cutoff, "abandonada");
    verify(jdbc).update(contains("status = 'INDEXING' AND progress_at < ?"), eq("abandonada"),
        any(Timestamp.class), any(Timestamp.class));

    // findAll
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of(manual));
    assertThat(repo.findAll(HelpAudience.STUDENT, HelpManualStatus.ACTIVE, null)).containsExactly(manual);
    assertThat(repo.findAll(null, null, orgId)).containsExactly(manual);
  }

  @Test
  void helpManualChunkRepositoryExecutesBatchInsertAndSearch() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var repo = new JdbcHelpManualChunkRepository(jdbc);

    UUID manualId = UUID.randomUUID();
    float[] vector = new float[] {0.1f, 0.2f};
    var chunk = new HelpManualChunk(UUID.randomUUID(), manualId, 1, 0, "Texto", SECTION, vector);

    // saveAll
    repo.saveAll(List.of(chunk));
    verify(jdbc).batchUpdate(contains("INSERT INTO llm.help_manual_chunks"), any(List.class));

    // saveAll empty
    repo.saveAll(List.of());

    // searchTopK
    repo.searchTopK(HelpAudience.STUDENT, UUID.randomUUID(), vector, 5);
    verify(jdbc).query(
        contains("SELECT c.id, c.manual_id"),
        any(RowMapper.class),
        any(PGvector.class),
        eq("STUDENT"),
        eq("STUDENT"),
        any(UUID.class),
        any(PGvector.class),
        eq(5));

    // searchTopK with null or topK <= 0
    assertThat(repo.searchTopK(null, null, vector, 5)).isEmpty();
    assertThat(repo.searchTopK(HelpAudience.STUDENT, null, null, 5)).isEmpty();
    assertThat(repo.searchTopK(HelpAudience.STUDENT, null, vector, 0)).isEmpty();

    // findFeatureBlocks y listFeatures
    repo.findFeatureBlocks(HelpAudience.STUDENT, UUID.randomUUID(), "12.2");
    verify(jdbc).query(contains("c.feature_number = ?"), any(RowMapper.class),
        eq("STUDENT"), any(UUID.class), eq("12.2"));
    UUID featureOrg = UUID.randomUUID();
    repo.listFeatures(HelpAudience.STUDENT, featureOrg, null);
    repo.listFeatures(HelpAudience.STUDENT, featureOrg, 12);
    verify(jdbc).query(contains("c.group_number = ?"), any(RowMapper.class),
        eq(new Object[] {"STUDENT", featureOrg, "STUDENT", featureOrg, 12}));

    // deleteByManualId
    repo.deleteByManualId(manualId);
    verify(jdbc).update(contains("DELETE FROM llm.help_manual_chunks WHERE manual_id = ?"), eq(manualId));
  }

  @Test
  void helpChatSessionRepositoryExecutesExpectedQueries() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var repo = new JdbcHelpChatSessionRepository(jdbc);

    UUID id = UUID.randomUUID();
    UUID orgId = UUID.randomUUID();
    UUID userId = UUID.randomUUID();
    Instant now = Instant.now();
    var session = new HelpChatSession(id, orgId, userId, HelpAudience.STUDENT, now, now, now.plusSeconds(1800), null, null, null);

    // save
    repo.save(session);
    verify(jdbc).update(
        contains("INSERT INTO llm.help_chat_sessions"),
        eq(id), eq(orgId), eq(userId), eq("STUDENT"), any(Timestamp.class), any(Timestamp.class), any(Timestamp.class),
        isNull());

    // findByIdAndOrganizationAndUser
    when(jdbc.queryForObject(contains("SELECT * FROM llm.help_chat_sessions"), any(RowMapper.class), eq(id), eq(orgId), eq(userId)))
        .thenReturn(session);
    assertThat(repo.findByIdAndOrganizationAndUser(id, orgId, userId)).contains(session);

    // findById not found
    when(jdbc.queryForObject(contains("SELECT * FROM llm.help_chat_sessions"), any(RowMapper.class), eq(id), eq(orgId), eq(userId)))
        .thenThrow(new EmptyResultDataAccessException(1));
    assertThat(repo.findByIdAndOrganizationAndUser(id, orgId, userId)).isEmpty();

    // updateActivity
    repo.updateActivity(id, now, now.plusSeconds(1800), "12.2");
    verify(jdbc).update(contains("UPDATE llm.help_chat_sessions SET last_activity_at = ?"),
        any(Timestamp.class), any(Timestamp.class), eq("12.2"), eq(id));

    // deleteByIdAndOrganizationAndUser
    repo.deleteByIdAndOrganizationAndUser(id, orgId, userId);
    verify(jdbc).update(contains("DELETE FROM llm.help_chat_sessions WHERE id = ?"), eq(id), eq(orgId), eq(userId));

    // deleteExpired
    repo.deleteExpired(now);
    verify(jdbc).update(contains("DELETE FROM llm.help_chat_sessions WHERE expires_at < ?"), any(Timestamp.class));
  }

  @Test
  void helpChatMessageRepositoryExecutesExpectedQueries() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var repo = new JdbcHelpChatMessageRepository(jdbc);

    UUID id = UUID.randomUUID();
    UUID sessionId = UUID.randomUUID();
    var message = new HelpChatMessage(id, sessionId, "user", "Hola", Instant.now());

    // save
    repo.save(message);
    verify(jdbc).update(
        contains("INSERT INTO llm.help_chat_messages"),
        eq(id), eq(sessionId), eq("user"), eq("Hola"), any(Timestamp.class));

    // findBySessionIdOrderByCreatedAtAsc
    when(jdbc.query(contains("SELECT * FROM llm.help_chat_messages"), any(RowMapper.class), eq(sessionId)))
        .thenReturn(List.of(message));
    assertThat(repo.findBySessionIdOrderByCreatedAtAsc(sessionId)).containsExactly(message);

    // deleteBySessionId
    repo.deleteBySessionId(sessionId);
    verify(jdbc).update(contains("DELETE FROM llm.help_chat_messages WHERE session_id = ?"), eq(sessionId));
  }
}
