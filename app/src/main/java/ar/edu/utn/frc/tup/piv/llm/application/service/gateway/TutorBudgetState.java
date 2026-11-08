package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.BudgetPolicyLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Estado local del tutor. Un permiso retiene su período y organización. */
final class TutorBudgetState {
  /** Contadores del período actual; null identifica fixtures sin organización. */
  private final Map<UUID, Slot> slots = new HashMap<>();

  TutorBudgetState() {
    // Los contadores de una organización se crean al registrar su primer uso.
  }

  synchronized int inFlight(ModelFunction function, UUID organization) {
    Slot slot = slots.get(organization);
    return function == ModelFunction.TUTOR && slot != null ? slot.inFlight : 0;
  }

  synchronized boolean tokensExhausted(ModelFunction function, UUID organization, BudgetPolicyLimits policy) {
    Slot slot = slots.get(organization);
    long used = slot == null ? 0 : slot.tokens;
    return function == ModelFunction.TUTOR && policy != null && used >= policy.maxTokens();
  }

  synchronized GatewayBudget.Permit acquire(UUID organization) {
    Slot slot = slots.computeIfAbsent(organization, unused -> new Slot());
    slot.inFlight++;
    var closed = new AtomicBoolean();
    return () -> release(slot, closed);
  }

  private synchronized void release(Slot slot, AtomicBoolean closed) {
    if (closed.compareAndSet(false, true)) {
      slot.inFlight--;
    }
  }

  synchronized void record(ModelFunction function, UUID organization, long tokens) {
    if (function == ModelFunction.TUTOR) {
      slots.computeIfAbsent(organization, unused -> new Slot()).tokens += tokens;
    }
  }

  synchronized void clearTokens() {
    slots.values().forEach(slot -> slot.tokens = 0);
  }

  synchronized void reset() {
    // Los permisos viejos conservan su Slot: cerrarlos no toca el día nuevo.
    slots.clear();
  }

  /** Estado de una organización en un período; acceso bajo el monitor exterior. */
  private static final class Slot {
    /** Llamadas que mantienen un permiso abierto. */
    private int inFlight;
    /** Tokens que ya informó el proveedor. */
    private long tokens;
  }
}
