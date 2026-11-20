package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.FundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.KeyFundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact.Action;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact.Changes;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

// El cambio en la base, su fila de auditoría y su evento van en una sola
// transacción. Las llamadas al Vault quedan afuera, porque una transacción de
// base no vuelve atómico el cambio remoto del secreto, y en un orden que no
// rompe nada si la transacción falla: la key se guarda antes (la versión
// anterior sigue vigente) y se borra recién después de confirmada la baja.
/** Rastro de las operaciones administrativas sobre credenciales de proveedor
 * (issue 511): audita el hecho confirmado y, si corresponde, lo publica para
 * el historial de Backoffice. Una operación rechazada no llega hasta acá. */
@Component
public class ProviderAdminAuditTrail {
  /** Transacción del cambio, su auditoría y su evento. */
  private final TransactionOperations transactions;
  /** Bitácora de auditoría. */
  private final ProviderAdminAuditPort audit;
  /** Publicación hacia Backoffice; apagada no hace nada. */
  private final ProviderAdminEventPort events;
  /** Credenciales, para describir la key de un movimiento de saldo. */
  private final ProviderCredentialPort credentials;
  /** Reloj del hecho. */
  private final Clock clock;

  /** @param transactionsParam transacción del cambio
   * @param auditParam bitácora de auditoría
   * @param eventsParam publicación hacia Backoffice
   * @param credentialsParam credenciales
   * @param clockParam reloj del hecho */
  public ProviderAdminAuditTrail(TransactionOperations transactionsParam, ProviderAdminAuditPort auditParam,
      ProviderAdminEventPort eventsParam, ProviderCredentialPort credentialsParam, Clock clockParam) {
    this.transactions = transactionsParam;
    this.audit = auditParam;
    this.events = eventsParam;
    this.credentials = credentialsParam;
    this.clock = clockParam;
  }

  /** @param insert alta de la fila, con el secreto ya guardado
   * @param actor quien la crea
   * @return la credencial creada */
  public Credential created(Supplier<Credential> insert, CallerIdentity actor) {
    return transactions.execute(status -> {
      Credential saved = insert.get();
      register(Action.CREATED, saved, saved.displayName(), actor, null);
      return saved;
    });
  }

  /** @param before credencial antes de editarla
   * @param changes diferencias efectivas; nunca vacías
   * @param actor quien la edita
   * @param update escritura de la edición */
  public void updated(Credential before, Changes changes, CallerIdentity actor, Runnable update) {
    String name = changes.nameAfter() == null ? before.displayName() : changes.nameAfter();
    transactions.executeWithoutResult(status -> {
      update.run();
      register(Action.UPDATED, before, name, actor, changes);
    });
  }

  /** @param current credencial cuya clave se rota
   * @param actor quien la rota
   * @param update escritura de la rotación, con la clave nueva ya guardada */
  public void rotated(Credential current, CallerIdentity actor, Runnable update) {
    transactions.executeWithoutResult(status -> {
      update.run();
      register(Action.SECRET_ROTATED, current, current.displayName(), actor, null);
    });
  }

  /** @param current credencial que se deshabilita
   * @param actor quien la quita
   * @param disable escritura de la deshabilitación; el secreto se borra después */
  public void disabled(Credential current, CallerIdentity actor, Runnable disable) {
    transactions.executeWithoutResult(status -> {
      disable.run();
      register(Action.DISABLED, current, current.displayName(), actor, null);
    });
  }

  // La fila de auditoría del saldo ya la escribe FundsBookkeeping en esta misma
  // transacción: acá solo se publica, con el id del movimiento como identidad.
  /** @param movement movimiento de saldo ya guardado
   * @param credentialId key del movimiento
   * @param actor quien carga
   * @param fundedAfter saldo cargado después del movimiento, o {@code null} */
  public void fundsMoved(KeyFundsMovement movement, UUID credentialId, CallerIdentity actor, BigDecimal fundedAfter) {
    credentials.get(credentialId).ifPresent(credential -> {
      ProviderFundsEntry entry = movement.entry();
      Action action = movement.movement() == FundsMovement.SET ? Action.FUNDS_SET : Action.FUNDS_TOPPED_UP;
      publish(new ProviderAdminFact(entry.id(), action, subject(credential, credential.displayName()), actor,
          entry.createdAt(), null,
          new ProviderAdminFact.Funds(movement.movement().name(), entry.amountUsd(), entry.reason(), fundedAfter)));
    });
  }

  private void register(Action action, Credential credential, String name, CallerIdentity actor, Changes changes) {
    var fact = new ProviderAdminFact(UUID.randomUUID(), action, subject(credential, name), actor, clock.instant(),
        changes, null);
    audit.append(fact);
    publish(fact);
  }

  private void publish(ProviderAdminFact fact) {
    if (fact.publishable()) {
      events.publish(fact);
    }
  }

  private static ProviderAdminFact.Subject subject(Credential credential, String name) {
    return new ProviderAdminFact.Subject(credential.id(), name, credential.providerKey(), credential.scopeName(),
        credential.courseCohortId(), credential.organizationId());
  }
}
