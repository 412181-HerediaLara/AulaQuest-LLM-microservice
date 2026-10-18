package ar.edu.utn.frc.tup.piv.fixtures.application.service;

import ar.edu.utn.frc.tup.piv.fixtures.application.exception.ForbiddenRequestException;
import ar.edu.utn.frc.tup.piv.fixtures.application.exception.InvalidClientException;
import ar.edu.utn.frc.tup.piv.fixtures.application.exception.InvalidRequestException;
import ar.edu.utn.frc.tup.piv.fixtures.application.model.M2mClient;
import ar.edu.utn.frc.tup.piv.fixtures.application.model.M2mTokenCommand;
import ar.edu.utn.frc.tup.piv.fixtures.application.port.out.M2mTokenSignerPort;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Emisión local de JWT M2M para clientes fixture. El token es HS256 firmado con
 * el secreto de laboratorio que valida el fake-gateway, con los mismos claims
 * (sub, aud, scope, token_use=service, iat, exp).
 */
public final class M2mTokenService {

  /** Único grant soportado. */
  public static final String GRANT_CLIENT_CREDENTIALS = "client_credentials";
  /** Valor de token_use para tokens de servicio (Bearer M2M). */
  public static final String TOKEN_USE_SERVICE = "service";

  /** Clientes fixture registrados. */
  private final List<M2mClient> clients;
  /** Vigencia del token en segundos. */
  private final long ttlSeconds;
  /** Firma de los tokens. */
  private final M2mTokenSignerPort signer;
  /** Reloj para iat y exp. */
  private final Clock clock;

  /**
   * @param clientsParam clientes fixture registrados
   * @param ttlSecondsParam vigencia del token en segundos
   * @param signerParam firma HS256 de laboratorio
   * @param clockParam reloj para iat y exp
   */
  public M2mTokenService(
      List<M2mClient> clientsParam, long ttlSecondsParam, M2mTokenSignerPort signerParam, Clock clockParam) {
    this.clients = List.copyOf(clientsParam);
    this.ttlSeconds = ttlSecondsParam;
    this.signer = Objects.requireNonNull(signerParam, "signer no puede ser nulo");
    this.clock = Objects.requireNonNull(clockParam, "clock no puede ser nulo");
  }

  /**
   * Emite un JWT para un cliente autenticado y autorizado.
   * @param command solicitud normalizada de token
   * @return token emitido
   * @throws InvalidRequestException solicitud inválida
   * @throws InvalidClientException credenciales inválidas
   * @throws ForbiddenRequestException audiencia o scope no asignados
   */
  public IssuedToken issue(M2mTokenCommand command) {
    requireText(command.clientId(), "clientId es obligatorio");
    requireText(command.clientSecret(), "clientSecret es obligatorio");
    requireText(command.grantType(), "grantType es obligatorio");
    requireText(command.scope(), "scope es obligatorio");
    requireText(command.audience(), "audience es obligatoria");
    if (!GRANT_CLIENT_CREDENTIALS.equals(command.grantType())) {
      throw new InvalidRequestException("grantType no soportado: solo client_credentials");
    }
    M2mClient client = authenticate(command.clientId(), command.clientSecret(), command.audience());
    List<String> scopes = Arrays.asList(command.scope().trim().split("\\s+"));
    if (!client.scopes().containsAll(scopes)) {
      throw new ForbiddenRequestException("scope no autorizado para el cliente");
    }
    String scope = String.join(" ", scopes);
    long now = clock.instant().getEpochSecond();
    Map<String, Object> claims = Map.of(
        "jti", UUID.randomUUID().toString(),
        "sub", client.clientId(),
        "aud", List.of(client.audience()),
        "scope", scope,
        "token_use", TOKEN_USE_SERVICE,
        "iat", now,
        "exp", now + ttlSeconds);
    return new IssuedToken(signer.sign(claims), "Bearer", ttlSeconds, scope);
  }

  // Un cliente puede tener una entrada por audiencia.
  private M2mClient authenticate(String clientId, String clientSecret, String audience) {
    byte[] presented = clientSecret.getBytes(StandardCharsets.UTF_8);
    List<M2mClient> credentialMatches = clients.stream()
        .filter(client -> client.clientId().equals(clientId))
        .filter(client -> MessageDigest.isEqual(
            presented, Objects.requireNonNull(client.clientSecret()).getBytes(StandardCharsets.UTF_8)))
        .toList();
    if (credentialMatches.isEmpty()) {
      throw new InvalidClientException("Credenciales M2M inválidas");
    }
    return credentialMatches.stream()
        .filter(client -> client.audience().equals(audience))
        .findFirst()
        .orElseThrow(() -> new ForbiddenRequestException("audiencia no autorizada para el cliente"));
  }

  private static void requireText(String value, String message) {
    if (value == null || value.isBlank()) {
      throw new InvalidRequestException(message);
    }
  }

  /**
   * Token emitido.
   * @param accessToken JWT HS256 firmado
   * @param tokenType tipo de token
   * @param expiresIn vigencia en segundos
   * @param scope scopes concedidos
   */
  public record IssuedToken(String accessToken, String tokenType, long expiresIn, String scope) {
  }
}
