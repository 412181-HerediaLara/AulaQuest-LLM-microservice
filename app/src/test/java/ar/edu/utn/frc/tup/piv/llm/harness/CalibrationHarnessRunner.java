package ar.edu.utn.frc.tup.piv.llm.harness;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Arnés de medición de la meta de calibración (WS-J): corre las tandas que piden las propiedades
 * {@code harness.*} (ver {@link HarnessSettings}) por el camino real de la calibración, con el proveedor falso o con
 * OpenCode Go, y escribe el checkpoint, el reporte y los {@code cases-*.json}. La lógica está en
 * {@link CalibrationHarnessSupport}.
 *
 * <p>Nombre a propósito fuera de los patrones {@code *IT} y {@code *Test}: Failsafe y Surefire no lo
 * levantan en {@code mvn verify}. Además está condicionado a {@code -Dharness=true}. Ver
 * {@code docs/06-operacion-calidad-y-pruebas/08-arnes-medicion-calibracion.md}.
 *
 * <p>Con {@code harness.provider=real} usa la variable de entorno {@code OPENCODE_API_KEY} y gasta
 * cuota real: no correrlo sin una tanda aprobada. Con {@code harness.team=si} mide al equipo completo
 * (A, B y árbitro).
 */
@EnabledIfSystemProperty(named = "harness", matches = "true")
@Tag("harness")
class CalibrationHarnessRunner extends CalibrationHarnessSupport {

  @Test
  void correrTanda() throws Exception {
    runTanda(HarnessSettings.fromSystemProperties());
  }
}
