package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** M3 (V228) sobre una base V227: aborta si queda una key USER activa sin organización y, una vez
 * aplicada, una key activa exige organización mientras una inactiva puede no tenerla. */
class FlywayV228ActiveKeysOrganizationTest {
  private static final UUID DEFAULT_ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID ORG_A = UUID.fromString("a0000000-0000-4000-8000-00000000000a");

  @Test
  void abortsWhileAnActiveUserKeyHasNoOrganizationAndThenEnforcesTheCheck() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      flyway(postgres, "227").migrate();
      JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
      UUID orphan = userKey(jdbc, null, "ACTIVE");
      userKey(jdbc, null, "DISABLED");
      userKey(jdbc, ORG_A, "ACTIVE");

      assertThatThrownBy(() -> flyway(postgres, null).migrate())
          .hasMessageContaining("V228")
          .hasMessageContaining("keys USER activas sin organización")
          .hasMessageContaining("backfill");
      assertThat(flyway(postgres, null).info().current().getVersion().getVersion()).isEqualTo("227");

      jdbc.update("update llm.provider_credentials set organization_id = ? where id = ?", DEFAULT_ORG, orphan);
      flyway(postgres, "228").migrate();
      assertThat(flyway(postgres, null).info().current().getVersion().getVersion()).isEqualTo("228");
      assertThat(jdbc.queryForObject("select count(*) from llm.provider_credentials", Integer.class)).isEqualTo(3);

      assertThatThrownBy(() -> userKey(jdbc, null, "ACTIVE"))
          .hasMessageContaining("provider_credentials_organization_chk");
      assertThatThrownBy(() -> jdbc.update("update llm.provider_credentials set organization_id = null"
          + " where id = ?", orphan)).hasMessageContaining("provider_credentials_organization_chk");
      assertThat(userKey(jdbc, null, "DISABLED")).isNotNull();
      jdbc.update("update llm.provider_credentials set state = 'DISABLED', organization_id = null where id = ?",
          orphan);
      assertThatThrownBy(() -> jdbc.update("update llm.provider_credentials set state = 'ACTIVE' where id = ?",
          orphan)).hasMessageContaining("provider_credentials_organization_chk");
    }
  }

  private static UUID userKey(JdbcTemplate jdbc, UUID organization, String state) {
    return jdbc.queryForObject(
        "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
            + " secret_mask, created_by_user_id, scope, owner_user_id, organization_id, state) values ('fake', ?,"
            + " ?, ?, 'x', ?, 'USER', ?, ?, cast(? as llm.provider_credential_state)) returning id",
        UUID.class, "k" + UUID.randomUUID(), new byte[] {0}, new byte[] {0}, UUID.randomUUID(), UUID.randomUUID(),
        organization, state);
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres, String target) {
    var configuration = Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true)
        .placeholders(Map.of("existing_data_organization_id", DEFAULT_ORG.toString()));
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }
}
