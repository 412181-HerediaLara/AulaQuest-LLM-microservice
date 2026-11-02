package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.p4.authz.PermissionSourceRejectedException;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.client.RestClient;

class GatewayPermissionSourceTest {

  private static final UUID USER_ID = UUID.fromString("00000000-0000-4000-8000-000000000101");
  private static final UUID ORGANIZATION_ID =
      UUID.fromString("a0000000-0000-4000-8000-000000000001");

  private final RestClient.Builder builder = RestClient.builder();
  private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
  private final AuthzProperties properties = new AuthzProperties();
  private final GatewayPermissionSource source =
      new GatewayPermissionSource(
          builder.baseUrl("http://users").build(), (audience, scopes, onBehalfOf, organizationId) -> "service-token", properties.getHeaders());

  @AfterEach
  void clearRequestContext() {
    RequestContextHolder.resetRequestAttributes();
  }

  @Test
  void loadsOrganizationPermissionsIgnoringUnknownSnapshotFieldsAndForwardsTrustedIdentityContext() {
    setRequestContext();
    server
        .expect(requestTo("http://users/internal/authz/users/" + USER_ID + "/permissions"))
        .andExpect(method(HttpMethod.GET))
        .andExpect(header("Authorization", "Bearer service-token"))
        .andExpect(
            request ->
                assertThat(request.getHeaders()).doesNotContainKey("X-Organization-Id"))
        .andExpect(header("X-Request-Id", "request-101"))
        .andExpect(header("traceparent", "00-11111111111111111111111111111111-2222222222222222-01"))
        .andRespond(
            withSuccess(
                """
                {"user_id":"%s","organization_id":"%s","organization_slug":"tup","version":4,
                 "permissions":["llm.rag.read","llm.rag.write"]}
                """.formatted(USER_ID, ORGANIZATION_ID),
                MediaType.APPLICATION_JSON));

    assertThat(source.load(USER_ID))
        .isEqualTo(
            new PermissionSnapshot(
                USER_ID, ORGANIZATION_ID, 4L, Set.of("llm.rag.read", "llm.rag.write")));
    server.verify();
  }

  @Test
  void doesNotRetainTheUsersResponseWhenTheLookupIsRejected() {
    setRequestContext();
    server
        .expect(requestTo("http://users/internal/authz/users/" + USER_ID + "/permissions"))
        .andRespond(withStatus(HttpStatus.FORBIDDEN).body("sensitive upstream body"));

    assertThatThrownBy(() -> source.load(USER_ID))
        .isInstanceOf(PermissionSourceRejectedException.class)
        .hasMessage("Permission source rejected lookup");
    server.verify();
  }

  private void setRequestContext() {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Principal-Type", "user");
    request.addHeader("X-User-Id", USER_ID.toString());
    request.addHeader("X-Organization-Id", ORGANIZATION_ID.toString());
    request.addHeader("X-Request-Id", "request-101");
    request.addHeader("traceparent", "00-11111111111111111111111111111111-2222222222222222-01");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
  }
}
