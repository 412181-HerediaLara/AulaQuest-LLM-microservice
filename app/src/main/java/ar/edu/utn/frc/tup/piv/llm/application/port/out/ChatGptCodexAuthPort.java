package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.Optional;

/** Intercambio con el servicio de autorización de la cuenta de ChatGPT. No
 * registra ni expone tokens, códigos ni el handle del login. */
public interface ChatGptCodexAuthPort {
  /** Código del error cuando el intento de autorización venció. */
  String AUTHORIZATION_EXPIRED = "CHATGPT_CODEX_AUTH_EXPIRED";

  /** @return el código y la página con los que el alumno autoriza la conexión */
  DeviceCode requestDeviceCode();

  /** @param deviceAuthId identificador del intento de autorización
   * @param userCode código que el alumno escribió
   * @return la autorización si ya terminó; vacío mientras sigue pendiente */
  Optional<Grant> pollAuthorization(String deviceAuthId, String userCode);

  /** @param authorizationCode código devuelto por la autorización
   * @param codeVerifier verificador asociado al código
   * @return los tokens de la cuenta */
  Tokens exchangeAuthorization(String authorizationCode, String codeVerifier);

  /** @param refreshToken token de refresco vigente
   * @return los tokens nuevos; el token de refresco rota */
  Tokens refresh(String refreshToken);

  /** @param deviceAuthId identificador del intento de autorización
   * @param userCode código que el alumno debe escribir
   * @param verificationUri página donde se escribe el código
   * @param intervalSeconds cada cuánto consultar
   * @param expiresAt vencimiento del intento */
  record DeviceCode(String deviceAuthId, String userCode, String verificationUri, long intervalSeconds,
      Instant expiresAt) {
    @Override
    public String toString() {
      return "DeviceCode[***]";
    }
  }

  /** @param authorizationCode código de autorización
   * @param codeVerifier verificador del código */
  record Grant(String authorizationCode, String codeVerifier) {
    @Override
    public String toString() {
      return "Grant[***]";
    }
  }

  /** @param accessToken token de acceso
   * @param refreshToken token de refresco
   * @param accountId identificador de la cuenta de ChatGPT, si vino
   * @param planType plan de la cuenta, si vino
   * @param expiresInSeconds vigencia del token de acceso */
  record Tokens(String accessToken, String refreshToken, String accountId, String planType,
      long expiresInSeconds) {
    @Override
    public String toString() {
      return "Tokens[***]";
    }
  }
}
