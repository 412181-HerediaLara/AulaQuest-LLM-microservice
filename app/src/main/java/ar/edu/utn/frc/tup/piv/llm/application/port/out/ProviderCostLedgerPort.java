package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/** Costo de proveedor sobre el ledger canónico, sin otro monedero. */
public interface ProviderCostLedgerPort {
  /** Reserva un sobre antes de cualquier despacho.
   * @param request identidad autenticada y cotización acotada
   * @return permiso nuevo; un replay nunca permite reenviar */
  Admission begin(Request request);

  /** Transfiere reserva al intento y registra el único hecho físico atómicamente.
   * @param claim capacidad de la solicitud
   * @param attempt intento físico canónico
   * @param maximumUsd cota específica del intento
   * @return true solamente en el primer despacho */
  boolean authorize(Claim claim, PhysicalAttemptPort.Request attempt, BigDecimal maximumUsd);

  /** Cierra nuevas admisiones y libera solo el sobre no expuesto.
   * @param claim capacidad original */
  void finish(Claim claim);

  /** Lee importes en un snapshot consistente; nunca crea cuentas ni asignaciones.
   * @param account identidad de la cuenta
   * @return proyección financiera */
  Balance balance(EconomicAccount account);

  /** Snapshot para filtrar candidatos; authorize conserva la autoridad atómica.
   * @param claim solicitud vigente
   * @return disponible más reserva propia, menos el mínimo */
  default BigDecimal capacity(Claim claim) {
    throw new UnsupportedOperationException("El ledger no soporta vista de capacidad de solicitud");
  }

  /** Recupera sobres vencidos sin reenviar ni devolver retenciones expuestas.
   * @param limit tamaño acotado
   * @return solicitudes cerradas */
  int recoverRequests(int limit);

  /** @param account pagador
   * @param key identidad idempotente
   * @param attribution propósito de la solicitud
   * @param terms cotización y plazo
   * @param trace correlación */
  record Request(EconomicAccount account, LogicalOperation.Key key, AiCallAttribution attribution,
      RequestTerms terms, LogicalOperation.Trace trace) {
    /** Verifica identidad sin aceptar un pagador fabricado por el cliente. */
    public Request {
      Objects.requireNonNull(account, "account");
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(attribution, "attribution");
      Objects.requireNonNull(terms, "terms");
      Objects.requireNonNull(trace, "trace");
      if (!account.courseCohortId().equals(attribution.courseCohortId())
          || account.kind() == EconomicAccount.Kind.STUDENT && !account.studentId().equals(attribution.userId())) {
        throw new IllegalArgumentException("Pagador y atribución incompatibles");
      }
    }
  }

  /** @param maximumUsd reserva inicial
   * @param minimumAvailableUsd mínimo posterior a la reserva
   * @param deadline fin del permiso de despacho */
  record RequestTerms(BigDecimal maximumUsd, BigDecimal minimumAvailableUsd, Instant deadline) {
    /** Conserva la precisión, sin truncar el plazo. */
    public RequestTerms {
      maximumUsd = EconomicMoney.nonNegative(maximumUsd);
      minimumAvailableUsd = EconomicMoney.nonNegative(minimumAvailableUsd);
      deadline = Objects.requireNonNull(deadline, "deadline").truncatedTo(ChronoUnit.MICROS);
    }
  }

  /** @param requestId identidad estable
   * @param token capacidad interna, nunca publicada */
  record Claim(UUID requestId, UUID token) {
    /** Exige capacidad completa. */
    public Claim {
      Objects.requireNonNull(requestId, "requestId");
      Objects.requireNonNull(token, "token");
    }

    /** @return descripción sin token */
    @Override
    public String toString() {
      return "ProviderCostClaim[redacted]";
    }
  }

  /** @param requestId solicitud original
   * @param claim null en replay */
  record Admission(UUID requestId, Claim claim) { }

  /** @param allocatedUsd última asignación o remanente del curso
   * @param historicalDebitUsd corte conciliado
   * @param settledUsd liquidaciones posteriores
   * @param reservedUsd retenciones actuales
   * @param opened existencia del corte explícito */
  record Balance(BigDecimal allocatedUsd, BigDecimal historicalDebitUsd, BigDecimal settledUsd,
      BigDecimal reservedUsd, boolean opened) {
    /** @return capacidad disponible; permite deuda excepcional auditable */
    public BigDecimal availableUsd() {
      return allocatedUsd.subtract(historicalDebitUsd).subtract(settledUsd).subtract(reservedUsd);
    }
  }
}
