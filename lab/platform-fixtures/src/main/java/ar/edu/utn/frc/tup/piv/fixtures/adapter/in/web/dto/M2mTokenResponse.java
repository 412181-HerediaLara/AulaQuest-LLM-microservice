package ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web.dto;

import ar.edu.utn.frc.tup.piv.fixtures.application.service.M2mTokenService.IssuedToken;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Respuesta de emisión de token M2M.
 * @param accessToken token opaco
 * @param tokenType tipo de token
 * @param expiresIn vigencia en segundos
 * @param scope scope concedido
 */
public record M2mTokenResponse(
    @JsonProperty("access_token") String accessToken,
    @JsonProperty("token_type") String tokenType,
    @JsonProperty("expires_in") long expiresIn,
    String scope) {

  /**
   * @param issued token emitido por el servicio
   * @return respuesta HTTP equivalente
   */
  public static M2mTokenResponse fromDomain(IssuedToken issued) {
    return new M2mTokenResponse(issued.accessToken(), issued.tokenType(), issued.expiresIn(), issued.scope());
  }
}
