package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.StoredCredential;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.function.Supplier;
import org.mockito.stubbing.Answer;
import org.springframework.transaction.support.TransactionOperations;

/** Rastros de auditoría para tests unitarios: corren la escritura en el mismo hilo, sin transacción real. */
public final class ProviderAdminAuditTrails {
  /** Momento fijo de los hechos que registran estos rastros. */
  public static final Instant NOW = Instant.parse("2026-11-20T15:00:00Z");

  private ProviderAdminAuditTrails() {
  }

  /** Para tests que no miran la auditoría: solo deja pasar la escritura.
   * @return un rastro que ejecuta la escritura y no registra nada */
  public static ProviderAdminAuditTrail silent() {
    ProviderAdminAuditTrail trail = mock(ProviderAdminAuditTrail.class);
    when(trail.created(any(), any())).thenAnswer(call -> call.<Supplier<Credential>>getArgument(0).get());
    Answer<Void> write = call -> {
      call.<Runnable>getArgument(call.getArguments().length - 1).run();
      return null;
    };
    doAnswer(write).when(trail).updated(any(), any(), any(), any());
    doAnswer(write).when(trail).rotated(any(), any(), any());
    doAnswer(write).when(trail).disabled(any(), any(), any());
    return trail;
  }

  /** @return un rastro real que ejecuta la escritura y entrega el hecho a los puertos dados */
  public static ProviderAdminAuditTrail recording(
      ProviderAdminAuditPort audit, ProviderAdminEventPort events, ProviderCredentialPort credentials) {
    return new ProviderAdminAuditTrail(
        TransactionOperations.withoutTransaction(), audit, events, credentials, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  /** @return la identidad de un administrador que llega por el Gateway */
  public static CallerIdentity admin(UUID userId) {
    return new CallerIdentity("api-gateway", userId, "req-511", null, true);
  }

  /** @return la credencial como la devuelve el repositorio tras el alta, en la organización dada */
  public static Credential saved(StoredCredential input, UUID organizationId) {
    CredentialIdentity identity = input.identity();
    return new Credential(
        new CredentialIdentity(identity.id(), identity.providerKey(), identity.displayName(), organizationId),
        new CredentialSecrets(null, null, input.mask(), "tpi/g03/llm-providers/x", 1),
        new CredentialStatus(input.configuration(), "ACTIVE", NOW, input.courseCohortId(), null, input.ownerUserId()));
  }
}
