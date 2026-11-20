package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.UUID;

// Cuerpo de los eventos PROVIDER_CREDENTIAL_* (contrato propuesto a
// Backoffice, issue 511). La correlación (traceparent y X-Request-Id) viaja
// solo en los headers. No hay campo para secretos, máscaras, referencias al
// Vault ni valores de configuración: se arma desde ProviderAdminFact, que no
// los tiene. schemaVersion: versión del cuerpo. credentialId: igual a la
// clave del mensaje. occurredAt: fecha y hora UTC del hecho. actor: quién lo
// hizo. entity: la credencial, con su nombre en ese momento. changes, funds
// y reason viajan solo en la edición y en los movimientos de saldo.
@JsonInclude(JsonInclude.Include.NON_NULL)
record ProviderCredentialAuditPayload(int schemaVersion, UUID credentialId, String occurredAt, Actor actor,
    Entity entity, Changes changes, Funds funds, String reason) {
  /** Versión vigente del cuerpo. */
  static final int SCHEMA_VERSION = 1;
  /** Tipo estable del recurso. */
  static final String ENTITY_TYPE = "PROVIDER_CREDENTIAL";
  /** El actor de estas operaciones siempre es una persona. */
  static final String PERSON = "PERSON";

  /** @param userId usuario que hizo la operación
   * @param kind tipo de actor
   * @param viaService servicio que actuó en su nombre, o {@code null} */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  record Actor(UUID userId, String kind, String viaService) { }

  /** @param type tipo estable del recurso
   * @param displayName nombre al momento del hecho
   * @param providerKey protocolo del proveedor
   * @param scope GLOBAL o COURSE
   * @param courseCohortId curso dueño, o {@code null} */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  record Entity(String type, String displayName, String providerKey, String scope, UUID courseCohortId) { }

  /** @param before nombre anterior
   * @param after nombre nuevo */
  record NameChange(String before, String after) { }

  /** @param displayName cambio de nombre, o {@code null}
   * @param configurationKeys nombres de las claves de configuración que cambiaron */
  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  record Changes(NameChange displayName, List<String> configurationKeys) { }

  /** @param movementId movimiento de saldo
   * @param movement TOP_UP o SET
   * @param amountUsd monto del movimiento
   * @param fundedUsdAfter saldo cargado después, o {@code null} */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  record Funds(UUID movementId, String movement, String amountUsd, String fundedUsdAfter) { }

  /** @param fact hecho confirmado
   * @return su cuerpo de evento */
  static ProviderCredentialAuditPayload of(ProviderAdminFact fact) {
    CallerIdentity actor = fact.actor();
    ProviderAdminFact.Subject credential = fact.credential();
    ProviderAdminFact.Funds funds = fact.funds();
    return new ProviderCredentialAuditPayload(SCHEMA_VERSION, credential.id(), fact.occurredAt().toString(),
        new Actor(actor.delegatedUserId(), PERSON, actor.user() ? null : actor.serviceId()),
        new Entity(ENTITY_TYPE, credential.displayName(), credential.providerKey(), credential.scope(),
            credential.courseCohortId()),
        changes(fact.changes()), funds(fact.id(), funds), funds == null ? null : funds.reason());
  }

  private static Changes changes(ProviderAdminFact.Changes changes) {
    if (changes == null) {
      return null;
    }
    return new Changes(
        changes.nameAfter() == null ? null : new NameChange(changes.nameBefore(), changes.nameAfter()),
        changes.configurationKeys());
  }

  private static Funds funds(UUID movementId, ProviderAdminFact.Funds funds) {
    if (funds == null) {
      return null;
    }
    return new Funds(movementId, funds.movement(), funds.amountUsd().toPlainString(),
        funds.fundedUsdAfter() == null ? null : funds.fundedUsdAfter().toPlainString());
  }
}
