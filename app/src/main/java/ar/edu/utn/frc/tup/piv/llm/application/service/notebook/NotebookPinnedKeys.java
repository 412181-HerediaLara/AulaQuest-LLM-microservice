package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.AvailableModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionPin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookModelPreferencePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.ModelRetention;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.StudentCall;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyUse;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Modelos que el curso fijó para la ayuda de código, vistos desde el cuaderno:
 * los mismos filtros del agente (proveedor admitido, modelo habilitado por el
 * ADMIN, retención aceptada), solo lectura. Con ellos el alumno responde con su
 * key aunque sea de otro proveedor que el modelo del curso. */
@Service
public class NotebookPinnedKeys {
  /** Política del curso y sus modelos fijados. */
  private final CourseStudentKeyPolicyPort policies;
  /** Proveedores admitidos. */
  private final StudentKeyCatalog catalog;
  /** Habilitación y retención de los modelos. */
  private final StudentAssistantKeyPort keys;
  /** Modelo que eligió el alumno. */
  private final NotebookModelPreferencePort preferences;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param policiesParam política del curso y sus modelos fijados
   * @param catalogParam proveedores admitidos
   * @param keysParam habilitación y retención de los modelos
   * @param preferencesParam modelo que eligió el alumno
   * @param organizationsParam organización del pedido */
  public NotebookPinnedKeys(CourseStudentKeyPolicyPort policiesParam, StudentKeyCatalog catalogParam,
      StudentAssistantKeyPort keysParam, NotebookModelPreferencePort preferencesParam,
      OrganizationScopeContext organizationsParam) {
    this.policies = policiesParam;
    this.catalog = catalogParam;
    this.keys = keysParam;
    this.preferences = preferencesParam;
    this.organizations = organizationsParam;
  }

  /** Un modelo fijado y usable.
   * @param provider nombre público del proveedor
   * @param providerLabel nombre del proveedor para mostrar
   * @param deploymentId despliegue del sistema
   * @param modelId modelo del proveedor
   * @param displayName nombre del modelo para mostrar */
  public record Option(String provider, String providerLabel, UUID deploymentId, String modelId,
      String displayName) { }

  /** @param course curso
   * @return los modelos fijados usables, en el orden del curso */
  public List<Option> usable(UUID course) {
    UUID organization = organizations.requireOrganizationId();
    Set<String> operative = Set.copyOf(catalog.admittedIds(organization, List.of(course)));
    List<FunctionPin> pins = policies.find(organization, course).map(policy -> policy.pins().stream()
        .filter(pin -> CourseStudentKeyPolicyPort.CODE_AGENT.equals(pin.function()))
        .filter(pin -> operative.contains(pin.provider())).toList()).orElse(List.of());
    if (pins.isEmpty()) {
      return List.of();
    }
    List<UUID> ids = pins.stream().map(FunctionPin::deploymentId).toList();
    Set<UUID> enabled = keys.enabledDeployments(organization, CourseStudentKeyPolicyPort.CODE_AGENT, ids);
    Map<UUID, ModelRetention> retention = keys.retentionOf(organization, ids);
    Map<UUID, AvailableModel> labels = policies.availableModels(organization, course, List.copyOf(operative))
        .stream().collect(Collectors.toMap(AvailableModel::deploymentId, Function.identity(), (a, b) -> a));
    return pins.stream().filter(pin -> enabled.contains(pin.deploymentId()))
        .filter(pin -> Optional.ofNullable(retention.get(pin.deploymentId()))
            .map(ModelRetention::assistedAllowed).orElse(false))
        .map(pin -> optionOf(pin, labels.get(pin.deploymentId()))).toList();
  }

  /** @param course curso
   * @param student alumno
   * @return los usables con los que puede responder alguna key activa suya */
  public List<Option> forStudent(UUID course, UUID student) {
    return forKeys(course, keys.list(organizations.requireOrganizationId(), student));
  }

  /** @param course curso
   * @param stored keys del alumno
   * @return los usables cuyo proveedor coincide con alguna key activa */
  public List<Option> forKeys(UUID course, List<StoredKey> stored) {
    return matching(usable(course), stored);
  }

  /** Con la preferencia, solo el modelo que eligió el alumno si sigue usable;
   * sin ella, el primer modelo fijado de la primera key activa que tenga uno.
   * @param course curso
   * @param student alumno
   * @param stored keys del alumno, de la principal al respaldo
   * @param useSavedPreference si se busca el modelo que eligió el alumno
   * @return la key y el modelo con que responde el cuaderno, si hay uno */
  public Optional<StudentKeyUse> pick(UUID course, UUID student, List<StoredKey> stored,
      boolean useSavedPreference) {
    Optional<UUID> saved = useSavedPreference ? preference(course, student) : Optional.empty();
    if (useSavedPreference && saved.isEmpty()) {
      return Optional.empty();
    }
    List<Option> options = matching(usable(course), stored);
    if (useSavedPreference) {
      return options.stream().filter(option -> option.deploymentId().equals(saved.get())).findFirst()
          .flatMap(option -> useOf(option, stored));
    }
    return stored.stream().filter(NotebookPinnedKeys::active)
        .flatMap(key -> options.stream().filter(option -> option.provider().equals(key.provider()))
            .findFirst().flatMap(option -> useOf(option, List.of(key))).stream()).findFirst();
  }

  /** @param course curso
   * @param student alumno
   * @return el modelo que eligió, si lo hizo */
  public Optional<UUID> preference(UUID course, UUID student) {
    return preferences.find(organizations.requireOrganizationId(), course, student);
  }

  /** @param course curso
   * @param student alumno
   * @param deploymentId modelo elegido */
  public void choose(UUID course, UUID student, UUID deploymentId) {
    preferences.save(organizations.requireOrganizationId(), course, student, deploymentId);
  }

  /** @param course curso
   * @param student alumno */
  public void clear(UUID course, UUID student) {
    preferences.delete(organizations.requireOrganizationId(), course, student);
  }

  private static List<Option> matching(List<Option> usable, List<StoredKey> stored) {
    Set<String> providers = stored.stream().filter(NotebookPinnedKeys::active).map(StoredKey::provider)
        .collect(Collectors.toSet());
    return usable.stream().filter(option -> providers.contains(option.provider())).toList();
  }

  private static Optional<StudentKeyUse> useOf(Option option, List<StoredKey> stored) {
    return stored.stream().filter(NotebookPinnedKeys::active)
        .filter(key -> key.provider().equals(option.provider())).findFirst()
        .map(key -> new StudentKeyUse(new StudentCall(key.credentialId(), option.deploymentId()), key.provider()));
  }

  private static boolean active(StoredKey key) {
    return StudentAssistantKeyPort.ACTIVE.equals(key.status());
  }

  private static Option optionOf(FunctionPin pin, AvailableModel label) {
    if (label == null) {
      return new Option(pin.provider(), pin.provider(), pin.deploymentId(), pin.modelId(), pin.modelId());
    }
    return new Option(pin.provider(), label.providerLabel(), pin.deploymentId(), pin.modelId(),
        label.displayName());
  }
}
