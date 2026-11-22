package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookKeyPreferencePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** El alumno elige con qué key le responde el cuaderno del curso. La del curso
 * se acepta siempre; la suya, solo si hoy podría responder con ella. */
@Service
public class NotebookKeyPreferenceService {
  /** Campo del pedido. */
  static final String SOURCE = "source";

  /** Con qué key respondería. */
  private final NotebookKeyResolver resolver;
  /** Lo que eligió cada alumno. */
  private final NotebookKeyPreferencePort preferences;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param resolverParam con qué key respondería
   * @param preferencesParam lo que eligió cada alumno
   * @param organizationsParam organización del pedido */
  public NotebookKeyPreferenceService(NotebookKeyResolver resolverParam, NotebookKeyPreferencePort preferencesParam,
      OrganizationScopeContext organizationsParam) {
    this.resolver = resolverParam;
    this.preferences = preferencesParam;
    this.organizations = organizationsParam;
  }

  /** Guarda la elección; repetirla no cambia nada.
   * @param courseCohortId curso
   * @param student alumno autenticado
   * @param source key elegida
   * @return con qué key responde desde ahora y por qué */
  public NotebookKeyChoice choose(UUID courseCohortId, CallerIdentity student, NotebookKeySource source) {
    var choice = resolver.resolve(courseCohortId, student, source);
    if (source == NotebookKeySource.STUDENT && choice.use() == null) {
      throw CatalogCodes.unprocessable(detailOf(choice.reason()), SOURCE, CatalogCodes.VALIDATION_INVALID_VALUE,
          Map.of("reason", choice.reason()));
    }
    preferences.save(organizations.requireOrganizationId(), courseCohortId, student.delegatedUserId(), source);
    return choice;
  }

  private static String detailOf(String reason) {
    return switch (reason) {
      case NotebookKeyChoice.SWITCH_OFF -> "El curso no permite responder con la key del alumno";
      case NotebookKeyChoice.NO_KEY -> "No tenés una key cargada";
      case NotebookKeyChoice.NO_COURSE_MODEL -> "El curso no tiene un modelo habilitado para el cuaderno";
      case NotebookKeyChoice.PROVIDER_MISMATCH -> "Tu key no es del proveedor del modelo del curso";
      default -> "Tu key está fallando: revisala o probala antes de elegirla";
    };
  }
}
