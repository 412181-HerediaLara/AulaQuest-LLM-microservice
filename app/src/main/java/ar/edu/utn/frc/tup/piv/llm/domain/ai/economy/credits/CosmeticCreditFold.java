package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Saldo cosmético de Créditos: recorre en orden entradas y usos de un
 * alumno. Cada entrada suma sin dejar el saldo negativo; cada uso resta
 * {@code min(costo, saldo)}. Con saldo 0 no hay movimiento ni deuda.
 * Invariantes: received = available + used; used = suma de usedByDomain;
 * la suma firmada de los movimientos es available. */
public final class CosmeticCreditFold {
  /** Orden cronológico; ante el mismo instante, las entradas primero. */
  private static final Comparator<Event> ORDER = Comparator.comparing(Event::at)
      .thenComparing(event -> event.usage() == null ? 0 : 1).thenComparing(Event::id);

  private CosmeticCreditFold() { }

  /** @param inflows asignaciones, recargas y compras del alumno
   * @param usages usos con costo conocido, ya agrupados por turno
   * @return saldo, totales y movimientos visibles */
  public static Result fold(List<Inflow> inflows, List<Usage> usages) {
    var events = new ArrayList<Event>(inflows.size() + usages.size());
    inflows.forEach(inflow -> events.add(new Event(inflow.id(), inflow.at(), inflow, null)));
    usages.forEach(usage -> events.add(new Event(usage.id(), usage.at(), null, usage)));
    events.sort(ORDER);
    BigDecimal balance = BigDecimal.ZERO;
    BigDecimal used = BigDecimal.ZERO;
    var steps = new ArrayList<Step>();
    var byDomain = new LinkedHashMap<String, BigDecimal>();
    for (Event event : events) {
      BigDecimal applied;
      if (event.usage() == null) {
        BigDecimal next = balance.add(event.inflow().deltaUsd()).max(BigDecimal.ZERO);
        applied = next.subtract(balance);
        balance = next;
      } else {
        BigDecimal debit = event.usage().costUsd().min(balance);
        balance = balance.subtract(debit);
        used = used.add(debit);
        byDomain.merge(event.usage().domain(), debit, BigDecimal::add);
        applied = debit.negate();
      }
      if (applied.signum() != 0) {
        steps.add(new Step(event.at(), applied, event.inflow(), event.usage()));
      }
    }
    byDomain.values().removeIf(amount -> amount.signum() == 0);
    return new Result(balance, used, List.copyOf(steps), Map.copyOf(byDomain));
  }

  /** @param id identidad estable de la fila
   * @param at instante de la entrada
   * @param deltaUsd efecto firmado declarado (una reducción es negativa)
   * @param source origen persistido de la fila
   * @param actor quien la registró, o null */
  public record Inflow(String id, Instant at, BigDecimal deltaUsd, String source, UUID actor) {
    /** Exige identidad, instante y monto. */
    public Inflow {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(deltaUsd, "deltaUsd");
    }
  }

  /** @param id identidad estable del turno
   * @param at instante del turno
   * @param costUsd costo real conocido, no negativo
   * @param domain dominio de IA del turno
   * @param relatedCall primera llamada del turno, o null */
  public record Usage(String id, Instant at, BigDecimal costUsd, String domain, UUID relatedCall) {
    /** Exige identidad, instante, dominio y un costo no negativo. */
    public Usage {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(domain, "domain");
      if (costUsd == null || costUsd.signum() < 0) {
        throw new IllegalArgumentException("costUsd debe ser conocido y no negativo");
      }
    }
  }

  /** Movimiento visible con lo realmente aplicado.
   * @param at instante
   * @param appliedUsd efecto firmado aplicado al saldo, nunca 0
   * @param inflow entrada que lo originó, o null
   * @param usage uso que lo originó, o null */
  public record Step(Instant at, BigDecimal appliedUsd, Inflow inflow, Usage usage) {
    /** @return si proviene de una entrada */
    public boolean isInflow() {
      return inflow != null;
    }
  }

  /** @param availableUsd saldo final, nunca negativo
   * @param usedUsd suma de lo aplicado a usos
   * @param movements movimientos visibles en orden cronológico
   * @param usedByDomain lo aplicado por dominio, sin ceros */
  public record Result(BigDecimal availableUsd, BigDecimal usedUsd, List<Step> movements,
      Map<String, BigDecimal> usedByDomain) {
    /** @return lo recibido: saldo disponible más lo usado */
    public BigDecimal receivedUsd() {
      return availableUsd.add(usedUsd);
    }
  }

  private record Event(String id, Instant at, Inflow inflow, Usage usage) { }
}
