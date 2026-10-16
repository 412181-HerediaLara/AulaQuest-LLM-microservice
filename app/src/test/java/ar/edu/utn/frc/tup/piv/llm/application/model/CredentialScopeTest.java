package ar.edu.utn.frc.tup.piv.llm.application.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** HU 10110: global, cada curso y cada docente son alcances separados. */
class CredentialScopeTest {
  @Test
  void eachScopeOwnsOnlyItsKeys() {
    UUID course = UUID.randomUUID();
    UUID owner = UUID.randomUUID();

    assertThat(CredentialScope.global().owns(null, null)).isTrue();
    assertThat(CredentialScope.global().owns(null, owner)).isFalse();
    assertThat(CredentialScope.course(course).owns(course, null)).isTrue();
    assertThat(CredentialScope.course(course).owns(UUID.randomUUID(), null)).isFalse();
    assertThat(CredentialScope.owner(owner).owns(null, owner)).isTrue();
    assertThat(CredentialScope.owner(owner).owns(null, UUID.randomUUID())).isFalse();
    assertThatThrownBy(() -> CredentialScope.owner(null)).isInstanceOf(NullPointerException.class);
  }
}
