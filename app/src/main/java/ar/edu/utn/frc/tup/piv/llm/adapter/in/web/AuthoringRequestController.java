package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.AuthoringChangeSetResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.AuthoringRequestBody;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.AuthoringRequestResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.AuthoringRequestStatusResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AuthoringGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringRequestService;
import java.net.URI;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Durable authoring copilot API for Practical. */
@RestController
@RequestMapping(
    "${app.api.private-path}/v1/courses/{courseCohortId}/practical-change-set-requests")
public class AuthoringRequestController {
  /** Required W3C trace context shape. */
  private static final Pattern TRACEPARENT =
      Pattern.compile("^[0-9a-f]{2}-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$");
  /** Request use cases. */
  private final AuthoringRequestService service;
  /** M2M authorization. */
  private final AuthoringGatewayAuthorization authorization;
  /** Private path prefix. */
  private final String privatePath;

  /**
   * @param serviceParam use cases
   * @param authorizationParam M2M authorization
   * @param privatePathParam private path prefix
   */
  public AuthoringRequestController(
      AuthoringRequestService serviceParam,
      AuthoringGatewayAuthorization authorizationParam,
      @Value("${app.api.private-path}") String privatePathParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.privatePath = privatePathParam;
  }

  /**
   * Accepts a ChangeSet request.
   * @param courseCohortId cohort
   * @param body request data
   * @param idempotencyKey idempotency key
   * @return 202 when new, 200 when key and payload repeat
   */
  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<AuthoringRequestResponse> create(
      @PathVariable UUID courseCohortId,
      @RequestBody AuthoringRequestBody body,
      @RequestHeader("Idempotency-Key") String idempotencyKey) {
    CallerIdentity actor = authorization.require();
    requireCorrelation(actor);
    var accepted =
        service.request(
            courseCohortId,
            new AuthoringRequestService.Command(
                body.challengeId(),
                body.baseRevision(),
                body.snapshotSha256(),
                body.instruction(),
                body.files()),
            idempotencyKey,
            actor);
    AuthoringRequestResponse response = AuthoringRequestResponse.of(accepted.request());
    if (!accepted.created()) {
      return ResponseEntity.ok(response);
    }
    URI location =
        URI.create(
            privatePath
                + "/v1/courses/"
                + courseCohortId
                + "/practical-change-set-requests/"
                + response.id());
    return ResponseEntity.status(HttpStatus.ACCEPTED).location(location).body(response);
  }

  // Correlation and trace are mandatory for the durable request, but come from
  // the identity already resolved by the Gateway filter.
  private static void requireCorrelation(CallerIdentity actor) {
    if (actor.requestId() == null || actor.requestId().isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "X-Request-Id is required");
    }
    if (actor.traceparent() == null || !TRACEPARENT.matcher(actor.traceparent()).matches()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "traceparent is required");
    }
  }

  /**
   * @param courseCohortId cohort
   * @param requestId request
   * @return safe request status
   */
  @GetMapping("/{requestId}")
  public AuthoringRequestStatusResponse status(
      @PathVariable UUID courseCohortId, @PathVariable UUID requestId) {
    CallerIdentity actor = authorization.require();
    requireCorrelation(actor);
    return AuthoringRequestStatusResponse.of(service.status(courseCohortId, requestId, actor));
  }

  /**
   * @param courseCohortId cohort
   * @param requestId request
   * @return ChangeSet only when READY
   */
  @GetMapping("/{requestId}/change-set")
  public AuthoringChangeSetResponse changeSet(
      @PathVariable UUID courseCohortId, @PathVariable UUID requestId) {
    CallerIdentity actor = authorization.require();
    requireCorrelation(actor);
    return AuthoringChangeSetResponse.of(service.changeSet(courseCohortId, requestId, actor));
  }
}
