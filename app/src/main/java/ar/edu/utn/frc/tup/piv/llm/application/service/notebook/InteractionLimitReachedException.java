package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.time.OffsetDateTime;
import java.util.Map;

/** El alumno usó todas las interacciones del período, o llegó al techo
 * antiabuso con su propia key: 429 con Retry-After y cuándo se restablecen. */
public final class InteractionLimitReachedException extends CodedException {
  private static final long serialVersionUID = 1L;
  /** Segundos hasta que se restablece. */
  private final long retryAfterSeconds;

  /** @param reached límite, período, carril y cuándo se restablece
   * @param seconds segundos hasta entonces, al menos uno */
  public InteractionLimitReachedException(Reached reached, long seconds) {
    super(CatalogCodes.LLM_NOTEBOOK_INTERACTION_LIMIT_REACHED,
        "Llegaste al límite de interacciones del cuaderno. Se restablece el " + reached.resetsAt(),
        Map.of("limit", reached.limit(), "period", reached.period(), "lane", reached.lane(),
            "resets_at", reached.resetsAt().toString(), "retryAfterSeconds", Math.max(1, seconds)));
    this.retryAfterSeconds = Math.max(1, seconds);
  }

  /** @return segundos hasta que se restablece */
  public long retryAfter() {
    return retryAfterSeconds;
  }

  /** @param limit interacciones por período
   * @param period DAILY, WEEKLY o MONTHLY
   * @param lane COURSE o STUDENT_KEY
   * @param resetsAt cuándo empieza el período siguiente */
  public record Reached(int limit, String period, String lane, OffsetDateTime resetsAt) { }
}
