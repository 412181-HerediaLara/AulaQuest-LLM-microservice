package ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web;

import ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web.dto.M2mTokenRequest;
import ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web.dto.M2mTokenResponse;
import ar.edu.utn.frc.tup.piv.fixtures.application.model.M2mTokenCommand;
import ar.edu.utn.frc.tup.piv.fixtures.application.service.M2mTokenService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Emisión M2M local en el path que usa el cliente de courses-service. */
@RestController
public final class M2mTokenController {

  /** Servicio de emisión M2M local. */
  private final M2mTokenService tokenService;

  /**
   * @param tokenServiceParam servicio de emisión M2M local
   */
  public M2mTokenController(M2mTokenService tokenServiceParam) {
    this.tokenService = tokenServiceParam;
  }

  /**
   * @param request solicitud en formato camelCase o snake_case
   * @return token emitido
   */
  @PostMapping(
      path = "/api/users/public/auth/token",
      consumes = MediaType.APPLICATION_JSON_VALUE,
      produces = MediaType.APPLICATION_JSON_VALUE)
  public M2mTokenResponse issue(@RequestBody M2mTokenRequest request) {
    M2mTokenCommand command = new M2mTokenCommand(
        request.clientId(),
        request.clientSecret(),
        request.grantType(),
        request.scope(),
        request.audience());
    return M2mTokenResponse.fromDomain(tokenService.issue(command));
  }
}
