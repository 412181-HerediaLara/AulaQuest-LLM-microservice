package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class OrganizationReceivingFilterTest {
  private static final UUID ORG_A = UUID.fromString("aaaaaaaa-0000-4000-8000-00000000000a");
  private static final UUID ORG_B = UUID.fromString("bbbbbbbb-0000-4000-8000-00000000000b");
  private static final String TENANT = "/api/llm/v1/tutor";

  private final ObjectMapper mapper = new ObjectMapper();
  private final OrganizationReceivingFilter filter = new OrganizationReceivingFilter(mapper);

  private MockHttpServletRequest request(String path, String principalType, UUID header, String query) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
    request.setRequestURI(path);
    if (principalType != null) {
      request.addHeader(IdentityHeaders.PRINCIPAL_TYPE, principalType);
    }
    if (header != null) {
      request.addHeader(IdentityHeaders.ORGANIZATION_ID, header.toString());
    }
    if (query != null) {
      request.setParameter(OrganizationScopeContext.ORGANIZATION_PARAM, query);
    }
    return request;
  }

  private MockHttpServletResponse run(MockHttpServletRequest request, MockFilterChain chain) throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter(request, response, chain);
    return response;
  }

  private JsonNode body(MockHttpServletResponse response) throws Exception {
    return mapper.readTree(response.getContentAsString());
  }

  @Test
  void aQueryDifferentFromTheHeaderIs403MismatchWithAnAbsoluteProblemType() throws Exception {
    var chain = new MockFilterChain();
    var response = run(request(TENANT, "service", ORG_A, ORG_B.toString()), chain);

    assertThat(response.getStatus()).isEqualTo(403);
    assertThat(response.getContentType()).startsWith("application/problem+json");
    assertThat(body(response).path("type").asText()).isEqualTo("https://tpi.utn.frc/errors/organization-mismatch");
    assertThat(chain.getRequest()).isNull();
  }

  @Test
  void aQueryEqualToTheHeaderOrAbsentPasses() throws Exception {
    var same = new MockFilterChain();
    run(request(TENANT, "service", ORG_A, ORG_A.toString()), same);
    var absent = new MockFilterChain();
    run(request(TENANT, "service", ORG_A, null), absent);

    assertThat(same.getRequest()).isNotNull();
    assertThat(absent.getRequest()).isNotNull();
  }

  @Test
  void uppercaseQueriesAreComparedAsUuids() throws Exception {
    var same = new MockFilterChain();
    var accepted = run(request(TENANT, "service", ORG_A, ORG_A.toString().toUpperCase(java.util.Locale.ROOT)), same);
    var rejected = run(request(TENANT, "service", ORG_A, ORG_B.toString().toUpperCase(java.util.Locale.ROOT)),
        new MockFilterChain());

    assertThat(accepted.getStatus()).isEqualTo(200);
    assertThat(same.getRequest()).isNotNull();
    assertThat(rejected.getStatus()).isEqualTo(403);
    assertThat(body(rejected).path("type").asText()).isEqualTo("https://tpi.utn.frc/errors/organization-mismatch");
  }

  @Test
  void aMalformedQueryIs400() throws Exception {
    var response = run(request(TENANT, "person", ORG_A, "not-a-uuid"), new MockFilterChain());

    assertThat(response.getStatus()).isEqualTo(400);
    assertThat(body(response).path("type").asText()).isEqualTo("https://tpi.utn.frc/errors/organization-malformed");
  }

  @Test
  void aBlankQueryIsMalformedRatherThanAnAbsentOrganization() throws Exception {
    var response = run(request(TENANT, "service", ORG_A, " "), new MockFilterChain());

    assertThat(response.getStatus()).isEqualTo(400);
    assertThat(body(response).path("type").asText()).isEqualTo("https://tpi.utn.frc/errors/organization-malformed");
  }

  @Test
  void aServiceWithoutTheHeaderIs403RequiredEvenWithAQuery() throws Exception {
    var chain = new MockFilterChain();
    var response = run(request(TENANT, "service", null, ORG_A.toString()), chain);

    assertThat(response.getStatus()).isEqualTo(403);
    assertThat(body(response).path("type").asText()).isEqualTo("https://tpi.utn.frc/errors/organization-required");
    assertThat(chain.getRequest()).isNull();
  }

  @Test
  void aServiceWithAMalformedHeaderIsRequiredToo() throws Exception {
    MockHttpServletRequest request = request(TENANT, "service", null, null);
    request.addHeader(IdentityHeaders.ORGANIZATION_ID, "garbage");

    assertThat(run(request, new MockFilterChain()).getStatus()).isEqualTo(403);
  }

  @Test
  void aPersonWithoutTheHeaderPassesBecausePlatformAdminRoutesHaveNoOrganization() throws Exception {
    var chain = new MockFilterChain();
    run(request("/api/llm/admin/parameters", "person", null, null), chain);

    assertThat(chain.getRequest()).isNotNull();
  }

  @Test
  void publicActuatorAndErrorRoutesAreExempt() throws Exception {
    for (String path : new String[] {
        "/api/llm/public/ping", "/api/llm/internal", "/api/llm/whoami",
        "/actuator/health", "/error"}) {
      var chain = new MockFilterChain();
      run(request(path, "service", null, "garbage"), chain);
      assertThat(chain.getRequest()).as(path).isNotNull();
    }
  }
}
