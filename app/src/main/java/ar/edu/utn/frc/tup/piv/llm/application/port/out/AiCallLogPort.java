package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import java.time.Instant;
import java.util.List;

/** Registro persistente de las llamadas de IA del Gateway. */
public interface AiCallLogPort {

  /** Guarda una llamada terminada.
   * @param entry llamada a guardar, sin texto de pedido ni respuesta */
  void save(AiCallEntry entry);

  /** Guarda una llamada lógica de calibración con function_key {@code CALIBRATION}.
   * Nunca cuenta para topes, presupuestos ni cuotas.
   * @param entry llamada de calibración, sin pedido ni respuesta */
  default void saveCalibration(CalibrationCallEntry entry) {
    throw new UnsupportedOperationException("El registro no admite llamadas de calibración");
  }

  /** @param since inicio del periodo, inclusivo
   * @return llamadas exitosas y costo por funcion desde {@code since} */
  List<AiDailyUsage> successfulUsageSince(Instant since);
}
