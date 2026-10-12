package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import java.util.Optional;

/** Candado entre instancias para que dos admins no completen a la vez las
 * respuestas de un mismo proveedor y gasten su cuota dos veces (MOD-H10b). Si
 * la instancia que lo tiene se cae, se libera sola. */
public interface ModerationCompletionLockPort {

  /** Un candado tomado; se libera al cerrarlo. */
  interface Held extends AutoCloseable {

    /** Libera el candado. */
    @Override
    void close();
  }

  /** @param provider id del proveedor
   * @return el candado, o vacío si otra corrida ya lo tiene */
  Optional<Held> tryAcquire(String provider);

  /** @param provider id del proveedor
   * @return true si alguna instancia lo tiene ahora */
  boolean isHeld(String provider);
}
