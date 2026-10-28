package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Rechaza URLs de proveedor que apuntan a la red interna (SSRF, HU 10087).
 * Un docente puede cargar una key y apretar "Probar conexión": sin este
 * control, el servidor le mandaría pedidos a máquinas internas, a sí mismo o
 * a los metadatos de la nube. Se aplica al guardar y también al conectar. */
@Component
public class ProviderEndpointGuard {

  /** Mensaje para el usuario: no repite la URL ni la dirección resuelta. */
  static final String INTERNAL_ADDRESS =
      "La URL del proveedor apunta a una dirección interna. Usá la dirección pública del proveedor.";

  /** Si se admiten direcciones internas: solo desarrollo y tests locales. */
  private final boolean allowPrivate;

  /** @param allowPrivateParam {@code true} solo en desarrollo o tests */
  public ProviderEndpointGuard(
      @Value("${llm.providers.allow-private-endpoints:false}") boolean allowPrivateParam) {
    this.allowPrivate = allowPrivateParam;
  }

  /** @return un control que no admite direcciones internas, el de producción */
  public static ProviderEndpointGuard strict() {
    return new ProviderEndpointGuard(false);
  }

  /** Revisa cada valor de configuración que sea una URL http/https.
   * @param credential configuración pública y secretos de la credencial
   * @throws ProviderException INVALID_CONFIGURATION si apunta a la red interna */
  public void check(ProviderCredentialMaterial credential) {
    if (allowPrivate || credential == null) {
      return;
    }
    credential.configuration().values().stream()
        .filter(ProviderEndpointGuard::looksLikeHttpUrl)
        .forEach(ProviderEndpointGuard::requirePublic);
  }

  private static boolean looksLikeHttpUrl(String value) {
    String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    return normalized.startsWith("http://") || normalized.startsWith("https://");
  }

  private static void requirePublic(String url) {
    String host;
    try {
      host = URI.create(url.trim()).getHost();
    } catch (IllegalArgumentException malformed) {
      // La forma de la URL la valida cada adapter con su propio mensaje.
      return;
    }
    if (host == null || !resolves(host)) {
      // Un host que no resuelve no conecta: falla después como proveedor no
      // disponible.
      return;
    }
    try {
      OutboundUrlGuard.requirePublicHttpUrl(url.trim());
    } catch (IllegalArgumentException internal) {
      throw new ProviderException("INVALID_CONFIGURATION", INTERNAL_ADDRESS, internal,
          ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
    }
  }

  private static boolean resolves(String host) {
    try {
      InetAddress.getAllByName(host);
      return true;
    } catch (UnknownHostException dnsFailure) {
      return false;
    }
  }
}
