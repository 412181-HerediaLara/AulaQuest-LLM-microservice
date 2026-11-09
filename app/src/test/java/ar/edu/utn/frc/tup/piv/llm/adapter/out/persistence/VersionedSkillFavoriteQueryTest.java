package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class VersionedSkillFavoriteQueryTest {
  @Test
  void tracedFavoriteSelectsVisibilityForTheRequestedVersionOnly() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    VersionedSkillRepository repository = new VersionedSkillRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID userId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();

    repository.addFavorite(userId, versionId, false, "request-1", "trace-1");

    verify(jdbc).update(contains("where v.skill_version_id=?"), eq(userId), eq(versionId),
        eq(false), eq(versionId));
  }
}
