package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import java.text.Normalizer;
import java.util.Collection;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Clave con que se compara el nombre de una rúbrica o golden set.
 * Ignora mayúsculas, acentos y espacios repetidos, igual que el front.
 */
public final class NameKey {

  /** Marcas diacríticas que deja la descomposición NFD. */
  private static final Pattern MARKS = Pattern.compile("\\p{M}+");

  /** Cualquier corrida de espacios, incluidos los no separables. */
  private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}\\uFEFF]+");

  private NameKey() {
  }

  /**
   * Calcula la clave de comparación de un nombre.
   * @param name nombre tal como lo escribió la persona
   * @return la clave; vacía si el nombre es nulo
   */
  public static String of(String name) {
    if (name == null) {
      return "";
    }
    String lower = name.toLowerCase(Locale.ROOT);
    String plain = MARKS.matcher(Normalizer.normalize(lower, Normalizer.Form.NFD)).replaceAll("");
    return SPACES.matcher(plain).replaceAll(" ").strip();
  }

  /**
   * Indica si dos nombres son el mismo para el catálogo.
   * @param first un nombre
   * @param second el otro nombre
   * @return si sus claves coinciden
   */
  public static boolean same(String first, String second) {
    return of(first).equals(of(second));
  }

  /**
   * Indica si algún nombre de la colección es el mismo que el dado.
   * @param names nombres existentes
   * @param name nombre a comprobar
   * @return si alguno coincide
   */
  public static boolean anyMatches(Collection<String> names, String name) {
    String key = of(name);
    return names.stream().anyMatch(existing -> of(existing).equals(key));
  }
}
