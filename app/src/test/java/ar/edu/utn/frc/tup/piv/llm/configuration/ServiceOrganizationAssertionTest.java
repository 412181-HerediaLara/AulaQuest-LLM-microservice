package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class ServiceOrganizationAssertionTest {
  private final UUID organization = UUID.randomUUID();

  @AfterEach
  void clear() {
    RequestContextHolder.resetRequestAttributes();
  }

  @Test
  void onlyAServicePrincipalAssertsAWellFormedOrganization() {
    assertThat(ServiceOrganizationAssertion.of(request("service", " " + organization + " ")))
        .contains(organization);
    assertThat(ServiceOrganizationAssertion.of(request("user", organization.toString()))).isEmpty();
    assertThat(ServiceOrganizationAssertion.of(request(null, organization.toString()))).isEmpty();
    assertThat(ServiceOrganizationAssertion.of(request("service", null))).isEmpty();
    assertThat(ServiceOrganizationAssertion.of(request("service", " "))).isEmpty();
    assertThat(ServiceOrganizationAssertion.of(request("service", "not-a-uuid"))).isEmpty();
  }

  @Test
  void theCurrentRequestIsReadOnlyWhenThereIsOne() {
    assertThat(ServiceOrganizationAssertion.current()).isEmpty();
    RequestContextHolder.setRequestAttributes(
        new ServletRequestAttributes(request("service", organization.toString())));
    assertThat(ServiceOrganizationAssertion.current()).contains(organization);
  }

  private static MockHttpServletRequest request(String principalType, String organizationParam) {
    var request = new MockHttpServletRequest();
    if (principalType != null) {
      request.addHeader(IdentityHeaders.PRINCIPAL_TYPE, principalType);
    }
    if (organizationParam != null) {
      request.addParameter(OrganizationScopeContext.ORGANIZATION_PARAM, organizationParam);
    }
    return request;
  }
}
