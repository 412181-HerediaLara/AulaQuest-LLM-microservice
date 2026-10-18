package ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * Solicitud de token M2M con el formato que envía el cliente de courses-service.
 * @param clientId identificador del cliente
 * @param clientSecret secreto del cliente
 * @param grantType grant solicitado
 * @param scope scope solicitado
 * @param audience audiencia solicitada
 */
public record M2mTokenRequest(
    @JsonAlias("client_id") String clientId,
    @JsonAlias("client_secret") String clientSecret,
    @JsonAlias("grant_type") String grantType,
    String scope,
    String audience) {
}
