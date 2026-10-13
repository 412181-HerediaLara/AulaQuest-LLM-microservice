package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import java.time.Instant;
import java.util.List;

/** Registro persistente de las llamadas de IA del Gateway. */
public interface AiCallLogPort {

  /** Guarda una llamada terminada.
   * @param entry llamada a guardar, sin texto de pedido ni respuesta */
  void save(AiCallEntry entry);

  /** @param since inicio del periodo, inclusivo
   * @return llamadas exitosas y costo por funcion desde {@code since} */
  List<AiDailyUsage> successfulUsageSince(Instant since);
}
