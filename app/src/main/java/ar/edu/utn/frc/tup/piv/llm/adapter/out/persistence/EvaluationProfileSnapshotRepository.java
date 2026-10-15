package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationProfileSnapshotAssembler.CanonicalProfile;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationProfileSnapshotPort;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Persistencia inmutable de snapshots de perfil de evaluación capturados al
 * encolar (V55, F4-03). El snapshot se deduplica por curso y hash de contenido:
 * un replay converge al mismo registro sin duplicarlo ni mutarlo. */
@Repository
public class EvaluationProfileSnapshotRepository implements EvaluationProfileSnapshotPort {

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public EvaluationProfileSnapshotRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Lee el alcance de familia y el tipo de rúbrica de una versión publicada.
   * @param rubricVersionId versión de rúbrica a consultar
   * @return alcance de familia y tipo de rúbrica
   * @throws IllegalStateException si la versión no existe */
  @Override
  public EvaluationProfileSnapshotPort.RubricIdentity readRubricIdentity(UUID rubricVersionId) {
    return jdbc
        .query(
            """
            select f.scope, v.rubric_kind from llm.rubric_version_v2 v
            join llm.rubric_families f on f.id = v.family_id
            where v.id = ?
            """,
            (rs, row) -> new EvaluationProfileSnapshotPort.RubricIdentity(rs.getString("scope"), rs.getString("rubric_kind")),
            rubricVersionId)
        .stream()
        .findFirst()
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "No existe la versión de rúbrica " + rubricVersionId + " para capturar el perfil"));
  }

  /** Inserta el snapshot de forma idempotente. El id se deriva del curso y del
   * hash del contenido, así que un replay converge al mismo registro sin
   * duplicarlo ni mutar el ya persistido.
   * @param courseId partición de curso/cohorte del intento
   * @param profile JSON canónico, hash y versión de la rúbrica
   * @return el id del snapshot persistido o del ya existente */
  @Transactional
  @Override
  public UUID persist(UUID courseId, CanonicalProfile profile) {
    UUID id = deterministicId(courseId, profile.profileHash());
    jdbc.update(
        """
        insert into llm.evaluation_profile_snapshots
          (id, course_id, profile_hash, profile_version, profile_content)
        values (?, ?, ?, ?, ?::jsonb)
        on conflict (id) do nothing
        """,
        id,
        courseId,
        profile.profileHash(),
        profile.profileVersion(),
        profile.profileContent());
    return id;
  }

  /** Busca un snapshot por id.
   * @param snapshotId id del snapshot
   * @return el snapshot persistido si existe */
  public Optional<EvaluationProfileSnapshot> findById(UUID snapshotId) {
    return jdbc
        .query(
            """
            select id, course_id, profile_hash, profile_version, profile_content::text as profile_content
            from llm.evaluation_profile_snapshots
            where id = ?
            """,
            (rs, row) ->
                new EvaluationProfileSnapshot(
                    rs.getObject("id", UUID.class),
                    rs.getObject("course_id", UUID.class),
                    rs.getString("profile_hash"),
                    rs.getString("profile_version"),
                    rs.getString("profile_content")),
            snapshotId)
        .stream()
        .findFirst();
  }

  private UUID deterministicId(UUID courseId, String profileHash) {
    return UUID.nameUUIDFromBytes((courseId + "|" + profileHash).getBytes(StandardCharsets.UTF_8));
  }

  /** Snapshot inmutable de perfil de evaluación.
   * @param id id del snapshot
   * @param courseId partición de curso/cohorte (deuda de nombre, ver F4-03)
   * @param profileHash SHA-256 hex del contenido canónico
   * @param profileVersion versión de rúbrica como string
   * @param profileContent JSON canónico del perfil */
  public record EvaluationProfileSnapshot(
      UUID id, UUID courseId, String profileHash, String profileVersion, String profileContent) { }
}
