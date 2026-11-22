package ar.edu.utn.frc.tup.piv.llm.application.service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

// Hasta cuándo se retiene la nota dudosa para que el docente la revise y
// llm la libere antes de que Motor cierre el intento (después, la nota llega
// sin recalcular recompensas).
//
// El plazo de cierre lo decide Motor por organización (parámetro
// t03.correction.practical_deadline_hours, 24 h) y llm no lo recibe: ni
// ATTEMPT_CLOSED ni un evento o consulta de Motor lo traen. Hasta que haya un
// contrato para eso se configura acá, y hay que mantenerlo alineado con Motor:
// llm.evaluation.review.motor-deadline para todas y motor-deadlines
// ("orgId=PT12H,orgId=PT30H") para las que tengan otro.
//
// La retención es la menor entre el tope y el plazo de la organización menos
// el margen, desde el cierre del intento. Sin dato de cierre no se retiene
// (no se sabe cuánto falta), ni si queda menos que la ventana mínima.
/** Política de retención de la nota dudosa, según el plazo de Motor. */
@Component
public class ReviewHoldPolicy {
  /** Partes de una entrada de plazos: organización y duración. */
  private static final int PAIR_PARTS = 2;

  /** Tope de la retención, contado desde el cierre del intento. */
  private final Duration hold;
  /** Cuánto antes del cierre de Motor se libera la nota. */
  private final Duration safetyMargin;
  /** Lo mínimo que tiene que quedar para que valga la pena retener. */
  private final Duration minimumWindow;
  /** Plazo de cierre de Motor para las organizaciones sin valor propio. */
  private final Duration defaultDeadline;
  /** Plazo de cierre de Motor de las organizaciones que tienen uno propio. */
  private final Map<UUID, Duration> deadlines;

  /** @param holdParam tope de la retención
   * @param safetyMarginParam margen antes del cierre
   * @param minimumWindowParam ventana mínima de revisión
   * @param defaultDeadlineParam plazo de Motor por defecto
   * @param deadlinesParam plazos por organización: orgId=PT12H, por coma */
  public ReviewHoldPolicy(
      @Value("${llm.evaluation.review.hold:PT20H}") Duration holdParam,
      @Value("${llm.evaluation.review.safety-margin:PT1H}") Duration safetyMarginParam,
      @Value("${llm.evaluation.review.min-window:PT1H}") Duration minimumWindowParam,
      @Value("${llm.evaluation.review.motor-deadline:PT24H}") Duration defaultDeadlineParam,
      @Value("${llm.evaluation.review.motor-deadlines:}") String deadlinesParam) {
    this.hold = positive(holdParam, "llm.evaluation.review.hold");
    this.safetyMargin = nonNegative(safetyMarginParam, "llm.evaluation.review.safety-margin");
    this.minimumWindow = nonNegative(minimumWindowParam, "llm.evaluation.review.min-window");
    this.defaultDeadline = positive(defaultDeadlineParam, "llm.evaluation.review.motor-deadline");
    this.deadlines = parse(deadlinesParam);
  }

  /** @param organizationId organización dueña del intento
   * @return el plazo de cierre de Motor supuesto para esa organización */
  public Duration motorDeadlineOf(UUID organizationId) {
    return deadlines.getOrDefault(organizationId, defaultDeadline);
  }

  /** @param organizationId organización dueña del intento
   * @return cuánto se retiene la nota desde el cierre; cero o negativo si
   *     el plazo de Motor no supera el margen */
  public Duration holdOf(UUID organizationId) {
    Duration derived = motorDeadlineOf(organizationId).minus(safetyMargin);
    return derived.compareTo(hold) < 0 ? derived : hold;
  }

  /** @param organizationId organización dueña del intento
   * @param closedAt cierre del intento, o nulo si no se conoce
   * @param now instante de la evaluación
   * @return hasta cuándo se retiene la nota, o vacío si hay que publicarla
   *     ya: no se sabe cuándo cerró o no queda la ventana mínima */
  public Optional<Instant> dueAt(UUID organizationId, Instant closedAt, Instant now) {
    return closedAt == null ? Optional.empty() : dueFrom(organizationId, closedAt, now);
  }

  private Optional<Instant> dueFrom(UUID organizationId, Instant closedAt, Instant now) {
    // A microsegundos, como se guarda: el evento y la fila coinciden.
    Instant due = closedAt.plus(holdOf(organizationId)).truncatedTo(ChronoUnit.MICROS);
    boolean enoughTime = Duration.between(now, due).compareTo(minimumWindow) > 0;
    return enoughTime ? Optional.of(due) : Optional.empty();
  }

  private static Map<UUID, Duration> parse(String raw) {
    Map<UUID, Duration> parsed = new HashMap<>();
    if (raw == null || raw.isBlank()) {
      return Map.of();
    }
    for (String entry : raw.split(",")) {
      String[] pair = entry.trim().split("=", PAIR_PARTS + 1);
      if (pair.length != PAIR_PARTS) {
        throw new IllegalArgumentException(
            "llm.evaluation.review.motor-deadlines espera orgId=duración: " + entry);
      }
      parsed.put(UUID.fromString(pair[0].trim()),
          positive(Duration.parse(pair[1].trim()), "llm.evaluation.review.motor-deadlines"));
    }
    return Map.copyOf(parsed);
  }

  private static Duration positive(Duration value, String name) {
    if (value == null || value.isNegative() || value.isZero()) {
      throw new IllegalArgumentException(name + " debe ser positivo");
    }
    return value;
  }

  private static Duration nonNegative(Duration value, String name) {
    if (value == null || value.isNegative()) {
      throw new IllegalArgumentException(name + " no puede ser negativo");
    }
    return value;
  }
}
