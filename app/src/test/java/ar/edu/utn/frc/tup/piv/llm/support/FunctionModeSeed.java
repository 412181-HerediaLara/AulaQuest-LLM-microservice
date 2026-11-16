package ar.edu.utn.frc.tup.piv.llm.support;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Fija el modo vigente de una función en la política de disponibilidad (ADR-032), sin pasar por el aviso. */
public final class FunctionModeSeed {
  private FunctionModeSeed() {
  }

  /**
   * @param jdbc acceso a la base de la prueba
   * @param organization organización
   * @param function función
   * @param mode modo que rige en el acto
   */
  public static void set(JdbcTemplate jdbc, UUID organization, ModelFunction function, FunctionMode mode) {
    jdbc.update("insert into llm.function_availability_policy (organization_id, function, mode) values (?,?,?)"
        + " on conflict (organization_id, function) do update set mode = excluded.mode",
        organization, function.name().toLowerCase(Locale.ROOT), mode.name());
  }
}
