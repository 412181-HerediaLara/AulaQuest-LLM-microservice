package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OrganizationServiceTokenTest {
  private static final UUID ORG_A = UUID.fromString("aaaaaaaa-0000-4000-8000-00000000000a");
  private static final UUID ORG_B = UUID.fromString("bbbbbbbb-0000-4000-8000-00000000000b");

  private final List<String> requests = new ArrayList<>();
  private final OrganizationServiceToken tokens = new OrganizationServiceToken(
      (audience, scopes, onBehalfOf, organizationId) -> {
        requests.add(audience + "|" + scopes + "|" + onBehalfOf + "|" + organizationId);
        return "token-" + organizationId;
      });

  @Test
  void eachOrganizationGetsItsOwnTokenForTheSameAudienceAndScopes() {
    assertThat(tokens.forCourses(ORG_A)).isEqualTo("token-" + ORG_A);
    assertThat(tokens.forCourses(ORG_B)).isEqualTo("token-" + ORG_B);
    assertThat(requests).containsExactly(
        "course-service|[course.enrollment.read]|null|" + ORG_A,
        "course-service|[course.enrollment.read]|null|" + ORG_B);
  }

  @Test
  void tenantCallsRequireAnOrganizationWhilePlatformCallsCanBeOrgless() {
    assertThatThrownBy(() -> tokens.forCourses(null)).isInstanceOf(OrganizationScopeUnavailableException.class);
    assertThatThrownBy(() -> tokens.forOrganization("backoffice-service", List.of("x"), null))
        .isInstanceOf(OrganizationScopeUnavailableException.class);
    assertThat(tokens.forOrganization("backoffice-service", List.of("x"), ORG_A))
        .isEqualTo("token-" + ORG_A);
    assertThat(tokens.forPlatform("backoffice-service", List.of("x")))
        .isEqualTo("token-null");
    assertThat(requests).containsExactly(
        "backoffice-service|[x]|null|" + ORG_A, "backoffice-service|[x]|null|null");
  }
}
