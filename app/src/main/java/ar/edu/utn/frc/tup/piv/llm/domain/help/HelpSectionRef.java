package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.Objects;

// Ubicación de un fragmento dentro del manual: grupo (área o microservicio),
// funcionalidad (clave "12.2", única dentro de cada manual) y apartado.
public record HelpSectionRef(
    int groupNumber,
    String groupTitle,
    String featureNumber,
    String featureTitle,
    HelpBlockType blockType) {

  /** Valida que la ubicación esté completa. */
  public HelpSectionRef {
    Objects.requireNonNull(groupTitle, "groupTitle es obligatorio");
    Objects.requireNonNull(featureNumber, "featureNumber es obligatorio");
    Objects.requireNonNull(featureTitle, "featureTitle es obligatorio");
    Objects.requireNonNull(blockType, "blockType es obligatorio");
  }
}
