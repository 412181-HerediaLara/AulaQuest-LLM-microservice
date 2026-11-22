package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import java.util.Optional;
import java.util.Set;

// Reglas con las que el aplicador valida las skills de un parche: las claves
// del catálogo que ve el docente y el control del texto de una skill en línea.
// Sin reglas (NONE) el aplicador no valida ninguna de las dos cosas, y el
// turno sigue igual que sin catálogo.
/**
 * @param catalogKeys claves del catálogo visible (inmutable), o null si no se
 * pudo leer el catálogo
 * @param inlineCheck control del texto de una skill en línea, o null si no hay
 */
public record CopilotSkillRules(Set<String> catalogKeys, InlineCheck inlineCheck) {

  /** Sin catálogo ni control de texto: no se valida nada. */
  public static final CopilotSkillRules NONE = new CopilotSkillRules(null, null);

  /**
   * Solo el control del texto de una skill en línea; las claves no se validan.
   * @param inlineCheck control del texto
   * @return las reglas
   */
  public static CopilotSkillRules textOnly(InlineCheck inlineCheck) {
    return new CopilotSkillRules(null, inlineCheck);
  }

  /** Control del texto de una skill en línea (el mismo sanitizador y tope de
   * largo que usa el alta de la skill al entregar). */
  @FunctionalInterface
  public interface InlineCheck {

    /**
     * @param name nombre de la skill en línea
     * @param markdown contenido en Markdown
     * @return el motivo corto del rechazo, o vacío si la skill se acepta
     */
    Optional<String> rejection(String name, String markdown);
  }

  /** @return si hay catálogo contra el cual validar las claves */
  public boolean knowsCatalog() {
    return catalogKeys != null;
  }

  /**
   * @param key clave pedida
   * @return si la clave se puede elegir (siempre, si no hay catálogo)
   */
  public boolean allows(String key) {
    return catalogKeys == null || catalogKeys.contains(key);
  }

  /**
   * @param name nombre de la skill en línea
   * @param markdown contenido
   * @return el motivo del rechazo, o vacío si se acepta
   */
  public Optional<String> inlineRejection(String name, String markdown) {
    return inlineCheck == null ? Optional.empty() : inlineCheck.rejection(name, markdown);
  }
}
