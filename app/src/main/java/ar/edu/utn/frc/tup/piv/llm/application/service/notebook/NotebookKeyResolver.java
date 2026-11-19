package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelProviderLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookStudentKeySwitch;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.StudentCall;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyUse;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Con qué key responde el cuaderno a un alumno: con la suya si el curso lo
 * permite, tiene una activa y es del proveedor del modelo que el curso ya usa
 * (nunca amplía los modelos); si no, con la del curso y sus límites. */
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

  /** @param keySwitchParam interruptor del docente
   * @param assignmentsParam modelo del cuaderno en el curso
   * @param providersParam proveedor de ese modelo
   * @param keysParam keys del alumno
   * @param organizationsParam organización del pedido */
  public NotebookKeyResolver(NotebookStudentKeySwitch keySwitchParam, FunctionModelAssignmentPort assignmentsParam,
      ModelProviderLookupPort providersParam, StudentAssistantKeyPort keysParam,
      OrganizationScopeContext organizationsParam) {
    this.keySwitch = keySwitchParam;
    this.assignments = assignmentsParam;
    this.providers = providersParam;
    this.keys = keysParam;
    this.organizations = organizationsParam;
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @return con qué key responde y por qué */
  public NotebookKeyChoice resolve(UUID courseCohortId, CallerIdentity student) {
    if (!keySwitch.allows(courseCohortId)) {
      return NotebookKeyChoice.course(NotebookKeyChoice.SWITCH_OFF, List.of(), false);
    }
    List<StoredKey> active = keys.list(organizations.requireOrganizationId(), student.delegatedUserId()).stream()
        .filter(key -> StudentAssistantKeyPort.ACTIVE.equals(key.status())).toList();
    var model = assignments.findConfiguration(ModelFunction.AGENT, courseCohortId)
        .filter(FunctionModelConfiguration::enabled).map(FunctionModelConfiguration::modelDeploymentId);
    var provider = model.flatMap(providers::providerOf);
    List<String> courseProviders = provider.map(List::of).orElse(List.of());
    if (active.isEmpty()) {
      return NotebookKeyChoice.course(NotebookKeyChoice.NO_KEY, courseProviders, false);
    }
    if (provider.isEmpty()) {
      return NotebookKeyChoice.course(NotebookKeyChoice.NO_COURSE_MODEL, courseProviders, true);
    }
    return active.stream().filter(key -> key.provider().equals(provider.get())).findFirst()
        .map(key -> NotebookKeyChoice.student(new StudentKeyUse(new StudentCall(key.credentialId(), model.get()),
            key.provider()), courseProviders))
        .orElseGet(() -> NotebookKeyChoice.course(NotebookKeyChoice.PROVIDER_MISMATCH, courseProviders, true));
  }
}
