package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;
import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.p4.authz.PermissionSource;
import ar.edu.utn.frc.tup.p4.authz.PermissionSourceRejectedException;
import ar.edu.utn.frc.tup.p4.authz.ServiceTokenProvider;
import ar.edu.utn.frc.tup.p4.authz.UsersUnavailableException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** Reads effective person permissions from Users through the corporate Gateway. */
public final class GatewayPermissionSource implements PermissionSource {

  /** Users audience in the Gateway. */
  private static final String USERS_AUDIENCE = "users-service";
  /** Scope of the Users authorization API, an organization-less service route. */
  private static final List<String> USERS_AUTHZ_SCOPES = List.of("users.authz.read");

  /** HTTP client that routes permission lookups through the Gateway. */
  private final RestClient client;
  /** M2M token provider for the Users authorization API. */
  private final ServiceTokenProvider tokens;
  /** Trusted header names configured by the authorization starter. */
  private final AuthzProperties.Headers headers;
  /** Boot 3 Jackson mapper used for the Users response contract. */
  private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

  /** Creates the client with trusted identity header names.
   * @param clientParam HTTP client configured with the Users/Gateway base URL
   * @param tokensParam M2M token provider for the authorization scope
   * @param headersParam header names used by the gateway identity contract */
  public GatewayPermissionSource(
      RestClient clientParam,
      ServiceTokenProvider tokensParam,
      AuthzProperties.Headers headersParam) {
    this.client = clientParam;
    this.tokens = tokensParam;
    this.headers = headersParam;
    // Users may add fields to the snapshot (e.g. organization_slug); unknown
    // ones must not
    // make the permission source unavailable.
    this.objectMapper =
        new com.fasterxml.jackson.databind.ObjectMapper()
            .configure(
                com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                false);
  }

  @Override
  public PermissionSnapshot load(UUID userId) {
    try {
      var request =
          client
              .get()
              .uri("/internal/authz/users/{user_id}/permissions", userId)
              .accept(MediaType.APPLICATION_JSON)
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(
                  USERS_AUDIENCE, USERS_AUTHZ_SCOPES, null, null));
      var identity = AuthzIdentity.current(headers);
      if (identity.traceparent() != null) {
        request.header(headers.getTraceparent(), identity.traceparent());
      }
      if (identity.requestId() != null) {
        request.header(headers.getRequestId(), identity.requestId());
      }
      String body =
          request
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  (outgoing, response) -> {
                    throw new PermissionSourceRejectedException();
                  })
              .body(String.class);
      var snapshot = objectMapper.readValue(body, PermissionSnapshot.class);
      if (snapshot == null || !userId.equals(snapshot.userId())) {
        throw new UsersUnavailableException();
      }
      return snapshot;
    } catch (PermissionSourceRejectedException exception) {
      var rejected = new PermissionSourceRejectedException();
      rejected.initCause(exception);
      throw rejected;
    } catch (Exception exception) {
      // PermissionCache does not log or serialize the cause.
      var unavailable = new UsersUnavailableException();
      unavailable.initCause(exception);
      throw unavailable;
    }
  }
}
