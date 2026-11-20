package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicClaim;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.ReservationState;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Persistencia económica atómica. Sin red ni presupuesto operativo paralelo. */
public interface EconomicLedgerPort {
  /** Abre un corte histórico conciliado explícito; nunca infiere saldo cero.
   * @param opening corte aprobado por el operador interno */
  void open(AccountOpening opening);

  /** Reserva contra asignaciones vigentes bajo lock de cohorte.
   * @param operation operación con cuenta y tarifa explícitas
   * @param lease duración acotada del claim
   * @return claim nuevo o replay del estado, sin devolver una capacidad ajena */
  Reservation reserve(LogicalOperation operation, Duration lease);

  /** Autoriza exactamente una frontera de despacho por intento antes de invocar red.
   * @param claim capacidad vigente
   * @param attempt intento con identidad estable
   * @return true en primera autorización; false nunca habilita reenvío */
  boolean authorize(EconomicClaim claim, Attempt attempt);

  /** Registra evidencia física idempotente, incluso si el claim perdió vigencia.
   * @param attemptId identidad física
   * @param evidence evidencia sin prompts ni respuestas */
  void record(UUID attemptId, PhysicalEvidence evidence);

  /** Confirma una tarifa lógica contra un intento técnicamente válido.
   * @param claim capacidad vigente
   * @param winningAttempt intento ganador de la misma operación */
  void confirm(EconomicClaim claim, UUID winningAttempt);

  /** Libera solo reservas nunca expuestas. Un timeout no implica devolución.
   * @param claim capacidad vigente */
  void release(EconomicClaim claim);

  /** Recupera HELD expirados y marca intentos expuestos sin evidencia como UNKNOWN.
   * @param limit tamaño acotado del lote
   * @return operaciones examinadas */
  int recover(int limit);

  /** Consulta interna acotada de estados retenidos, sin devolver tokens de claim.
   * @param limit tamaño del lote
   * @return operaciones pendientes */
  List<Pending> pending(int limit);

  /** Resuelve una exposición vencida con evidencia externa suficiente.
   * @param operationId operación
   * @param generation generación esperada
   * @param resolution estado final autorizado
   * @param evidenceReference referencia auditable, nunca contenido sensible */
  void reconcile(UUID operationId, long generation, ReservationState resolution, String evidenceReference);

  /** Corte inmutable, sin duplicar asignaciones o crédito disponible.
   * @param account cuenta
   * @param cutoff instante del corte
   * @param historicalDebitUsd débito histórico conciliado
   * @param evidenceReference referencia de aprobación */
  record AccountOpening(EconomicAccount account, Instant cutoff, BigDecimal historicalDebitUsd, String evidenceReference) {
    /** Escala del importe histórico. */
    private static final int AMOUNT_SCALE = 4;
    /** Capacidad entera de NUMERIC(12,4), sin definir una tarifa. */
    private static final int MONEY_INTEGER_DIGITS = 8;
    /** Longitud de referencia auditable. */
    private static final int REFERENCE_LENGTH = 128;

    /** Valida importes y referencia explícitos. */
    public AccountOpening {
      Objects.requireNonNull(account, "account");
      Objects.requireNonNull(cutoff, "cutoff");
      cutoff = cutoff.truncatedTo(ChronoUnit.MICROS);
      Objects.requireNonNull(historicalDebitUsd, "historicalDebitUsd");
      if (historicalDebitUsd.signum() < 0 || historicalDebitUsd.scale() > AMOUNT_SCALE
          || historicalDebitUsd.precision() - historicalDebitUsd.scale() > MONEY_INTEGER_DIGITS
          || evidenceReference == null || evidenceReference.isBlank() || evidenceReference.length() > REFERENCE_LENGTH
          || evidenceReference.chars().anyMatch(Character::isISOControl)) {
        throw new IllegalArgumentException("Corte histórico inválido");
      }
    }
  }

  /** Resultado de reserva. Los replays carecen de claim y nunca autorizan otro envío.
   * @param operationId identidad del cargo
   * @param state estado persistido
   * @param claim capacidad nueva, nula en replay
   * @param expiresAt vencimiento */
  record Reservation(UUID operationId, ReservationState state, EconomicClaim claim, Instant expiresAt) { }

  /** Candidato físico explícito, sin secretos.
   * @param provider proveedor real
   * @param model modelo solicitado
   * @param deploymentId deployment si se conoce
   * @param credential credencial realmente resuelta, sin inferir pagador lógico */
  record Target(String provider, String model, UUID deploymentId, CredentialAttribution credential) {
    /** Longitud máxima del proveedor. */
    private static final int PROVIDER_LENGTH = 64;
    /** Longitud del modelo compatible con la bitácora vigente. */
    private static final int MODEL_LENGTH = 128;

    /** Constructor compatible para callers internos sin credencial resuelta.
     * @param providerParam proveedor
     * @param modelParam modelo
     * @param deploymentParam deployment */
    public Target(String providerParam, String modelParam, UUID deploymentParam) {
      this(providerParam, modelParam, deploymentParam, null);
    }
    /** Valida identificadores físicos acotados. */
    public Target {
      if (provider == null || provider.isBlank() || provider.length() > PROVIDER_LENGTH
          || model == null || model.isBlank() || model.length() > MODEL_LENGTH) {
        throw new IllegalArgumentException("Destino físico inválido");
      }
    }
  }

  /** Destino comercial comprobado, independiente de la cuenta lógica.
   * @param id identidad pública de la credencial
   * @param scope GLOBAL, COURSE, USER o STUDENT, según su propietario */
  record CredentialAttribution(UUID id, String scope) {
    /** Solo admite alcances del enum provider_credential_scope (#182 y "Mis keys"). */
    public CredentialAttribution {
      Objects.requireNonNull(id, "id");
      if (!"GLOBAL".equals(scope) && !"COURSE".equals(scope) && !"USER".equals(scope)
          && !"STUDENT".equals(scope)) {
        throw new IllegalArgumentException("Alcance de credencial inválido");
      }
    }
  }

  // Identidad de intento, estable antes de ejecutar cualquier I/O del SDK. Usa
  // `//` y no Javadoc: Checkstyle exige @param por componente y PMD CommentSize
  // topa el Javadoc en 6 líneas. Componentes:
  //  - id: identidad física; ordinal: secuencia única dentro de la operación.
  //  - target: destino; price: precio aplicado, nulo si es desconocido.
  //  - courseAiEnabled: snapshot conocido de la cohorte, null si falta.
  //  - routingReason: por dónde salió la llamada, o null.
  record Attempt(UUID id, int ordinal, Target target, PriceSnapshot price, Boolean courseAiEnabled,
      String routingReason) {
    /** Compatibilidad de callers sin snapshot de modo.
     * @param idParam identidad
     * @param ordinalParam secuencia
     * @param targetParam destino
     * @param priceParam precio */
    public Attempt(UUID idParam, int ordinalParam, Target targetParam, PriceSnapshot priceParam) {
      this(idParam, ordinalParam, targetParam, priceParam, null, null);
    }

    /** Sin motivo de enrutamiento en el contexto.
     * @param idParam identidad
     * @param ordinalParam secuencia
     * @param targetParam destino
     * @param priceParam precio
     * @param courseAiParam snapshot de la cohorte, null si falta */
    public Attempt(UUID idParam, int ordinalParam, Target targetParam, PriceSnapshot priceParam,
        Boolean courseAiParam) {
      this(idParam, ordinalParam, targetParam, priceParam, courseAiParam, null);
    }

    /** Valida el intento antes de escribir o llamar al SDK. */
    public Attempt {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(target, "target");
      if (ordinal <= 0) {
        throw new IllegalArgumentException("Ordinal inválido");
      }
    }
  }

  /** Estado mínimo para diagnóstico y reconciliación internos.
   * @param operationId identidad de operación
   * @param state estado lógico
   * @param generation fencing vigente
   * @param expiresAt vencimiento del claim */
  record Pending(UUID operationId, ReservationState state, long generation, Instant expiresAt) { }
}
