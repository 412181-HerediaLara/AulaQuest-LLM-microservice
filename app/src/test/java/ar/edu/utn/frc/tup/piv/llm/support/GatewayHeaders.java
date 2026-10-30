package ar.edu.utn.frc.tup.piv.llm.support;

import java.util.Arrays;
import java.util.UUID;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** MockMvc headers matching the mutually exclusive identity injected by labs/infra/fake-gateway. */
public final class GatewayHeaders {

  public static final UUID ADMIN = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  public static final UUID PROFESSOR = UUID.fromString("00000000-0000-4000-8000-000000000002");
  public static final UUID GESTOR = UUID.fromString("00000000-0000-4000-8000-000000000003");
  public static final UUID PROFESSOR_READ_ONLY = UUID.fromString("00000000-0000-4000-8000-000000000004");

  private GatewayHeaders() {}

  /** User identity: X-Session-Id is random in lab login; tests use a stable valid UUID. */
  public static HumanRequest humanAs(UUID personaOrId, String... roles) {
    return new HumanRequest(personaOrId, roles);
  }

  /** Service identity has no user header; the endpoint body/query supplies any functional subject. */
  public static ServiceRequest serviceAs(String clientId, String... scopes) {
    return new ServiceRequest(clientId, scopes);
  }

  public record HumanRequest(UUID userId, String[] roles) {
    public HumanRequest {
      roles = Arrays.copyOf(roles, roles.length);
    }

    public MockHttpServletRequestBuilder apply(MockHttpServletRequestBuilder request) {
      return request.header("X-Principal-Type", "user")
          .header("X-User-Id", userId.toString())
          .header("X-User-Roles", String.join(",", roles))
          .header("X-Session-Id", "00000000-0000-4000-8000-000000000099");
    }
  }

  public record ServiceRequest(String clientId, String[] scopes) {
    public ServiceRequest {
      scopes = Arrays.copyOf(scopes, scopes.length);
    }

    public MockHttpServletRequestBuilder apply(MockHttpServletRequestBuilder request) {
      return request.header("X-Principal-Type", "service")
          .header("X-Service-Id", clientId)
          .header("X-Service-Scopes", String.join(" ", scopes));
    }
  }
}
