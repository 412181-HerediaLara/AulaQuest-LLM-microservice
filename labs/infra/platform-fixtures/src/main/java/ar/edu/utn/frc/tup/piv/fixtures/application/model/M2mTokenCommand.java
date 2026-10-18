package ar.edu.utn.frc.tup.piv.fixtures.application.model;

/**
 * Solicitud de token M2M ya normalizada por el adaptador web.
 * @param clientId identificador del cliente
 * @param clientSecret secreto del cliente
 * @param grantType grant solicitado
 * @param scope scope solicitado
 * @param audience audiencia solicitada
 */
public record M2mTokenCommand(
    String clientId,
    String clientSecret,
    String grantType,
    String scope,
    String audience) {
}
