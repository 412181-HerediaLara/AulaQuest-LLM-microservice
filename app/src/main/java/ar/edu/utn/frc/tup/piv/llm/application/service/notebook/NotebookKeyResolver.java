package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelProviderLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookKeyPreferencePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookStudentKeySwitch;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.StudentCall;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyFailures;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyUse;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Con qué key responde el cuaderno a un alumno: si el curso lo permite, la que
 * él elige. Su key responde con el modelo del curso si es de ese proveedor, o con
 * un modelo que el curso fijó para la ayuda de código si es de otro (nunca fuera
 * de esos). Si eligió la suya del proveedor del curso y está fallando, no responde
 * con ninguna: nunca cae sola a la del curso. Sin key aplicable, la del curso y
 * sus límites. */
@Service
public class NotebookKeyResolver {
  /** Interruptor del docente, que hace otra persona. */
  private final NotebookStudentKeySwitch keySwitch;
  /** Modelo del cuaderno en el curso. */
  private final FunctionModelAssignmentPort assignments;
  /** Proveedor de ese modelo. */
  private final ModelProviderLookupPort providers;
  /** Keys del alumno. */
  private final StudentAssistantKeyPort keys;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;
  /** Lo que eligió el alumno. */
  private final NotebookKeyPreferencePort preferences;
  /** Modelos fijados por el curso para la key del alumno; sin él, los de hoy. */
  private NotebookPinnedKeys pinned;

  /** @param keySwitchParam interruptor del docente
   * @param assignmentsParam modelo del cuaderno en el curso
   * @param providersParam proveedor de ese modelo
   * @param keysParam keys del alumno
   * @param organizationsParam organización del pedido
   * @param preferencesParam lo que eligió el alumno */
  public NotebookKeyResolver(NotebookStudentKeySwitch keySwitchParam, FunctionModelAssignmentPort assignmentsParam,
      ModelProviderLookupPort providersParam, StudentAssistantKeyPort keysParam,
      OrganizationScopeContext organizationsParam, NotebookKeyPreferencePort preferencesParam) {
    this.keySwitch = keySwitchParam;
    this.assignments = assignmentsParam;
    this.providers = providersParam;
    this.keys = keysParam;
    this.organizations = organizationsParam;
    this.preferences = preferencesParam;
  }

  /** Deja responder con la key del alumno de otro proveedor, con los modelos
   * que el curso fijó para ella; sin él, solo la del proveedor del curso.
   * @param pinnedParam modelos fijados por el curso para la key del alumno */
  @Autowired(required = false)
  public void usePinnedKeys(NotebookPinnedKeys pinnedParam) {
    this.pinned = pinnedParam;
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @return con qué key responde, según lo que eligió, y por qué */
  public NotebookKeyChoice resolve(UUID courseCohortId, CallerIdentity student) {
    return resolve(courseCohortId, student, null);
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @param wanted elección a evaluar, o {@code null} para la guardada
   * @return con qué key respondería y por qué */
  public NotebookKeyChoice resolve(UUID courseCohortId, CallerIdentity student, NotebookKeySource wanted) {
    UUID organizationId = organizations.requireOrganizationId();
    List<StoredKey> loaded = keys.list(organizationId, student.delegatedUserId());
    if (!keySwitch.allows(courseCohortId)) {
      // has_key dice igual si tiene una cargada, aunque el curso no la deje usar.
      return NotebookKeyChoice.course(NotebookKeyChoice.SWITCH_OFF, List.of(), !loaded.isEmpty());
    }
    var model = assignments.findConfiguration(ModelFunction.AGENT, courseCohortId)
        .filter(FunctionModelConfiguration::enabled).map(FunctionModelConfiguration::modelDeploymentId);
    var provider = model.flatMap(providers::providerOf);
    List<String> courseProviders = provider.map(List::of).orElse(List.of());
    if (loaded.isEmpty()) {
      return NotebookKeyChoice.course(NotebookKeyChoice.NO_KEY, courseProviders, false);
    }
    NotebookKeySource choice = wanted != null ? wanted
        : preferences.find(organizationId, courseCohortId, student.delegatedUserId()).orElse(NotebookKeySource.STUDENT);
    UUID studentId = student.delegatedUserId();
    // Sin modelo del curso queda como antes: el cuaderno no tiene con qué responder.
    Optional<StudentKeyUse> preferred = choice == NotebookKeySource.COURSE || provider.isEmpty() ? Optional.empty()
        : pinnedUse(courseCohortId, studentId, loaded, true);
    if (preferred.isPresent()) {
      return NotebookKeyChoice.student(preferred.get(), courseProviders);
    }
    var own = provider.flatMap(name -> loaded.stream().filter(key -> key.provider().equals(name)).findFirst());
    if (own.isEmpty()) {
      return provider.isEmpty()
          ? new NotebookKeyChoice(null, NotebookKeyChoice.NO_COURSE_MODEL, courseProviders, true, choice, null)
          : mismatch(pinnedUse(courseCohortId, studentId, loaded, false), courseProviders, choice);
    }
    StoredKey key = own.get();
    String failure = StudentAssistantKeyPort.ACTIVE.equals(key.status()) ? null
        : StudentKeyFailures.reasonOfStored(key.lastFailureReason());
    if (choice == NotebookKeySource.COURSE || failure != null) {
      String reason = choice == NotebookKeySource.COURSE ? NotebookKeyChoice.CHOSEN_COURSE
          : NotebookKeyChoice.KEY_FAILING;
      return new NotebookKeyChoice(null, reason, courseProviders, true, choice, failure);
    }
    return NotebookKeyChoice.student(new StudentKeyUse(new StudentCall(key.credentialId(), model.get()),
        key.provider()), courseProviders);
  }

  // Sin modelos fijados por el curso (o sin el servicio) no hay key de otro proveedor.
  private Optional<StudentKeyUse> pinnedUse(UUID courseCohortId, UUID studentId, List<StoredKey> loaded,
      boolean saved) {
    return pinned == null ? Optional.empty() : pinned.pick(courseCohortId, studentId, loaded, saved);
  }

  // Key de otro proveedor que el modelo del curso: responde con un modelo fijado si hay.
  private static NotebookKeyChoice mismatch(Optional<StudentKeyUse> fixed, List<String> courseProviders,
      NotebookKeySource choice) {
    if (fixed.isEmpty()) {
      return new NotebookKeyChoice(null, NotebookKeyChoice.PROVIDER_MISMATCH, courseProviders, true, choice, null);
    }
    return choice == NotebookKeySource.COURSE
        ? new NotebookKeyChoice(null, NotebookKeyChoice.CHOSEN_COURSE, courseProviders, true, choice, null)
        : NotebookKeyChoice.student(fixed.get(), courseProviders);
  }
}
