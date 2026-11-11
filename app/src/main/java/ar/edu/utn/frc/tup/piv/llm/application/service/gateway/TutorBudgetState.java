package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.BudgetPolicyLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Estado local del tutor. Un permiso retiene su período y organización. */
final class TutorBudgetState {
  /** Contadores del período actual por organización y función; la organización null
   * identifica fixtures. Cada función del perfil TUTOR tiene su propio cupo. */
  private final Map<SlotKey, Slot> slots;

  TutorBudgetState() {
    slots = new HashMap<>();
  }

  synchronized int inFlight(ModelFunction function, UUID organization) {
    Slot slot = slots.get(new SlotKey(organization, function));
    return function.tutorProfile() && slot != null ? slot.inFlight : 0;
  }

  synchronized boolean tokensExhausted(ModelFunction function, UUID organization, BudgetPolicyLimits policy) {
    Slot slot = slots.get(new SlotKey(organization, function));
    long used = slot == null ? 0 : slot.tokens;
    return function.tutorProfile() && policy != null && used >= policy.maxTokens();
  }

  synchronized GatewayBudget.Permit acquire(ModelFunction function, UUID organization) {
    Slot slot = slots.computeIfAbsent(new SlotKey(organization, function), unused -> new Slot());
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
    if (function.tutorProfile()) {
      slots.computeIfAbsent(new SlotKey(organization, function), unused -> new Slot()).tokens += tokens;
    }
  }

  synchronized void clearTokens() {
    slots.values().forEach(slot -> slot.tokens = 0);
  }

  synchronized void reset() {
    // Los permisos viejos conservan su Slot: cerrarlos no toca el día nuevo.
    slots.clear();
  }

  /** Clave de un cupo por organización y función.
   * @param organization organización, o null
   * @param function función del perfil TUTOR */
  private record SlotKey(UUID organization, ModelFunction function) { }

  /** Estado de una organización y función en un período; bajo el monitor exterior. */
  private static final class Slot {
    /** Llamadas que mantienen un permiso abierto. */
    private int inFlight;
    /** Tokens que ya informó el proveedor. */
    private long tokens;
  }
}
