package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.FundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.KeyFundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Fondos declarados por proveedor. Solo se agregan filas, nunca se editan. */
public interface AiProviderFundsPort {

  /** @param entry carga de fondos a agregar */
  void append(ProviderFundsEntry entry);

  /** @return la carga mas reciente de cada proveedor, por clave */
  Map<String, ProviderFundsEntry> latestByProvider();

  /** @param providerKey proveedor, en minusculas
   * @return su carga mas reciente, o vacio si nunca se declaro */
  Optional<ProviderFundsEntry> latest(String providerKey);

  /** Saldo aproximado por key (V182): agrega un movimiento del saldo de una key.
   * @param entry monto, motivo, autor e instante
   * @param credentialId key a la que corresponde
   * @param movement corrección o recarga */
  void appendMovement(ProviderFundsEntry entry, UUID credentialId, FundsMovement movement);

  /** @param credentialIds keys a leer
   * @return los movimientos de cada key pedida, en el orden en que se insertaron */
  Map<UUID, List<KeyFundsMovement>> movementsByCredential(Collection<UUID> credentialIds);

  /** @return las keys activas de los tres ámbitos, de la más vieja a la más nueva */
  List<FundedKey> keys();

  /** @param id key
   * @param providerKey protocolo
   * @param displayName nombre visible
   * @param scope {@code GLOBAL}, {@code COURSE} o {@code USER}
   * @param courseCohortId curso de una key de curso, o {@code null}
   * @param ownerUserId docente de una key personal, o {@code null} */
  record FundedKey(UUID id, String providerKey, String displayName, String scope, UUID courseCohortId,
      UUID ownerUserId) {
    /** Ámbito de las keys que paga la plataforma. */
    public static final String GLOBAL = "GLOBAL";
    /** Ámbito de las keys de un curso. */
    public static final String COURSE = "COURSE";
    /** Ámbito de las keys personales de un docente. */
    public static final String USER = "USER";
  }
}
