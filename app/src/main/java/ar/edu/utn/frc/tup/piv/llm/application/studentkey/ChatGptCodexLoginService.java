package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort.DeviceCode;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort.Grant;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort.Tokens;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CodexLoginStateSealer.LoginState;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/** Conecta la cuenta de ChatGPT del alumno con el login por dispositivo: el
 * servidor inicia el pedido, el alumno autoriza en su navegador y el servidor
 * guarda la credencial del alumno sin ver nunca su contraseña. */
@Service
public class ChatGptCodexLoginService {
  /** Estado publicado mientras el alumno todavía no autorizó. */
  public static final String PENDING = "PENDING";
  /** Estado publicado cuando la key quedó guardada. */
  public static final String CONNECTED = "CONNECTED";
  /** Dependencia en las respuestas de error. */
  private static final String DEPENDENCY = "chatgpt-codex";
  /** Estado HTTP de un handle vencido o ajeno. */
  private static final int HTTP_GONE = 410;
  /** Milisegundos por segundo. */
  private static final long MILLIS_PER_SECOND = 1000L;

  /** Proveedores admitidos. */
  private final StudentKeyCatalog catalog;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;
  /** Intercambio con el servicio de autorización. */
  private final ChatGptCodexAuthPort auth;
  /** Sellado del estado del login. */
  private final CodexLoginStateSealer sealer;
  /** Alta de la key conectada. */
  private final StudentAssistantKeyService keys;
  /** Reloj del servicio. */
  private final Clock clock;
  /** Intentos ya reclamados por un {@code poll}, hasta su vencimiento. */
  private final Map<String, Instant> claimed = new ConcurrentHashMap<>();

  /** @param catalogParam proveedores admitidos
   * @param organizationsParam organización del pedido
   * @param authParam intercambio con el servicio de autorización
   * @param sealerParam sellado del estado del login
   * @param keysParam alta de la key conectada
   * @param clockParam reloj del servicio */
  public ChatGptCodexLoginService(StudentKeyCatalog catalogParam, OrganizationScopeContext organizationsParam,
      ChatGptCodexAuthPort authParam, CodexLoginStateSealer sealerParam, StudentAssistantKeyService keysParam,
      Clock clockParam) {
    this.catalog = catalogParam;
    this.organizations = organizationsParam;
    this.auth = authParam;
    this.sealer = sealerParam;
    this.keys = keysParam;
    this.clock = clockParam;
  }

  /** @param student alumno que conecta su cuenta
   * @param consent consentimiento aceptado
   * @return el código del dispositivo y el handle sellado del login */
  public StartResult start(UUID student, Consent consent) {
    UUID organization = organizations.requireOrganizationId();
    catalog.require(organization, StudentKeyCatalog.CHATGPT_CODEX);
    if (consent == null || !consent.accepted() || !catalog.consentVersion().equals(consent.version())) {
      throw StudentKeyException.consentRequired();
    }
    if (!sealer.configured()) {
      throw new IllegalStateException("LLM_CHATGPT_CODEX_LOGIN_STATE_KEY es obligatoria");
    }
    DeviceCode code = requestDeviceCode();
    LoginState state = new LoginState(code.deviceAuthId(), code.userCode(), student, organization,
        consent.version(), code.expiresAt());
    return new StartResult(sealer.seal(state), code.userCode(), code.verificationUri(), code.intervalSeconds(),
        code.expiresAt());
  }

  /** @param student alumno que consulta
   * @param handle handle sellado devuelto por {@link #start}
   * @return {@code PENDING} o {@code CONNECTED} con la key guardada */
  public PollResult poll(UUID student, String handle) {
    UUID organization = organizations.requireOrganizationId();
    catalog.require(organization, StudentKeyCatalog.CHATGPT_CODEX);
    LoginState state = open(handle);
    if (!student.equals(state.studentId()) || !organization.equals(state.organizationId())
        || !state.expiresAt().isAfter(clock.instant())) {
      throw gone();
    }
    Optional<Grant> grant = pollAuthorization(state);
    if (grant.isEmpty()) {
      return PollResult.pending();
    }
    claim(state);
    Tokens tokens;
    try {
      tokens = exchange(grant.get());
    } catch (RuntimeException failure) {
      claimed.remove(state.deviceAuthId());
      throw failure;
    }
    String accountId = tokens.accountId();
    if (accountId == null || accountId.isBlank()) {
      throw badGateway("La cuenta de ChatGPT no informó su identificador", null);
    }
    long expiresAt = clock.millis() + Math.max(0L, tokens.expiresInSeconds()) * MILLIS_PER_SECOND;
    Map<String, String> material = new LinkedHashMap<>();
    material.put(ChatGptCodexTokenRefresher.ACCESS_TOKEN, tokens.accessToken());
    material.put(ChatGptCodexTokenRefresher.REFRESH_TOKEN, tokens.refreshToken());
    material.put(ChatGptCodexTokenRefresher.ACCOUNT_ID, accountId);
    material.put(ChatGptCodexTokenRefresher.EXPIRES_AT, String.valueOf(expiresAt));
    StoredKey key = keys.saveConnected(student, new StudentAssistantKeyService.ConnectedKey(
        StudentKeyCatalog.CHATGPT_CODEX, material, mask(tokens.planType()), state.consentVersion()));
    return PollResult.connected(key);
  }

  /** Marca el intento como usado: otro {@code poll} del mismo handle da 410.
   * @param state intento de autorización que se reclama */
  private void claim(LoginState state) {
    Instant now = clock.instant();
    claimed.values().removeIf(expiry -> !expiry.isAfter(now));
    if (claimed.putIfAbsent(state.deviceAuthId(), state.expiresAt()) != null) {
      throw gone();
    }
  }

  private DeviceCode requestDeviceCode() {
    try {
      return auth.requestDeviceCode();
    } catch (ProviderException failure) {
      throw badGateway("No se pudo iniciar la conexión con ChatGPT", failure);
    }
  }

  private Optional<Grant> pollAuthorization(LoginState state) {
    try {
      return auth.pollAuthorization(state.deviceAuthId(), state.userCode());
    } catch (ProviderException failure) {
      if (ChatGptCodexAuthPort.AUTHORIZATION_EXPIRED.equals(failure.code())) {
        throw gone(failure);
      }
      throw badGateway("No se pudo consultar la conexión con ChatGPT", failure);
    }
  }

  private Tokens exchange(Grant grant) {
    try {
      return auth.exchangeAuthorization(grant.authorizationCode(), grant.codeVerifier());
    } catch (ProviderException failure) {
      throw badGateway("No se pudo completar la conexión con ChatGPT", failure);
    }
  }

  private LoginState open(String handle) {
    if (handle == null || handle.isBlank()) {
      throw gone();
    }
    try {
      return sealer.open(handle);
    } catch (RuntimeException invalid) {
      throw gone(invalid);
    }
  }

  private static String mask(String planType) {
    return planType == null || planType.isBlank()
        ? ChatGptCodexTokenRefresher.MASK_PREFIX
        : ChatGptCodexTokenRefresher.MASK_PREFIX + " · " + planType;
  }

  private static CodedException gone() {
    return gone(null);
  }

  private static CodedException gone(Throwable cause) {
    return new CodedException(CatalogCodes.LLM_STUDENT_KEY,
        "El intento de conexión venció o no es de este alumno.", cause).withHttpStatus(HTTP_GONE);
  }

  private static CodedException badGateway(String detail, Throwable cause) {
    return CatalogCodes.badGateway(detail, DEPENDENCY, cause);
  }

  /** @param version versión del consentimiento
   * @param accepted si el alumno lo aceptó */
  public record Consent(String version, boolean accepted) { }

  /** @param loginHandle handle sellado
   * @param userCode código que el alumno escribe
   * @param verificationUri página donde se escribe el código
   * @param intervalSeconds cada cuánto consultar
   * @param expiresAt vencimiento del intento */
  public record StartResult(String loginHandle, String userCode, String verificationUri, long intervalSeconds,
      java.time.Instant expiresAt) {
    @Override
    public String toString() {
      return "StartResult[loginHandle=***, expiresAt=" + expiresAt + "]";
    }
  }

  /** @param status {@code PENDING} o {@code CONNECTED}
   * @param key la key guardada, solo en {@code CONNECTED} */
  public record PollResult(String status, StoredKey key) {
    static PollResult pending() {
      return new PollResult(PENDING, null);
    }

    static PollResult connected(StoredKey key) {
      return new PollResult(CONNECTED, key);
    }
  }
}
