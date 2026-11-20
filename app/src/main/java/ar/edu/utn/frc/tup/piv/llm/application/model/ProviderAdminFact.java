package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

// Hecho administrativo sobre una credencial de proveedor: lo que se audita
// y, si corresponde, se publica para el historial de Backoffice (issue 511).
// Ningún campo puede llevar un secreto, una máscara, una referencia al Vault
// ni un valor de configuración: así ni la auditoría ni el evento los filtran.
// id: identidad del hecho (la fila de auditoría o el movimiento de saldo).
// action: qué pasó. credential: la credencial, con su nombre en ese momento.
// actor: quién lo hizo y con qué correlación. occurredAt: cuándo ocurrió.
// changes: qué cambió en una edición, o null. funds: el movimiento de saldo,
// o null.
public record ProviderAdminFact(UUID id, Action action, Subject credential, CallerIdentity actor,
    Instant occurredAt, Changes changes, Funds funds) {
  /** Prefijo estable del que sale el {@code event_id}. */
  private static final String EVENT_NAMESPACE = "llm.provider-credential-audit.v1/";
  /** Alcance de una key de la organización. */
  private static final String GLOBAL = "GLOBAL";
  /** Alcance de una key de un curso. */
  private static final String COURSE = "COURSE";

  /** Exige lo que identifica al hecho. */
  public ProviderAdminFact {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(action, "action");
    Objects.requireNonNull(credential, "credential");
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(occurredAt, "occurredAt");
  }

  /** Operaciones auditadas. */
  public enum Action {
    /** Alta confirmada. */
    CREATED,
    /** Edición con cambios efectivos. */
    UPDATED,
    /** Rotación de la clave confirmada. */
    SECRET_ROTATED,
    /** Deshabilitación confirmada; no es un borrado físico. */
    DISABLED,
    /** Recarga de saldo. */
    FUNDS_TOPPED_UP,
    /** Corrección de saldo. */
    FUNDS_SET;

    /** @return la acción en {@code llm.audit_events} */
    public String auditAction() {
      return "provider-credential." + name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** @return el {@code event_type} del evento */
    public String eventType() {
      return "PROVIDER_CREDENTIAL_" + name();
    }
  }

  /** @param id credencial
   * @param displayName nombre visible al momento del hecho
   * @param providerKey protocolo del proveedor
   * @param scope GLOBAL, COURSE, USER o STUDENT
   * @param courseCohortId curso dueño, o {@code null}
   * @param organizationId organización dueña, o {@code null} si no la tiene */
  public record Subject(UUID id, String displayName, String providerKey, String scope, UUID courseCohortId,
      UUID organizationId) { }

  // De la configuración solo van los nombres de las claves: sus valores pueden
  // traer datos sensibles (una URL con credenciales o un token en la query).
  /** @param nameBefore nombre anterior, o {@code null} si no cambió
   * @param nameAfter nombre nuevo, o {@code null} si no cambió
   * @param configurationKeys claves de configuración agregadas, quitadas o cambiadas */
  public record Changes(String nameBefore, String nameAfter, List<String> configurationKeys) {
    /** Copia defensiva de las claves. */
    public Changes {
      configurationKeys = List.copyOf(configurationKeys);
    }

    /** @param oldName nombre vigente
     * @param oldConfig configuración vigente
     * @param newName nombre pedido
     * @param newConfig configuración pedida
     * @return las diferencias efectivas entre ambas */
    public static Changes between(String oldName, Map<String, String> oldConfig, String newName,
        Map<String, String> newConfig) {
      var keys = new TreeSet<String>(oldConfig.keySet());
      keys.addAll(newConfig.keySet());
      List<String> changed = new ArrayList<>();
      for (String key : keys) {
        if (!Objects.equals(oldConfig.get(key), newConfig.get(key))) {
          changed.add(key);
        }
      }
      boolean renamed = !Objects.equals(oldName, newName);
      return new Changes(renamed ? oldName : null, renamed ? newName : null, changed);
    }

    /** @return {@code true} si no cambió nada */
    public boolean none() {
      return nameAfter == null && configurationKeys.isEmpty();
    }
  }

  /** @param movement TOP_UP o SET
   * @param amountUsd monto del movimiento
   * @param reason motivo informado
   * @param fundedUsdAfter saldo cargado después del movimiento, o {@code null} */
  public record Funds(String movement, BigDecimal amountUsd, String reason, BigDecimal fundedUsdAfter) { }

  /** @return el mismo {@code event_id} cada vez que se publica este hecho */
  public UUID eventId() {
    return UUID.nameUUIDFromBytes(
        (EVENT_NAMESPACE + action.eventType() + "/" + id).getBytes(StandardCharsets.UTF_8));
  }

  // Una key personal ("Mis keys") o sin organización queda solo en la auditoría.
  /** @return si el hecho se publica para el historial de Backoffice */
  public boolean publishable() {
    return credential.organizationId() != null
        && (GLOBAL.equals(credential.scope()) || COURSE.equals(credential.scope()));
  }

  /** @return el detalle de la fila de auditoría, sin datos sensibles */
  public Map<String, Object> auditDetails() {
    Map<String, Object> details = new LinkedHashMap<>();
    details.put("provider_key", credential.providerKey());
    details.put("display_name", credential.displayName());
    details.put("scope", credential.scope());
    if (changes != null) {
      if (changes.nameAfter() != null) {
        details.put("display_name_before", changes.nameBefore());
      }
      details.put("configuration_keys", changes.configurationKeys());
    }
    return details;
  }
}
