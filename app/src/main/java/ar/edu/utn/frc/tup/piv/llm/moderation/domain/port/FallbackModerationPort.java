package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.FallbackVerdict;

/** Respaldo sin IA (spec 20): solo se consulta cuando ningún proveedor
 * respondió. Puede bloquear o priorizar; nunca aprueba. */
public interface FallbackModerationPort {

  /** Respaldo apagado: nunca coincide y nunca avisa. */
  FallbackModerationPort NONE = new FallbackModerationPort() {
    @Override
    public FallbackVerdict evaluate(String candidate) {
      return FallbackVerdict.NONE;
    }

    @Override
    public boolean alertsSelfHarm() {
      return false;
    }
  };

  /** @param candidate texto crudo del candidato
   * @return la regla que coincidió, o NONE */
  FallbackVerdict evaluate(String candidate);

  /** @return true si la posible autolesión se informa con categoría
   *     SELF_HARM (requiere el contrato firmado, spec §7) */
  boolean alertsSelfHarm();
}
