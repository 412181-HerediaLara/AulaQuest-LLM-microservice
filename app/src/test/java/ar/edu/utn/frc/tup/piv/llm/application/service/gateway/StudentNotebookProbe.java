package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyNotAllowedException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Pregunta a una compuerta real si, en este hilo, la key de un alumno saldría
 * con el agente de su cuaderno. Sirve a los tests de quien abre el cuaderno. */
public final class StudentNotebookProbe {
  private StudentNotebookProbe() {
  }

  /** @param course curso del cuaderno
   * @param student dueño de la key
   * @return si la compuerta deja salir la key con el agente */
  public static boolean admitsTheKey(UUID course, UUID student) {
    UUID credential = UUID.randomUUID();
    UUID organization = UUID.randomUUID();
    ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
    when(credentials.get(credential)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(credential, "fake", "Asistente", organization, "STUDENT"),
        new CredentialSecrets(null, null, "****", "tpi/g03/llm-providers/students/x", 1),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.EPOCH, null, null, student))));
    StudentAssistantKeyPort studentKeys = mock(StudentAssistantKeyPort.class);
    when(studentKeys.ownsCredential(organization, student, credential)).thenReturn(true);
    OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
    when(organizations.organizationId()).thenReturn(Optional.of(organization));
    var gate = new GatewayTargetRevision(credentials, Optional.of(mock(PersonalKeyRouting.class)));
    gate.setStudentKeys(studentKeys, organizations);
    var spec = new GatewayExecutor.Spec<>(new GatewayExecutor.Target(ModelFunction.AGENT, "fake", "m", credential, null),
        new GatewayExecutor.Execution<>(1, Duration.ofSeconds(1),
            new GatewayExecutor.Callbacks<>(() -> "ok", text -> new int[] {1, 1}, text -> { })),
        new GatewayExecutor.FailurePolicy("timeout", "falló", ModelTimeoutException::new, false),
        new AiCallAttribution(AiCallDomain.AGENT, course, student));
    try {
      gate.resolve(spec);
      return true;
    } catch (PersonalKeyNotAllowedException rejected) {
      return false;
    }
  }
}
