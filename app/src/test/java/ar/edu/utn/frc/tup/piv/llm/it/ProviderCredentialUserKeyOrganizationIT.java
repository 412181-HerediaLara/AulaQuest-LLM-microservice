package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAdminRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/** A personal key belongs to one organization: another organization neither lists nor edits it. */
@Transactional
class ProviderCredentialUserKeyOrganizationIT extends AbstractIntegrationIT {
  private static final UUID ORG_A = UUID.fromString("a0000000-0000-4000-8000-00000000000a");
  private static final UUID ORG_B = UUID.fromString("b0000000-0000-4000-8000-00000000000b");
  private static final UUID OWNER = UUID.randomUUID();

  @Autowired
  private ProviderCredentialAdminRepository repository;

  @Test
  void anOrganizationNeitherListsNorEditsThePersonalKeysOfAnother() {
    UUID inA = userKey(ORG_A);

    try (var ignored = organizationScope.bindOrganization(ORG_A)) {
      assertThat(repository.ownedCredentialIds(OWNER)).containsExactly(inA);
      repository.updateDetails(inA, "Renombrada", Map.of(), OWNER);
    }
    try (var ignored = organizationScope.bindOrganization(ORG_B)) {
      assertThat(repository.ownedCredentialIds(OWNER)).isEmpty();
      assertThatThrownBy(() -> repository.updateDetails(inA, "Ajena", Map.of(), OWNER))
          .isInstanceOf(CodedException.class);
    }
    assertThat(jdbc.queryForObject("select display_name from llm.provider_credentials where id=?", String.class, inA))
        .isEqualTo("Renombrada");
  }

  @Test
  void aKeyStillWithoutOrganizationRemainsManageableByItsOwner() {
    UUID unassigned = userKey(null);

    try (var ignored = organizationScope.bindOrganization(ORG_B)) {
      assertThat(repository.ownedCredentialIds(OWNER)).containsExactly(unassigned);
      repository.updateDetails(unassigned, "Mía", Map.of(), OWNER);
    }
  }

  private UUID userKey(UUID organization) {
    return jdbc.queryForObject(
        "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
            + " secret_mask, created_by_user_id, scope, owner_user_id, organization_id) values ('fake', ?, ?, ?, 'x',"
            + " ?, 'USER', ?, ?) returning id",
        UUID.class, "k" + UUID.randomUUID(), new byte[] {0}, new byte[] {0}, OWNER, OWNER, organization);
  }
}
