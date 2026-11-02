package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Checkpoint;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Scope;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CreditProvenancePortTest {
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";

  @Test
  void scopeRequiresBothTenantIdentifiers() {
    assertThatThrownBy(() -> new Scope(null, UUID.randomUUID())).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Scope(UUID.randomUUID(), null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void checkpointRequiresEvidenceAndCorrelation() {
    var scope = new Scope(UUID.randomUUID(), UUID.randomUUID());
    for (String invalid : new String[] {null, "", " ", "x".repeat(201)}) {
      assertThatThrownBy(() -> new Checkpoint(scope, invalid, "request", TRACE)).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> new Checkpoint(scope, "evidence", invalid, TRACE)).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new Checkpoint(null, "evidence", "request", TRACE)).isInstanceOf(NullPointerException.class);
    for (String invalid : new String[] {null, "", "invalid", "00-" + "0".repeat(32) + "-1111111111111111-01",
        "00-11111111111111111111111111111111-0000000000000000-01"}) {
      assertThatThrownBy(() -> new Checkpoint(scope, "evidence", "request", invalid)).isInstanceOf(IllegalArgumentException.class);
    }
    assertThat(new Checkpoint(scope, "evidence", "request", TRACE).scope()).isEqualTo(scope);
  }
}
