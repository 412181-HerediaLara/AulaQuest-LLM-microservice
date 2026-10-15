package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveProfileSnapshotPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CompiledEffectiveEvaluationProfile;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JDBC adapter for the existing V71 profile snapshot table. */
@Repository
public class EffectiveProfileSnapshotJdbcAdapter implements EffectiveProfileSnapshotPort {
  /** JDBC executor for the llm schema. */
  private final JdbcTemplate jdbc;

  /** Creates the adapter for the application JDBC template.
   * @param jdbcParam configured JDBC template
   */
  public EffectiveProfileSnapshotJdbcAdapter(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Persists the profile in the existing V71 snapshot table.
   * @param profile compiled immutable profile
   * @param courseId course/cohort partition
   * @param requestId request correlation id
   * @param traceparent W3C trace context
   * @return stable snapshot identifier
   */
  @Override
  @Transactional
  public UUID save(CompiledEffectiveEvaluationProfile profile, UUID courseId,
      String requestId, String traceparent) {
    if (!profile.courseId().equals(courseId)) {
      throw new IllegalArgumentException("Snapshot course must match compiled profile course");
    }
    UUID id = UUID.nameUUIDFromBytes((courseId + "|" + profile.profileHash())
        .getBytes(StandardCharsets.UTF_8));
    jdbc.update("""
        insert into llm.evaluation_profile_snapshots
          (id, course_id, profile_hash, profile_version, profile_content)
        values (?, ?, ?, ?, ?::jsonb)
        on conflict (id) do nothing
        """, id, courseId, profile.profileHash(), profile.profileVersion(), profile.canonicalContent());
    return id;
  }
}
