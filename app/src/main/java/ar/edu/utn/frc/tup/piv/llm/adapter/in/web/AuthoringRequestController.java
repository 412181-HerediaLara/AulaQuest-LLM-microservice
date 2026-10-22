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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** API durable del copiloto de autoría para Prácticos. */
@RestController
@RequestMapping(
    "${app.api.private-path}/v1/courses/{courseCohortId}/practical-change-set-requests")
public class AuthoringRequestController {
  /** Casos de uso del pedido. */
  private final AuthoringRequestService service;
  /** Autorización M2M. */
  private final AuthoringGatewayAuthorization authorization;
  /** Prefijo de las rutas privadas. */
  private final String privatePath;

  /**
   * @param serviceParam casos de uso
   * @param authorizationParam autorización M2M
   * @param privatePathParam prefijo de las rutas privadas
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
   * Acepta un pedido de ChangeSet.
   * @param courseCohortId cohorte
   * @param body datos
   * @param idempotencyKey clave de idempotencia
   * @return 202 si es nuevo, 200 si repite clave y payload
   */
  @PostMapping
  public ResponseEntity<AuthoringRequestResponse> create(
      @PathVariable UUID courseCohortId,
      @RequestBody AuthoringRequestBody body,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
    CallerIdentity actor = authorization.require();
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

  /**
   * @param courseCohortId cohorte
   * @param requestId pedido
   * @return estado seguro del pedido
   */
  @GetMapping("/{requestId}")
  public AuthoringRequestStatusResponse status(
      @PathVariable UUID courseCohortId, @PathVariable UUID requestId) {
    CallerIdentity actor = authorization.require();
    return AuthoringRequestStatusResponse.of(service.status(courseCohortId, requestId, actor));
  }

  /**
   * @param courseCohortId cohorte
   * @param requestId pedido
   * @return ChangeSet sólo si está READY
   */
  @GetMapping("/{requestId}/change-set")
  public AuthoringChangeSetResponse changeSet(
      @PathVariable UUID courseCohortId, @PathVariable UUID requestId) {
    CallerIdentity actor = authorization.require();
    return AuthoringChangeSetResponse.of(service.changeSet(courseCohortId, requestId, actor));
  }
}
