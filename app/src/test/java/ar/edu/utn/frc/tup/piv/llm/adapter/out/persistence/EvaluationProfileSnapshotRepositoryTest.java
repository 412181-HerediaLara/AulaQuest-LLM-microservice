package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationProfileSnapshotRepository.EvaluationProfileSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationProfileSnapshotPort.RubricIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationProfileSnapshotAssembler.CanonicalProfile;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Persistencia idempotente del snapshot de perfil (V55, F4-03). */
class EvaluationProfileSnapshotRepositoryTest {

  private JdbcTemplate jdbc;
  private EvaluationProfileSnapshotRepository repository;

  @BeforeEach
  void setUp() {
    jdbc = mock(JdbcTemplate.class);
    repository = new EvaluationProfileSnapshotRepository(jdbc);
  }

  @Test
  void readRubricIdentity_mapsScopeAndKind() {
    UUID version = UUID.randomUUID();
    when(jdbc.query(anyString(), any(RowMapper.class), eq(version)))
        .thenReturn(List.of(new RubricIdentity("PLATFORM", "DEFAULT_INSTITUTIONAL")));

    RubricIdentity identity = repository.readRubricIdentity(version);

    assertThat(identity.familyScope()).isEqualTo("PLATFORM");
    assertThat(identity.rubricKind()).isEqualTo("DEFAULT_INSTITUTIONAL");
  }

  @Test
  void readRubricIdentity_failsWhenTheVersionDoesNotExist() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(UUID.class))).thenReturn(List.of());

    assertThatThrownBy(() -> repository.readRubricIdentity(UUID.randomUUID()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("No existe la versión de rúbrica");
  }

  @Test
  void persist_usesAContentAddressedIdAndDoesNotOverwrite() {
    UUID courseId = UUID.randomUUID();
    CanonicalProfile profile = new CanonicalProfile("v1", "a".repeat(64), "{}");
    UUID expectedId =
        UUID.nameUUIDFromBytes(
            (courseId + "|" + profile.profileHash()).getBytes(StandardCharsets.UTF_8));

    UUID id = repository.persist(courseId, profile);

    assertThat(id).isEqualTo(expectedId);
    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    verify(jdbc)
        .update(
            sql.capture(),
            eq(expectedId),
            eq(courseId),
            eq(profile.profileHash()),
            eq(profile.profileVersion()),
            eq(profile.profileContent()));
    assertThat(sql.getValue()).contains("on conflict (id) do nothing");
  }

  @Test
  void persist_givesTheSameIdToTheSameContentAcrossCalls() {
    UUID courseId = UUID.randomUUID();
    CanonicalProfile profile = new CanonicalProfile("v1", "b".repeat(64), "{}");

    UUID first = repository.persist(courseId, profile);
    UUID second = repository.persist(courseId, profile);

    assertThat(second).isEqualTo(first);
  }

  @Test
  void persist_givesDifferentIdsToDifferentCourses() {
    CanonicalProfile profile = new CanonicalProfile("v1", "c".repeat(64), "{}");

    UUID first = repository.persist(UUID.randomUUID(), profile);
    UUID second = repository.persist(UUID.randomUUID(), profile);

    assertThat(second).isNotEqualTo(first);
  }

  @Test
  void findById_mapsTheSnapshot() throws SQLException {
    UUID id = UUID.randomUUID();
    when(jdbc.query(anyString(), any(RowMapper.class), eq(id))).thenReturn(List.of());
    repository.findById(id);

    ArgumentCaptor<RowMapper<EvaluationProfileSnapshot>> captor = ArgumentCaptor.forClass(RowMapper.class);
    verify(jdbc).query(anyString(), captor.capture(), eq(id));
    ResultSet rs = mock(ResultSet.class);
    UUID courseId = UUID.randomUUID();
    when(rs.getObject("id", UUID.class)).thenReturn(id);
    when(rs.getObject("course_id", UUID.class)).thenReturn(courseId);
    when(rs.getString("profile_hash")).thenReturn("d".repeat(64));
    when(rs.getString("profile_version")).thenReturn("v1");
    when(rs.getString("profile_content")).thenReturn("{}");

    EvaluationProfileSnapshot snapshot = captor.getValue().mapRow(rs, 1);

    assertThat(snapshot.id()).isEqualTo(id);
    assertThat(snapshot.courseId()).isEqualTo(courseId);
    assertThat(snapshot.profileHash()).isEqualTo("d".repeat(64));
    assertThat(snapshot.profileVersion()).isEqualTo("v1");
    assertThat(snapshot.profileContent()).isEqualTo("{}");
  }

  @Test
  void findById_returnsEmptyWhenThereIsNoRow() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(UUID.class))).thenReturn(List.of());

    Optional<EvaluationProfileSnapshot> snapshot = repository.findById(UUID.randomUUID());

    assertThat(snapshot).isEmpty();
  }
}
