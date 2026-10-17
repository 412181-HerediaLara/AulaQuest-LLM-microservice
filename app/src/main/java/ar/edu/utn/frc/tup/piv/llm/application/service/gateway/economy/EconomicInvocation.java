package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Callback de un intento Gateway con admisión y deadline existentes.
 * @param <T> resultado interno
 * @param callbacks admisión, SDK, uso y validación
 * @param deadline plazo global ya abierto */
public record EconomicInvocation<T>(Callbacks<T> callbacks, OperationDeadline deadline) {
  /** @param <T> resultado interno
   * @param admit control operativo existente
   * @param call un intento SDK con retries internos deshabilitados
   * @param usage evidencia de uso
   * @param validate validación técnica */
  public record Callbacks<T>(Runnable admit, Supplier<T> call, Function<T, TokenUsage> usage, Consumer<T> validate) {
    /** Exige los controles sin bypass implícito. */
    public Callbacks {
      Objects.requireNonNull(admit, "admit");
      Objects.requireNonNull(call, "call");
      Objects.requireNonNull(usage, "usage");
      Objects.requireNonNull(validate, "validate");
    }
  }

  /** Reutiliza el plazo vigente, sin crear otro mecanismo de timeout. */
  public EconomicInvocation {
    Objects.requireNonNull(callbacks, "callbacks");
    Objects.requireNonNull(deadline, "deadline");
  }
}
