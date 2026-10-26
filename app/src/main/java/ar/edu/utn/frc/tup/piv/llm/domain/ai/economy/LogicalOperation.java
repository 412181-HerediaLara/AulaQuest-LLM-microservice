package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/** Intención económica explícita, sin política de pagadores implícita.
 * @param key identidad del comando
 * @param account cuenta autorizada
 * @param terms tarifa explícita
 * @param trace correlación
 * @param attribution origen físico independiente del pagador */
public record LogicalOperation(Key key, EconomicAccount account, Terms terms,
    Trace trace, AiCallAttribution attribution) {
  /** Escala máxima compatible con asignaciones existentes. */
  private static final int MONEY_SCALE = 4;
  /** Dígitos enteros compatibles con NUMERIC(12,4). */
  private static final int MONEY_INTEGER_DIGITS = 8;
  /** Longitud de referencias económicas. */
  private static final int REFERENCE_LENGTH = 128;
  /** Límite de correlación HTTP conservado íntegramente. */
  private static final int REQUEST_LENGTH = 200;
  /** Longitud de llamador y operación. */
  private static final int KEY_LENGTH = 64;
  /** Longitud de correlación persistida. */
  private static final int TRACE_LENGTH = 255;

  /** Valida configuración explícita y moneda representable. */
  public LogicalOperation {
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(account, "account");
    Objects.requireNonNull(terms, "terms");
    Objects.requireNonNull(trace, "trace");
    Objects.requireNonNull(attribution, "attribution");
    if (!account.courseCohortId().equals(attribution.courseCohortId())) {
      throw new IllegalArgumentException("La atribución debe corresponder a la cohorte autorizada");
    }
  }

  /** Tarifa versionada sin valores de producción por defecto.
   * @param function función solicitada
   * @param tariffVersion versión explícita
   * @param amountUsd importe lógico separado del costo físico
   * @param mode modalidad explícita, sin tarifa ficticia */
  public record Terms(ModelFunction function, String tariffVersion, BigDecimal amountUsd, SettlementMode mode) {
    /** @param functionParam función
     * @param tariffParam tarifa fija
     * @param amountParam importe fijo */
    public Terms(ModelFunction functionParam, String tariffParam, BigDecimal amountParam) {
      this(functionParam, tariffParam, amountParam, SettlementMode.FIXED);
    }

    /** Valida moneda y configuración requerida. */
    public Terms {
      Objects.requireNonNull(function, "function");
      Objects.requireNonNull(mode, "mode");
      if (mode == SettlementMode.FIXED) {
        text(tariffVersion, REFERENCE_LENGTH);
      }
      if (mode == SettlementMode.PROVIDER_COST && (tariffVersion != null || amountUsd != null)
          || mode == SettlementMode.FIXED && (amountUsd == null || amountUsd.signum() <= 0 || amountUsd.scale() > MONEY_SCALE
          || amountUsd.precision() - amountUsd.scale() > MONEY_INTEGER_DIGITS)) {
        throw new IllegalArgumentException("Importe lógico explícito inválido");
      }
    }
  }

  /** Dos modalidades del mismo ledger. */
  public enum SettlementMode {
    /** Contrato anterior, intacto. */
    FIXED,
    /** Liquidaciones por intento; no tiene tarifa fija. */
    PROVIDER_COST
  }

  /** @return función solicitada */
  public ModelFunction function() {
    return terms.function();
  }

  /** @return tarifa explícita */
  public String tariffVersion() {
    return terms.tariffVersion();
  }

  /** @return importe lógico */
  public BigDecimal amountUsd() {
    return terms.amountUsd();
  }

  /** Clave de negocio; fingerprint es SHA-256 de contenido, nunca el contenido.
   * @param caller llamador técnico autenticado por la futura integración
   * @param operation tipo de operación
   * @param idempotencyKey clave estable entre reintentos
   * @param fingerprint huella canónica del pedido */
  public record Key(String caller, String operation, UUID idempotencyKey, String fingerprint) {
    /** Valida la identidad antes de persistir o despachar. */
    public Key {
      text(caller, KEY_LENGTH);
      text(operation, KEY_LENGTH);
      Objects.requireNonNull(idempotencyKey, "idempotencyKey");
      if (fingerprint == null || !fingerprint.matches("[a-f0-9]{64}")) {
        throw new IllegalArgumentException("Se requiere una huella SHA-256 canónica");
      }
    }
  }

  /** Correlación capturada explícitamente; no depende de ThreadLocal.
   * @param requestId X-Request-Id
   * @param traceparent contexto W3C */
  public record Trace(String requestId, String traceparent) {
    /** Exige correlación completa para el camino protegido. */
    public Trace {
      text(requestId, REQUEST_LENGTH);
      text(traceparent, TRACE_LENGTH);
    }
  }

  /** Valida metadatos acotados, sin normalización silenciosa. */
  static void text(String value, int maxLength) {
    if (value == null || value.isBlank() || value.length() > maxLength || value.chars().anyMatch(Character::isISOControl)) {
      throw new IllegalArgumentException("Metadato económico inválido");
    }
  }
}
