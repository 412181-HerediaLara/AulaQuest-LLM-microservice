package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class InstitutionalGoldenSetSeedRepositoryTest {
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final InstitutionalGoldenSetSeedRepository repository =
      new InstitutionalGoldenSetSeedRepository(jdbc);

  @Test
  void takesTheSeedingLock() {
    repository.lockSeeding("key");

    verify(jdbc).queryForList(contains("pg_advisory_xact_lock"), eq("key"));
  }

  @Test
  void checksForAPlatformFamilyByName() {
    when(jdbc.queryForObject(contains("golden_set_families"), eq(Integer.class), eq(TestOrganization.ID), eq("DEMO")))
        .thenReturn(1);

    assertThat(repository.platformFamilyExists(TestOrganization.ID, "DEMO")).isTrue();
  }

  @Test
  void createsAPublishedPlatformFamilyWithItsCases() {
    var actor = UUID.randomUUID();
    var cases = List.of(
        new InstitutionalGoldenSetSeedRepository.SeedCase("[]", "{}", "{}"),
        new InstitutionalGoldenSetSeedRepository.SeedCase("[]", "{}", "{}"));

    UUID version = repository.createPublishedPlatformFamily(TestOrganization.ID, "DEMO", actor, cases);

    assertThat(version).isNotNull();
    verify(jdbc).update(contains("golden_set_families"), any(UUID.class), eq("DEMO"), eq(actor),
        eq(TestOrganization.ID));
    verify(jdbc).update(contains("'PUBLISHED'"), any(UUID.class), any(UUID.class), eq(actor));
    verify(jdbc, times(2)).update(contains("golden_set_cases"), any(UUID.class), eq(version),
        any(Integer.class), anyString(), anyString(), anyString());
  }
}
