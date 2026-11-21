package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Issue 511: cada operación confirmada deja su fila de auditoría y, si la key es de la organización
 * o de un curso, su evento; todo después de la escritura y dentro de la misma transacción. */
class ProviderAdminAuditTrailTest {
  private static final UUID ID = UUID.randomUUID();
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final CallerIdentity WHO = ProviderAdminAuditTrails.admin(UUID.randomUUID());

  private final ProviderAdminAuditPort audit = mock(ProviderAdminAuditPort.class);
  private final ProviderAdminEventPort events = mock(ProviderAdminEventPort.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final Runnable write = mock(Runnable.class);
  private final ProviderAdminAuditTrail trail = ProviderAdminAuditTrails.recording(audit, events, credentials);

  private static Credential credential(UUID course, UUID owner, UUID organization) {
    return new Credential(
        new CredentialIdentity(ID, "anthropic", "Claude", organization),
        new CredentialSecrets(null, null, "sk-a••••7Qx2", "tpi/g03/llm-providers/global/" + ID, 3),
        new CredentialStatus(Map.of("baseUrl", "https://user:secreto@a.example"), "ACTIVE",
            Instant.parse("2026-09-03T10:00:00Z"), course, null, owner));
  }

  private ProviderAdminFact audited() {
    var fact = ArgumentCaptor.forClass(ProviderAdminFact.class);
    verify(audit).append(fact.capture());
    return fact.getValue();
  }

  @Test
  void aCreationIsAuditedAndPublishedAfterTheRowIsWritten() {
    Credential saved = credential(null, null, ORGANIZATION);

    assertThat(trail.created(() -> saved, WHO)).isSameAs(saved);

    ProviderAdminFact fact = audited();
    verify(events).publish(fact);
    assertThat(fact.action()).isEqualTo(Action.CREATED);
    assertThat(fact.actor()).isEqualTo(WHO);
    assertThat(fact.occurredAt()).isEqualTo(ProviderAdminAuditTrails.NOW);
    assertThat(fact.credential())
        .isEqualTo(new ProviderAdminFact.Subject(ID, "Claude", "anthropic", "GLOBAL", null, ORGANIZATION));
    assertThat(fact.changes()).isNull();
    assertThat(fact.funds()).isNull();
  }

  @Test
  void anEditCarriesItsChangesAndTheNameTheCredentialEndsUpWith() {
    Credential before = credential(COURSE, null, ORGANIZATION);
    var renamed = new Changes("Claude", "Claude tutor", List.of("baseUrl"));

    trail.updated(before, renamed, WHO, write);

    var order = inOrder(write, audit, events);
    order.verify(write).run();
    ProviderAdminFact fact = audited();
    order.verify(events).publish(fact);
    assertThat(fact.action()).isEqualTo(Action.UPDATED);
    assertThat(fact.changes()).isEqualTo(renamed);
    assertThat(fact.credential())
        .isEqualTo(new ProviderAdminFact.Subject(ID, "Claude tutor", "anthropic", "COURSE", COURSE, ORGANIZATION));
  }

  @Test
  void anEditOfTheConfigurationAloneKeepsTheCurrentName() {
    trail.updated(credential(null, null, ORGANIZATION), new Changes(null, null, List.of("baseUrl")), WHO, write);

    assertThat(audited().credential().displayName()).isEqualTo("Claude");
  }

  @Test
  void aRotationAndARemovalSayWhoWhenAndWhichCredentialAndNothingAboutTheKey() {
    Credential current = credential(null, null, ORGANIZATION);
    var facts = ArgumentCaptor.forClass(ProviderAdminFact.class);

    trail.rotated(current, WHO, write);
    trail.disabled(current, WHO, write);

    verify(audit, org.mockito.Mockito.times(2)).append(facts.capture());
    verify(events, org.mockito.Mockito.times(2)).publish(any());
    verify(write, org.mockito.Mockito.times(2)).run();
    assertThat(facts.getAllValues()).extracting(ProviderAdminFact::action)
        .containsExactly(Action.SECRET_ROTATED, Action.DISABLED);
    assertThat(facts.getAllValues()).extracting(ProviderAdminFact::id).doesNotHaveDuplicates();
    assertThat(facts.getAllValues()).allSatisfy(fact -> {
      assertThat(fact.changes()).isNull();
      assertThat(fact.toString() + fact.auditDetails())
          .doesNotContain("7Qx2").doesNotContain("tpi/g03").doesNotContain("secreto").doesNotContain("a.example");
    });
  }

  @Test
  void aPersonalKeyIsAuditedButNeverPublished() {
    trail.disabled(credential(null, UUID.randomUUID(), ORGANIZATION), WHO, write);
    trail.rotated(credential(null, null, null), WHO, write);

    verify(audit, org.mockito.Mockito.times(2)).append(any());
    verify(events, never()).publish(any());
  }

  @Test
  void ifTheWriteFailsNothingIsAuditedNorPublished() {
    doThrow(new IllegalStateException("fila rota")).when(write).run();
    Credential current = credential(null, null, ORGANIZATION);

    assertThatThrownBy(() -> trail.rotated(current, WHO, write)).hasMessage("fila rota");
    assertThatThrownBy(() -> trail.disabled(current, WHO, write)).hasMessage("fila rota");
    assertThatThrownBy(() -> trail.updated(current, new Changes("a", "b", List.of()), WHO, write))
        .hasMessage("fila rota");
    assertThatThrownBy(() -> trail.created(() -> {
      throw new IllegalStateException("duplicada");
    }, WHO)).hasMessage("duplicada");

    verify(audit, never()).append(any());
    verify(events, never()).publish(any());
  }

  @Test
  void ifTheEventCannotBeQueuedTheFailureReachesTheCallerSoTheTransactionRollsBack() {
    when(events.publish(any())).thenThrow(new IllegalStateException("outbox caído"));

    assertThatThrownBy(() -> trail.rotated(credential(null, null, ORGANIZATION), WHO, write))
        .hasMessage("outbox caído");
  }

  @Test
  void aFundsMovementIsPublishedWithTheMovementAsItsIdentityAndIsNotAuditedAgain() {
    when(credentials.get(ID)).thenReturn(Optional.of(credential(null, null, ORGANIZATION)));
    var topUp = movement(FundsMovement.TOP_UP);
    var set = movement(FundsMovement.SET);
    var facts = ArgumentCaptor.forClass(ProviderAdminFact.class);

    trail.fundsMoved(topUp, ID, WHO, new BigDecimal("55.0000"));
    trail.fundsMoved(set, ID, WHO, null);

    verify(events, org.mockito.Mockito.times(2)).publish(facts.capture());
    verify(audit, never()).append(any());
    ProviderAdminFact first = facts.getAllValues().get(0);
    assertThat(first.id()).isEqualTo(topUp.entry().id());
    assertThat(first.action()).isEqualTo(Action.FUNDS_TOPPED_UP);
    assertThat(first.occurredAt()).isEqualTo(topUp.entry().createdAt());
    assertThat(first.funds())
        .isEqualTo(new ProviderAdminFact.Funds("TOP_UP", new BigDecimal("15.0000"), "ajuste", new BigDecimal("55.0000")));
    assertThat(first.credential().displayName()).isEqualTo("Claude");
    assertThat(facts.getAllValues().get(1).action()).isEqualTo(Action.FUNDS_SET);
    assertThat(facts.getAllValues().get(1).funds().fundedUsdAfter()).isNull();
  }

  @Test
  void aFundsMovementOfAPersonalOrMissingKeyPublishesNothing() {
    UUID personal = UUID.randomUUID();
    when(credentials.get(personal)).thenReturn(Optional.of(credential(null, UUID.randomUUID(), ORGANIZATION)));
    when(credentials.get(ID)).thenReturn(Optional.empty());

    trail.fundsMoved(movement(FundsMovement.TOP_UP), personal, WHO, BigDecimal.ONE);
    trail.fundsMoved(movement(FundsMovement.TOP_UP), ID, WHO, BigDecimal.ONE);

    verify(events, never()).publish(any());
  }

  private static KeyFundsMovement movement(FundsMovement kind) {
    return new KeyFundsMovement(kind, new ProviderFundsEntry(
        UUID.randomUUID(), "anthropic", new BigDecimal("15.0000"), "ajuste", WHO.delegatedUserId(),
        Instant.parse("2026-11-20T14:00:00Z")));
  }
}
