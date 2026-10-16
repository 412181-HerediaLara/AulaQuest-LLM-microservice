package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** "Usar en este curso" (HU 10109): en un solo paso el docente elige una de sus
 * keys (o carga una nueva), el modelo y las funciones del curso que lo usan. Se
 * aplica todo o nada: antes había que guardar la key, registrar el modelo y
 * asignarlo función por función, y si el docente se quedaba a medias el curso
 * seguía con lo global sin que nadie le avisara. */
@Service
public class CourseAiSetupService {
  /** Registro de la compensación del Vault. */
  private static final Logger LOG = LoggerFactory.getLogger(CourseAiSetupService.class);

  /** Alta de la key nueva. */
  private final ProviderCredentialService credentials;

  /** Modelos de las keys del docente. */
  private final ProviderCredentialAdminService keys;

  /** Asignaciones del curso. */
  private final CourseModelAssignmentService assignments;

  /** Para borrar del Vault la key nueva si algo falla después de guardarla. */
  private final ProviderSecretStorePort secrets;

  /** @param credentialsParam alta de keys
   * @param keysParam modelos de las keys del docente
   * @param assignmentsParam asignaciones del curso
   * @param secretsParam almacén de keys */
  public CourseAiSetupService(ProviderCredentialService credentialsParam, ProviderCredentialAdminService keysParam,
      CourseModelAssignmentService assignmentsParam, ProviderSecretStorePort secretsParam) {
    this.credentials = credentialsParam;
    this.keys = keysParam;
    this.assignments = assignmentsParam;
    this.secrets = secretsParam;
  }

  /** Aplica la key, el modelo y las funciones en el curso; si algo falla no
   * queda nada a medias. Gana la última asignación de cada función, y queda
   * registrado quién la hizo y cuándo.
   * @param request curso, docente, key (existente o nueva), modelo y funciones
   * @return la key, el modelo y cómo quedó cada función */
  @Transactional
  public Result apply(Request request) {
    var functions = validate(request);
    Credential created = null;
    try {
      UUID credentialId = request.credentialId();
      if (request.newCredential() != null) {
        var input = request.newCredential();
        created = credentials.create(new ProviderCredentialService.NewCredentialCommand(input.providerKey(),
            input.displayName(), input.configuration(), input.secrets(), null, request.teacher()), request.teacher());
        credentialId = created.id();
      }
      var model = keys.registerMine(request.teacher(), credentialId, request.modelId(), request.kind());
      List<CourseModelAssignmentService.FunctionView> applied = new ArrayList<>();
      for (ModelFunction function : functions) {
        applied.add(assignments.assign(request.course(), function, List.of(model.id()), request.teacher()));
      }
      return new Result(credentialId, model, applied);
    } catch (RuntimeException failure) {
      if (created != null) {
        // La fila se deshace con la transacción; la key del Vault hay que borrarla a mano.
        try {
          secrets.destroy(created.secretHandle());
        } catch (RuntimeException compensation) {
          LOG.warn("No se pudo borrar la key {} tras fallar 'Usar en este curso'", created.id(), compensation);
        }
      }
      throw failure;
    }
  }

  private static List<ModelFunction> validate(Request request) {
    boolean existing = request.credentialId() != null;
    boolean fresh = request.newCredential() != null;
    if (existing == fresh) {
      throw new IllegalArgumentException("Elegí una de tus keys o cargá una nueva, no las dos");
    }
    if (request.modelId() == null || request.modelId().isBlank()) {
      throw new IllegalArgumentException("Elegí un modelo");
    }
    if (request.functions() == null || request.functions().isEmpty()) {
      throw new IllegalArgumentException("Elegí al menos una función");
    }
    return List.copyOf(new LinkedHashSet<>(request.functions()));
  }

  /** @param course curso
   * @param teacher docente que aplica; la key tiene que ser suya
   * @param key una de sus keys o una nueva
   * @param modelId modelo del proveedor
   * @param kind {@code chat} o {@code embedding}; nulo lo infiere del nombre
   * @param functions funciones del curso que pasan a usar el modelo */
  public record Request(UUID course, UUID teacher, KeyChoice key, String modelId, String kind,
      List<ModelFunction> functions) {
    /** @return una de sus keys, o {@code null} si carga una nueva */
    public UUID credentialId() {
      return key == null ? null : key.credentialId();
    }

    /** @return la key nueva, o {@code null} si usa una existente */
    public NewKey newCredential() {
      return key == null ? null : key.newCredential();
    }
  }

  /** Exactamente una de las dos.
   * @param credentialId una de sus keys, o {@code null}
   * @param newCredential la key nueva, o {@code null} */
  public record KeyChoice(UUID credentialId, NewKey newCredential) { }

  /** @param providerKey protocolo instalado
   * @param displayName nombre visible
   * @param configuration configuración pública
   * @param secrets key (solo escritura) */
  public record NewKey(String providerKey, String displayName, java.util.Map<String, String> configuration,
      java.util.Map<String, String> secrets) { }

  /** @param credentialId la key usada
   * @param model el modelo registrado (o el que ya estaba)
   * @param functions cómo quedó cada función */
  public record Result(UUID credentialId, ProviderCredentialAdminService.RegisteredModel model,
      List<CourseModelAssignmentService.FunctionView> functions) { }
}
