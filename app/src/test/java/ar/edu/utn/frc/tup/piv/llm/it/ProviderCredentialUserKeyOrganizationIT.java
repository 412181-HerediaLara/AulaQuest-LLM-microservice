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

  @Autowired
  private ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PersonalCredentialOrganizationRepository unassigned;

  @Test
  void theBackfillCursorWalksTheKeysWithoutOrganizationInCreationOrder() {
    jdbc.update("update llm.provider_credentials set organization_id=? where scope='USER' and organization_id is null",
        ORG_A);
    UUID first = userKey(null);
    UUID second = userKey(null);
    UUID third = userKey(null);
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

  private UUID userKey(UUID organization) {
    return jdbc.queryForObject(
        "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
            + " secret_mask, created_by_user_id, scope, owner_user_id, organization_id) values ('fake', ?, ?, ?, 'x',"
            + " ?, 'USER', ?, ?) returning id",
        UUID.class, "k" + UUID.randomUUID(), new byte[] {0}, new byte[] {0}, OWNER, OWNER, organization);
  }
}
