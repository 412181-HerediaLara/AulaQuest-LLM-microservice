package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class AbstractIntegrationITIdentityIsolationTest {
  @Test
  void resetClearsAllSharedStubIdentityState() {
    UUID course = UUID.randomUUID();
    IntegrationIdentityStubState.ADMIN_USERS.add("stale-admin");
    IntegrationIdentityStubState.COURSES.add(course);
    IntegrationIdentityStubState.PROFESSOR_COURSES.add(course);

    IntegrationIdentityStubState.reset();

    assertThat(IntegrationIdentityStubState.ADMIN_USERS).isEmpty();
    assertThat(IntegrationIdentityStubState.COURSES).isEmpty();
    assertThat(IntegrationIdentityStubState.PROFESSOR_COURSES).isEmpty();
  }
}
