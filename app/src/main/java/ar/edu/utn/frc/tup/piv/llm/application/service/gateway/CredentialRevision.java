package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostQuotes;
import java.util.Map;

/** Identidad técnica de revisión; nunca lee ni calcula huellas de la API key. */
public final class CredentialRevision {
  private CredentialRevision() { }

  /** @param credential revisión leída de persistencia
   * @return huella de configuración pública, versión de Vault y rotación */
  public static String of(Credential credential) {
    return ProviderCostQuotes.configurationFingerprint(Map.of(
        "configuration", ProviderCostQuotes.configurationFingerprint(credential.configuration()),
        "provider", credential.providerKey(),
        "version", String.valueOf(credential.secrets().secretVersion()),
        "rotation", String.valueOf(credential.status().rotatedAt())));
  }
}
