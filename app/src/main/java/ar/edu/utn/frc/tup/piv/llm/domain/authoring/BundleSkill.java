package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Una skill del evaluador dentro de un bundle v2: o una referencia al catálogo
 * o una skill escrita en línea. */
public sealed interface BundleSkill permits BundleSkill.CatalogRef, BundleSkill.Inline {

  /** Referencia a una skill del catálogo. Que la clave exista lo revisa el
   * catálogo, no el bundle.
   * @param key clave de la skill en el catálogo */
  record CatalogRef(String key) implements BundleSkill { }

  /** Skill escrita dentro del bundle.
   * @param name nombre de la skill
   * @param markdown contenido de la skill en markdown */
  record Inline(String name, String markdown) implements BundleSkill { }
}
