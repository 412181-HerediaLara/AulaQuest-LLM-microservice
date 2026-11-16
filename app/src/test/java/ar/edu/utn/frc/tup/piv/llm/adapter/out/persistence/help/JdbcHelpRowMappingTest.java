package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatMessage;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSession;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSearchResult;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Cubre los mapeadores de filas y las ramas de los repositorios JDBC de ayuda. */
class JdbcHelpRowMappingTest {

  private static final Instant NOW = Instant.parse("2026-11-01T10:00:00Z");

  /** JdbcTemplate que aplica el RowMapper recibido a la fila indicada. */
  private static JdbcTemplate jdbcReturning(ResultSet rs) {
    return mock(JdbcTemplate.class, invocation -> {
      String name = invocation.getMethod().getName();
      Object[] args = invocation.getArguments();
      if (args.length > 1 && args[1] instanceof RowMapper<?> mapper) {
        Object row = mapper.mapRow(rs, 0);
        return "queryForObject".equals(name) ? row : List.of(row);
      }
      if (invocation.getMethod().getReturnType() == int.class) {
        return 1;
      }
      return null;
    });
  }

  private static ResultSet manualRow(Timestamp created, Timestamp activated) throws SQLException {
    ResultSet rs = mock(ResultSet.class);
    UUID id = UUID.randomUUID();
    when(rs.getObject("id", UUID.class)).thenReturn(id);
    when(rs.getString("scope")).thenReturn("PLATFORM");
    when(rs.getObject("organization_id", UUID.class)).thenReturn(null);
    when(rs.getString("audience")).thenReturn("ADMIN");
    when(rs.getInt("version")).thenReturn(3);
    when(rs.getString("status")).thenReturn("ACTIVE");
    when(rs.getString("file_name")).thenReturn("manual.pdf");
    when(rs.getLong("file_size_bytes")).thenReturn(900L);
    when(rs.getInt("page_count")).thenReturn(7);
    when(rs.getInt("chunk_count")).thenReturn(11);
    when(rs.getBytes("pdf_bytes")).thenReturn(new byte[] {1});
    when(rs.getString("failure_reason")).thenReturn(null);
    when(rs.getObject("uploaded_by", UUID.class)).thenReturn(UUID.randomUUID());
    when(rs.getTimestamp("created_at")).thenReturn(created);
    when(rs.getTimestamp("activated_at")).thenReturn(activated);
    return rs;
  }

  @Test
  void manualRowMapsTimestampsWhenPresent() throws SQLException {
    var repo = new JdbcHelpManualRepository(
        jdbcReturning(manualRow(Timestamp.from(NOW), Timestamp.from(NOW.plusSeconds(5)))));

    HelpManual manual = repo.findById(UUID.randomUUID()).orElseThrow();

    assertThat(manual.audience()).isEqualTo(HelpAudience.ADMIN);
    assertThat(manual.status()).isEqualTo(HelpManualStatus.ACTIVE);
    assertThat(manual.version()).isEqualTo(3);
    assertThat(manual.pageCount()).isEqualTo(7);
    assertThat(manual.chunkCount()).isEqualTo(11);
    assertThat(manual.createdAt()).isEqualTo(NOW);
    assertThat(manual.activatedAt()).isEqualTo(NOW.plusSeconds(5));
  }

  @Test
  void manualRowKeepsNullTimestamps() throws SQLException {
    var repo = new JdbcHelpManualRepository(jdbcReturning(manualRow(null, null)));

    HelpManual manual = repo.findActive(HelpAudience.ADMIN, UUID.randomUUID()).orElseThrow();

    assertThat(manual.createdAt()).isNull();
    assertThat(manual.activatedAt()).isNull();
  }

  @Test
  void findAllAppliesEveryFilterAndMapsRows() throws SQLException {
    JdbcTemplate jdbc = jdbcReturning(manualRow(Timestamp.from(NOW), null));
    var repo = new JdbcHelpManualRepository(jdbc);

    List<HelpManual> filtered = repo.findAll(HelpAudience.ADMIN, HelpManualStatus.ACTIVE, UUID.randomUUID());
    List<HelpManual> open = repo.findAll(null, null, null);

    assertThat(filtered).hasSize(1);
    assertThat(open).hasSize(1);
    assertThat(filtered.get(0).fileName()).isEqualTo("manual.pdf");
  }

  @Test
  void saveFillsCreatedAtAndKeepsActivatedAtWhenPresent() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var repo = new JdbcHelpManualRepository(jdbc);
    HelpManual manual = new HelpManual(
        UUID.randomUUID(), HelpScope.PLATFORM, null, HelpAudience.ADMIN, 1, HelpManualStatus.ACTIVE,
        "m.pdf", 1, 1, 1, new byte[] {1}, null, UUID.randomUUID(), null, NOW, HelpSourceFormat.PDF, null);

    assertThat(repo.save(manual)).isSameAs(manual);

    verify(jdbc).update(contains("INSERT INTO llm.help_manuals"), any(Object[].class));
  }

  @Test
  void nextVersionFallsBackToOneWhenTheQueryReturnsNull() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var repo = new JdbcHelpManualRepository(jdbc);

    assertThat(repo.nextVersion(HelpAudience.ADMIN, null)).isEqualTo(1);
    assertThat(repo.nextVersion(HelpAudience.ADMIN, UUID.randomUUID())).isEqualTo(1);
  }

  @Test
  void existsIndexingHandlesNullAndPositiveCounts() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    UUID org = UUID.randomUUID();
    when(jdbc.queryForObject(contains("organization_id IS NULL"), eq(Integer.class), anyString()))
        .thenReturn(null);
    when(jdbc.queryForObject(contains("organization_id = ?"), eq(Integer.class), anyString(), eq(org)))
        .thenReturn(2);
    var repo = new JdbcHelpManualRepository(jdbc);

    assertThat(repo.existsIndexing(HelpAudience.ADMIN, null)).isFalse();
    assertThat(repo.existsIndexing(HelpAudience.ADMIN, org)).isTrue();
  }

  @Test
  void updateStatusAcceptsAMissingActivationInstant() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var repo = new JdbcHelpManualRepository(jdbc);
    UUID id = UUID.randomUUID();

    repo.updateStatus(id, HelpManualStatus.FAILED, "boom", null);
    repo.updateStatus(id, HelpManualStatus.ACTIVE, null, NOW);

    verify(jdbc).update(contains("UPDATE llm.help_manuals SET status"), eq("FAILED"), eq("boom"),
        eq(null), eq(id));
    verify(jdbc).update(contains("UPDATE llm.help_manuals SET status"), eq("ACTIVE"), eq(null),
        eq(Timestamp.from(NOW)), eq(id));
  }

  @Test
  void sessionRowMapsEveryColumn() throws SQLException {
    ResultSet rs = mock(ResultSet.class);
    UUID id = UUID.randomUUID();
    when(rs.getObject("id", UUID.class)).thenReturn(id);
    when(rs.getObject("organization_id", UUID.class)).thenReturn(UUID.randomUUID());
    when(rs.getObject("user_id", UUID.class)).thenReturn(UUID.randomUUID());
    when(rs.getString("audience")).thenReturn("STUDENT");
    when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
    when(rs.getTimestamp("last_activity_at")).thenReturn(Timestamp.from(NOW.plusSeconds(1)));
    when(rs.getTimestamp("expires_at")).thenReturn(Timestamp.from(NOW.plusSeconds(2)));
    when(rs.getString("last_feature_number")).thenReturn("1.1");
    when(rs.getString("pending_options")).thenReturn("[\"1.1\"]");
    when(rs.getString("pending_continuation")).thenReturn("resto");
    var repo = new JdbcHelpChatSessionRepository(jdbcReturning(rs));

    Optional<HelpChatSession> found =
        repo.findByIdAndOrganizationAndUser(id, UUID.randomUUID(), UUID.randomUUID());

    assertThat(found).isPresent();
    assertThat(found.get().audience()).isEqualTo(HelpAudience.STUDENT);
    assertThat(found.get().lastFeatureNumber()).isEqualTo("1.1");
    assertThat(found.get().expiresAt()).isEqualTo(NOW.plusSeconds(2));
  }

  @Test
  void sessionUpdatesIssueTheExpectedStatements() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var repo = new JdbcHelpChatSessionRepository(jdbc);
    UUID id = UUID.randomUUID();

    repo.updateActivity(id, NOW, NOW.plusSeconds(60), null);
    repo.updatePending(id, null, null);

    verify(jdbc).update(contains("last_activity_at"), eq(Timestamp.from(NOW)),
        eq(Timestamp.from(NOW.plusSeconds(60))), eq(null), eq(id));
    verify(jdbc).update(contains("pending_options"), eq(null), eq(null), eq(id));
  }

  @Test
  void messageRowMapsEveryColumn() throws SQLException {
    ResultSet rs = mock(ResultSet.class);
    UUID id = UUID.randomUUID();
    UUID sessionId = UUID.randomUUID();
    when(rs.getObject("id", UUID.class)).thenReturn(id);
    when(rs.getObject("session_id", UUID.class)).thenReturn(sessionId);
    when(rs.getString("role")).thenReturn("user");
    when(rs.getString("content")).thenReturn("hola");
    when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
    var repo = new JdbcHelpChatMessageRepository(jdbcReturning(rs));

    List<HelpChatMessage> messages = repo.findBySessionIdOrderByCreatedAtAsc(sessionId);

    assertThat(messages).singleElement().satisfies(m -> {
      assertThat(m.id()).isEqualTo(id);
      assertThat(m.sessionId()).isEqualTo(sessionId);
      assertThat(m.content()).isEqualTo("hola");
      assertThat(m.createdAt()).isEqualTo(NOW);
    });
  }

  private static ResultSet sectionRow() throws SQLException {
    ResultSet rs = mock(ResultSet.class);
    when(rs.getObject("id", UUID.class)).thenReturn(UUID.randomUUID());
    when(rs.getObject("manual_id", UUID.class)).thenReturn(UUID.randomUUID());
    when(rs.getInt("page_number")).thenReturn(4);
    when(rs.getInt("chunk_index")).thenReturn(9);
    when(rs.getString("content")).thenReturn("contenido");
    when(rs.getDouble("similarity")).thenReturn(0.8);
    when(rs.getInt("group_number")).thenReturn(12);
    when(rs.getString("group_title")).thenReturn("Monitoreo");
    when(rs.getString("feature_number")).thenReturn("12.2");
    when(rs.getString("feature_title")).thenReturn("Umbrales");
    when(rs.getString("block_type")).thenReturn("PROCEDIMIENTO");
    return rs;
  }

  @Test
  void searchTopKMapsSimilarityAndSection() throws SQLException {
    var repo = new JdbcHelpManualChunkRepository(jdbcReturning(sectionRow()));

    List<HelpSearchResult> hits =
        repo.searchTopK(HelpAudience.ADMIN, UUID.randomUUID(), new float[] {0.1f, 0.2f}, 3);

    assertThat(hits).singleElement().satisfies(hit -> {
      assertThat(hit.similarity()).isEqualTo(0.8);
      assertThat(hit.pageNumber()).isEqualTo(4);
      assertThat(hit.section().featureNumber()).isEqualTo("12.2");
      assertThat(hit.section().blockType()).isEqualTo(HelpBlockType.PROCEDIMIENTO);
    });
  }

  @Test
  void searchTopKReturnsEmptyOnInvalidArguments() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var repo = new JdbcHelpManualChunkRepository(jdbc);
    float[] vector = {0.1f};

    assertThat(repo.searchTopK(null, UUID.randomUUID(), vector, 1)).isEmpty();
    assertThat(repo.searchTopK(HelpAudience.ADMIN, UUID.randomUUID(), null, 1)).isEmpty();
    assertThat(repo.searchTopK(HelpAudience.ADMIN, UUID.randomUUID(), vector, 0)).isEmpty();
  }

  @Test
  void findFeatureBlocksMapsEachBlock() throws SQLException {
    var repo = new JdbcHelpManualChunkRepository(jdbcReturning(sectionRow()));

    List<HelpManualChunk> blocks = repo.findFeatureBlocks(HelpAudience.ADMIN, UUID.randomUUID(), "12.2");

    assertThat(blocks).singleElement().satisfies(block -> {
      assertThat(block.chunkIndex()).isEqualTo(9);
      assertThat(block.content()).isEqualTo("contenido");
      assertThat(block.section().featureTitle()).isEqualTo("Umbrales");
      assertThat(block.embedding()).isNull();
    });
  }

  @Test
  void listFeaturesWorksWithAndWithoutAGroupFilter() throws SQLException {
    var repo = new JdbcHelpManualChunkRepository(jdbcReturning(sectionRow()));
    UUID org = UUID.randomUUID();

    List<HelpFeatureRef> all = repo.listFeatures(HelpAudience.ADMIN, org, null);
    List<HelpFeatureRef> group = repo.listFeatures(HelpAudience.ADMIN, org, 12);

    assertThat(all).containsExactly(new HelpFeatureRef(12, "Monitoreo", "12.2", "Umbrales"));
    assertThat(group).isEqualTo(all);
  }

  @Test
  void saveAllIgnoresNullOrEmptyAndStoresChunksWithoutEmbedding() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var repo = new JdbcHelpManualChunkRepository(jdbc);
    HelpSectionRef section = new HelpSectionRef(12, "Monitoreo", "12.2", "Umbrales", HelpBlockType.PROCEDIMIENTO);
    HelpManualChunk chunk = new HelpManualChunk(UUID.randomUUID(), UUID.randomUUID(), 1, 0, "texto", section, null);

    repo.saveAll(null);
    repo.saveAll(List.of());
    repo.saveAll(List.of(chunk, chunk.withEmbedding(0.1f, 0.2f)));

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<Object[]>> batch = ArgumentCaptor.forClass(List.class);
    verify(jdbc).batchUpdate(contains("INSERT INTO llm.help_manual_chunks"), batch.capture());
    assertThat(batch.getValue()).hasSize(2);
    assertThat(batch.getValue().get(0)[10]).isNull();
    assertThat(batch.getValue().get(1)[10]).isNotNull();
  }

  @Test
  void findByIdAndFindActiveAreEmptyWhenNoRowMatches() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), any(RowMapper.class), any(Object[].class)))
        .thenThrow(new org.springframework.dao.EmptyResultDataAccessException(1));
    var repo = new JdbcHelpManualRepository(jdbc);

    assertThat(repo.findById(UUID.randomUUID())).isEmpty();
    assertThat(repo.findActive(HelpAudience.ADMIN, null)).isEmpty();
    assertThat(repo.findActive(HelpAudience.ADMIN, UUID.randomUUID())).isEmpty();
  }

  @Test
  void findSummaryByIdReadsTheRowWithoutThePdfAndIsEmptyWhenMissing() throws SQLException {
    var repo = new JdbcHelpManualRepository(jdbcReturning(manualRow(java.sql.Timestamp.from(NOW), java.sql.Timestamp.from(NOW))));

    assertThat(repo.findSummaryById(UUID.randomUUID())).isPresent();

    JdbcTemplate empty = mock(JdbcTemplate.class);
    when(empty.queryForObject(anyString(), any(RowMapper.class), any(Object[].class)))
        .thenThrow(new org.springframework.dao.EmptyResultDataAccessException(1));
    assertThat(new JdbcHelpManualRepository(empty).findSummaryById(UUID.randomUUID())).isEmpty();
  }

  @Test
  void findFeatureBlocksKeepsOnlyTheFirstManualWhenTwoShareTheFeatureNumber() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    HelpSectionRef section = new HelpSectionRef(12, "Monitoreo", "12.2", "Umbrales", HelpBlockType.PROCEDIMIENTO);
    UUID organizationManual = UUID.randomUUID();
    UUID platformManual = UUID.randomUUID();
    HelpManualChunk own = new HelpManualChunk(UUID.randomUUID(), organizationManual, 1, 0, "propio", section, null);
    HelpManualChunk ownNext = new HelpManualChunk(UUID.randomUUID(), organizationManual, 1, 1, "propio 2", section, null);
    HelpManualChunk global = new HelpManualChunk(UUID.randomUUID(), platformManual, 1, 0, "global", section, null);
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of(own, ownNext, global));

    List<HelpManualChunk> blocks =
        new JdbcHelpManualChunkRepository(jdbc).findFeatureBlocks(HelpAudience.ADMIN, UUID.randomUUID(), "12.2");

    assertThat(blocks).containsExactly(own, ownNext);
  }
}
