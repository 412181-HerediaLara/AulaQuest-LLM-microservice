package ar.edu.utn.frc.tup.piv.llm.configuration;

/** Contrato de headers del Gateway, copiado tal cual. Un micro destino no
 * inventa estos nombres: los recibe. (Sin lista agregada: el micro nunca borra
 * headers —eso lo hace el gateway—, así que no hay constante colectiva que
 * mantener.). */
public final class IdentityHeaders {

  /** Indica si la identidad inyectada es de un usuario ({@code "user"}) o de un
   * servicio ({@code "service"}). */
  public static final String PRINCIPAL_TYPE = "X-Principal-Type";
  /** ID del usuario autenticado, cuando {@link #PRINCIPAL_TYPE} es {@code
   * "user"}. */
  public static final String USER_ID = "X-User-Id";
  /** Organization selected in the signed user identity and injected by the Gateway. */
  public static final String ORGANIZATION_ID = "X-Organization-Id";
  /** Roles del usuario autenticado, separados por coma. */
  public static final String USER_ROLES = "X-User-Roles";
  /** ID del servicio llamante, cuando {@link #PRINCIPAL_TYPE} es {@code
   * "service"}. */
  public static final String SERVICE_ID = "X-Service-Id";
  /** Scopes del servicio llamante, separados por coma. */
  public static final String SERVICE_SCOPES = "X-Service-Scopes";
  /** Identificador de correlación de la request, propagado en trazas y logs. */
  public static final String REQUEST_ID = "X-Request-Id";
  /** Usuario delegado en llamadas M2M (docente/alumno en cuyo nombre actúa el
   * servicio confiable). */
  public static final String DELEGATED_USER = "X-Delegated-User";
  /** Cabecera W3C Trace Context, propagada en trazas y logs. */
  public static final String TRACEPARENT = "traceparent";
  /** Cursos asignados al docente autenticado, separados por coma/espacio. */
  public static final String TEACHER_COURSE_IDS = "X-Teacher-Course-Ids";

  private IdentityHeaders() { }
}
