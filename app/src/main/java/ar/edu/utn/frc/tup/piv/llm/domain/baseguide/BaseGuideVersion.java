package ar.edu.utn.frc.tup.piv.llm.domain.baseguide;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

// Una versión inmutable de la guía base del evaluador de una organización.
// El número 0 es la semilla de plataforma que todavía no tiene copia propia;
// el id es nulo en ese caso. La guía vigente es la de número más alto.
public record BaseGuideVersion(UUID id, UUID organizationId, int number, BaseGuideSource source, String text,
    String contentHash, String reason, UUID author, Integer revertedFrom, boolean floorChanged, Instant createdAt) {
  /** Exige lo que toda versión tiene. */
  public BaseGuideVersion {
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(contentHash, "contentHash");
    if (number < 0) {
      throw new IllegalArgumentException("El número de versión no puede ser negativo");
    }
  }

  /** @return el contexto que ven los evaluadores con esta versión */
  public BaseGuideContext context() {
    return new BaseGuideContext(number, contentHash, text);
  }
}
