package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PersonalCredentialOrganizationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAdminRepository;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Active personal keys without organization: the backfill cursor and the owner's management. It runs on a V259 database
 * of its own: the backfill only has work before M3 (una migración posterior), which forbids such keys. */
class PersonalCredentialOrganizationCursorTest {
  private static final UUID ORG_A = UUID.fromString("a0000000-0000-4000-8000-00000000000a");
  private static final UUID ORG_B = UUID.fromString("b0000000-0000-4000-8000-00000000000b");
  private static final UUID OWNER = UUID.randomUUID();

  @Test
  void theBackfillCursorWalksTheKeysWithoutOrganizationInCreationOrder() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      JdbcTemplate jdbc = migratedToV259(postgres);
      var unassigned = new PersonalCredentialOrganizationRepository(jdbc);
      jdbc.update("update llm.provider_credentials set organization_id=? where scope='USER'"
          + " and organization_id is null", ORG_A);
      UUID first = userKey(jdbc);
      UUID second = userKey(jdbc);
      UUID third = userKey(jdbc);
      jdbc.update("update llm.provider_credentials set created_at=now()-interval '3 day' where id=?", first);
      jdbc.update("update llm.provider_credentials set created_at=now()-interval '2 day' where id=?", second);
      jdbc.update("update llm.provider_credentials set created_at=now()-interval '1 day' where id=?", third);

      var page = unassigned.lockUnassigned(2, null);
      var next = unassigned.lockUnassigned(2, page.get(1));

      assertThat(page).extracting(k -> k.credentialId()).containsExactly(first, second);
      assertThat(next).extracting(k -> k.credentialId()).containsExactly(third);
      assertThat(unassigned.assign(third, ORG_B)).isTrue();
      assertThat(unassigned.assign(third, ORG_A)).isFalse();
    }
  }

  @Test
  void aKeyStillWithoutOrganizationRemainsManageableByItsOwner() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      JdbcTemplate jdbc = migratedToV259(postgres);
      var scope = new OrganizationScopeContext();
      var repository = new ProviderCredentialAdminRepository(jdbc, new ObjectMapper(), scope);
      UUID unassigned = userKey(jdbc);

      try (var ignored = scope.bindOrganization(ORG_B)) {
        assertThat(repository.ownedCredentialIds(OWNER)).containsExactly(unassigned);
        repository.updateDetails(unassigned, "Mía", Map.of(), OWNER);
      }
    }
  }

  private static JdbcTemplate migratedToV259(PostgreSQLContainer<?> postgres) {
    postgres.start();
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true).target("259")
        .placeholders(Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
        .load().migrate();
    return new JdbcTemplate(new DriverManagerDataSource(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
  }

  private static UUID userKey(JdbcTemplate jdbc) {
    return jdbc.queryForObject(
        "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
            + " secret_mask, created_by_user_id, scope, owner_user_id) values ('fake', ?, ?, ?, 'x',"
            + " ?, 'USER', ?) returning id",
        UUID.class, "k" + UUID.randomUUID(), new byte[] {0}, new byte[] {0}, OWNER, OWNER);
  }
}
