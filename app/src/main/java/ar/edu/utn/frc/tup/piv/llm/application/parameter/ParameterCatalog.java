package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.Range;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.Readiness;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.Type;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.ValueType;
import java.util.List;
import java.util.Optional;

/** Única fuente de los parámetros que Tema 07 declara a Backoffice.
 * Cada default coincide con el del código ({@code application.yml}).
 * Si cambia la lista hay que subir {@link #CATALOG_VERSION}; lo vigila
 * {@code ParameterCatalogTest}. */
public final class ParameterCatalog {

  /** Entero creciente: sube cada vez que cambia la lista declarada. */
  public static final int CATALOG_VERSION = 1;
  /** Tope de mensajes por desafío (llm.tutor.max-messages-per-challenge). */
  public static final String CHAT_MAX_MESSAGES_PER_EXERCISE =
      "t07.chat.max_messages_per_exercise";
  /** Consultas diarias por alumno (llm.tutor.daily-quota). */
  public static final String CHAT_DAILY_QUERIES_PER_STUDENT =
      "t07.chat.daily_queries_per_student";

  // ponytail: PLANNED mientras nadie lea la caché; pasan a READY al leerla.
  /** Snapshot completo que se declara. */
  private static final List<DeclaredParameter> DECLARED = List.of(
      new DeclaredParameter(CHAT_MAX_MESSAGES_PER_EXERCISE, Type.SYSTEM,
          ValueType.INTEGER, 15, new Range(0L, 1000L), Readiness.PLANNED),
      new DeclaredParameter(CHAT_DAILY_QUERIES_PER_STUDENT, Type.SYSTEM,
          ValueType.INTEGER, 60, new Range(1L, 10000L), Readiness.PLANNED));

  private ParameterCatalog() { }

  /** @return el snapshot completo de parámetros declarados */
  public static List<DeclaredParameter> parameters() {
    return DECLARED;
  }

  /** @param key clave recibida
   * @return el parámetro declarado con esa clave, si existe */
  public static Optional<DeclaredParameter> find(String key) {
    return DECLARED.stream().filter(item -> item.key().equals(key)).findFirst();
  }
}
