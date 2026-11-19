package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.time.OffsetDateTime;
import java.util.Map;

/** El alumno usó todas las interacciones del período: 429 con Retry-After y
 * cuándo se restablecen. */
public final class InteractionLimitReachedException extends CodedException {
  private static final long serialVersionUID = 1L;
  /** Segundos hasta que se restablece. */
  private final long retryAfterSeconds;

  /** @param limit interacciones por período
   * @param period DAILY, WEEKLY o MONTHLY
   * @param resetsAt cuándo empieza el período siguiente
   * @param seconds segundos hasta entonces, al menos uno */
  public InteractionLimitReachedException(int limit, String period, OffsetDateTime resetsAt, long seconds) {
    super(CatalogCodes.LLM_NOTEBOOK_INTERACTION_LIMIT_REACHED,
        "Llegaste al límite de interacciones del cuaderno. Se restablece el " + resetsAt,
        Map.of("limit", limit, "period", period, "resets_at", resetsAt.toString(),
            "retryAfterSeconds", Math.max(1, seconds)));
    this.retryAfterSeconds = Math.max(1, seconds);
  }

  /** @return segundos hasta que se restablece */
  public long retryAfter() {
    return retryAfterSeconds;
  }
}
