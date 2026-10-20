package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;

/** Foto de solo lectura del ruteo de la moderación del chat (EP-08), para la
 * tarjeta del Back Office: qué proveedores hay, en qué orden, con qué modelo y
 * cómo está su breaker. Los modelos no se asignan desde la UI: salen de la
 * configuración del servicio.
 * @param mode PRIORITY o ROUND_ROBIN
 * @param providers proveedores en el orden del ruteo */
public record ModerationRoutingStatus(ModerationRoutingMode mode, List<Provider> providers) {

  /** Copia la lista para que la foto no cambie después. */
  public ModerationRoutingStatus {
    providers = List.copyOf(providers);
  }

  /** @param provider id del proveedor (llama-guard, omni-moderation)
   * @param model modelo con el que responde, o null si no está registrado
   * @param position lugar en el orden (1 es el primero), o null si no figura
   * @param state cómo está en el ruteo */
  public record Provider(String provider, String model, Integer position, State state) { }

  /** @param deciding si responde en operación normal (PRIORITY: el primero)
   * @param registered si el clasificador arrancó (sin key no se registra)
   * @param breaker CLOSED, HALF_OPEN u OPEN
   * @param timeoutMs timeout propio en ms, o null si usa el general */
  public record State(boolean deciding, boolean registered, String breaker, Long timeoutMs) { }
}
