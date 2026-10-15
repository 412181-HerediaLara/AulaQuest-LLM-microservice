package ar.edu.utn.frc.tup.piv.fixtures.application.model;

import java.util.List;

/**
 * Cliente M2M fixture, leído de configuración. Solo puede pedir la audiencia y
 * los scopes que se le asignaron.
 * @param clientId identificador del cliente
 * @param clientSecret secreto fixture del cliente
 * @param audience única audiencia que el cliente puede solicitar
 * @param scopes scopes que el cliente puede solicitar
 */
public record M2mClient(String clientId, String clientSecret, String audience, List<String> scopes) {

  /**
   * @param clientId identificador del cliente
   * @param clientSecret secreto fixture del cliente
   * @param audience única audiencia que el cliente puede solicitar
   * @param scopes scopes que el cliente puede solicitar
   */
  public M2mClient {
    scopes = List.copyOf(scopes);
  }
}
