package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiProviderFundsRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.FundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort.FundedKey;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** A personal key still without organization is seen and funded from any organization until it is assigned. It runs on
 * a V259 database of its own: after M3 (una migración posterior) an active key always has an organization. */
class PersonalKeyFundsWithoutOrganizationTest {
  private static final UUID ORG = UUID.fromString("b0000000-0000-4000-8000-00000000000b");
  private static final UUID OWNER = UUID.randomUUID();

  @Test
  void anUnassignedPersonalKeyIsSeenAndFundedFromAnyOrganization() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      Flyway.configure()
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm").defaultSchema("llm").createSchemas(true).target("259")
          .placeholders(Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
          .load().migrate();
      JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
      UUID key = jdbc.queryForObject(
          "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
              + " secret_mask, created_by_user_id, scope, owner_user_id) values ('fake', 'k', ?, ?, 'x',"
              + " ?, 'USER', ?) returning id",
          UUID.class, new byte[] {0}, new byte[] {0}, OWNER, OWNER);
      var scope = new OrganizationScopeContext();
      var funds = new AiProviderFundsRepository(jdbc, scope);

      try (var ignored = scope.bindOrganization(ORG)) {
        assertThat(funds.keys()).extracting(FundedKey::id).contains(key);
        funds.appendMovement(new ProviderFundsEntry(UUID.randomUUID(), "fake", new BigDecimal("3"), "recarga", OWNER,
            Instant.now()), key, FundsMovement.SET);

        assertThat(funds.movementsByCredential(java.util.List.of(key)).get(key)).hasSize(1);
      }
    }
  }
}
