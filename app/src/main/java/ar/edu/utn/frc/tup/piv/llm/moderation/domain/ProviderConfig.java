package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Con qué respondió un proveedor (MOD-H10b): una respuesta guardada solo
 * vale para la misma configuración.
 * @param provider id del proveedor
 * @param model modelo configurado
 * @param fingerprint huella de lo que condiciona la respuesta */
public record ProviderConfig(String provider, String model, String fingerprint) {

  /** Exige los tres datos. */
  public ProviderConfig {
    if (blank(provider) || blank(model) || blank(fingerprint)) {
      throw new IllegalArgumentException("provider, model y fingerprint son obligatorios");
    }
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }

  /** @return huella de proveedor, modelo y configuración que acredita el examen */
  public String identityFingerprint() {
    return ContentHash.sha256(provider + "|" + model + "|" + fingerprint);
  }
}
