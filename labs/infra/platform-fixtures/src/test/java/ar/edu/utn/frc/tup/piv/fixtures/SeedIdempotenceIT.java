package ar.edu.utn.frc.tup.piv.fixtures;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** Re-ejecutar el seed V2 no duplica ni altera filas: los UUID son estables. */
class SeedIdempotenceIT extends AbstractPostgresIT {

  private static final String COUNT_MEMBERSHIPS = "SELECT count(*) FROM cohort_membership";
  private static final String COUNT_USERS = "SELECT count(*) FROM fixture_user";

  @Autowired
  private JdbcTemplate jdbc;

  @Test
  void reejecutarElSeedNoCambiaLosConteos() {
    Integer memberships = jdbc.queryForObject(COUNT_MEMBERSHIPS, Integer.class);
    Integer users = jdbc.queryForObject(COUNT_USERS, Integer.class);

    ResourceDatabasePopulator populator = new ResourceDatabasePopulator(
        new ClassPathResource("db/migration/V2__seed_fixtures.sql"));
    populator.execute(jdbc.getDataSource());

    assertThat(jdbc.queryForObject(COUNT_MEMBERSHIPS, Integer.class)).isEqualTo(memberships);
    assertThat(jdbc.queryForObject(COUNT_USERS, Integer.class)).isEqualTo(users);
    assertThat(users).isEqualTo(4);
  }
}
