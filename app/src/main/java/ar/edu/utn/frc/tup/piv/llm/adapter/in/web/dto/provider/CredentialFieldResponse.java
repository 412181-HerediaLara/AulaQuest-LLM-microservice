package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;

// DTO de frontera HTTP para CredentialField; componentes en snake_case.
public record CredentialFieldResponse(
    String key, String label, boolean secret, boolean required, String hint) {

  /**
   * @param field campo de credencial declarado por el adaptador.
   * @return el DTO de frontera.
   */
  public static CredentialFieldResponse from(CredentialField field) {
    return new CredentialFieldResponse(
        field.key(), field.label(), field.secret(), field.required(), field.hint());
  }
}
