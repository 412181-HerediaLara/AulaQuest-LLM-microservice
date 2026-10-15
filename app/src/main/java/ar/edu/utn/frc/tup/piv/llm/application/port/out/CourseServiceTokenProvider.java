package ar.edu.utn.frc.tup.piv.llm.application.port.out;

/**
 * Proveedor de tokens técnicos M2M para llamadas hacia {@code course-service}.
 */
public interface CourseServiceTokenProvider {

  /**
   * Obtiene un token Bearer M2M válido para la audiencia {@code course-service}
   * y el scope {@code course.enrollment.read}. Renueva automáticamente el token
   * cuando expira o está próximo a expirar.
   *
   * @return el token de acceso M2M
   */
  String getAccessToken();
}
