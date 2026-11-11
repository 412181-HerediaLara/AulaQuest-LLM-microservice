package ar.edu.utn.frc.tup.piv.llm.adapter.out.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort.Claim;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort.Status;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort.Verification;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketEvidence;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class VerifiedMarketPurchaseEvidenceTest {
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";
  private static final String OFFER = "offer";
  /** Credits of the 0.05 USD orders built by {@link #order}. */
  private static final long CREDITS = 5000;
  private final UUID organization = UUID.randomUUID();
  private final UUID cohort = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final String reference = UUID.randomUUID().toString();
  private final MarketChannelPort channel = mock(MarketChannelPort.class);

  @BeforeEach
  void poolTerms() {
    when(channel.offer(any(), any())).thenReturn(Optional.of(OFFER));
  }

  @Test
  void debitForAnotherOfferOrQuantityNeverDeliversTheOrder() {
    var otherOffer = new VerifiedMarketPurchaseEvidence(channel, Optional.of(claim -> new Verification(
        Status.COMMITTED, organization, cohort, student, reference, "cheaper-offer", CREDITS, "h")));
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> otherOffer.requireEvidence(order(MarketEvidence.hold("h")), "DELIVER"));
    var smaller = new VerifiedMarketPurchaseEvidence(channel, Optional.of(claim -> new Verification(
        Status.COMMITTED, organization, cohort, student, reference, OFFER, CREDITS / 2, "h")));
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> smaller.requireEvidence(order(MarketEvidence.hold("h")), "DELIVER"));
    var claims = new ArrayList<Claim>();
    var recording = new VerifiedMarketPurchaseEvidence(channel, Optional.of(claim -> {
      claims.add(claim);
      return new Verification(Status.COMMITTED, organization, cohort, student, reference, OFFER, CREDITS, "h");
    }));
    assertThatCode(() -> recording.requireEvidence(order(MarketEvidence.hold("h")), "DELIVER")).doesNotThrowAnyException();
    assertThat(claims).singleElement().satisfies(claim -> {
      assertThat(claim.offer()).isEqualTo(OFFER);
      assertThat(claim.credits()).isEqualTo(CREDITS);
    });
    when(channel.offer(any(), any())).thenReturn(Optional.empty());
    assertThatThrownBy(() -> recording.requireEvidence(order(MarketEvidence.hold("h")), "DELIVER"))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> new Claim(organization, cohort, student, reference, OFFER, 0, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void currentAccountingShapeCannotCertifyADebitWithoutTheMissingBindings() {
    // Test-only answer modeled on Mercado's report, not a real Accounting adapter.
    var incomplete = new VerifiedMarketPurchaseEvidence(channel, Optional.of(claim ->
        new Verification(Status.COMMITTED, null, null, null, reference, null, 0, "h")));
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> incomplete.requireEvidence(order(MarketEvidence.hold("h")), "DELIVER"));
  }

  @Test
  void reservationCarriesNoMonetaryClaimAndOnlyTheAgreedMarker() {
    var evidence = new VerifiedMarketPurchaseEvidence(channel, Optional.empty());
    assertThatCode(() -> evidence.requireEvidence(order(MarketEvidence.RESERVATION), "RESERVE")).doesNotThrowAnyException();
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> evidence.requireEvidence(order("paid=true"), "RESERVE"));
    expect(Code.ORDER_STATE_CONFLICT, () -> evidence.requireEvidence(order(MarketEvidence.RESERVATION), "UNCERTAIN"));
  }

  @Test
  void withoutAnAgreedVerifierNoDebitCanBeEstablished() {
    var evidence = new VerifiedMarketPurchaseEvidence(channel, Optional.empty());
    expect(Code.PAYMENT_UNVERIFIABLE, () -> evidence.requireEvidence(order(MarketEvidence.hold("h")), "DELIVER"));
    expect(Code.PAYMENT_UNVERIFIABLE, () -> evidence.requireEvidence(order(MarketEvidence.hold(null)), "CANCEL"));
    var silent = new VerifiedMarketPurchaseEvidence(channel, Optional.of(claim -> null));
    expect(Code.PAYMENT_UNVERIFIABLE, () -> silent.requireEvidence(order(MarketEvidence.hold("h")), "DELIVER"));
  }

  @Test
  void authorityAnswerMustBindTenantBuyerOrderOfferQuantityAndHold() {
    UUID otherTenant = UUID.randomUUID();
    var foreign = new VerifiedMarketPurchaseEvidence(channel, Optional.of(
        claim -> new Verification(Status.COMMITTED, otherTenant, cohort, student, reference, OFFER, CREDITS, claim.hold())));
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> foreign.requireEvidence(order(MarketEvidence.hold("h")), "DELIVER"));
    var otherHold = new VerifiedMarketPurchaseEvidence(channel, Optional.of(
        claim -> new Verification(Status.COMMITTED, organization, cohort, student, reference, OFFER, CREDITS, "another")));
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> otherHold.requireEvidence(order(MarketEvidence.hold("h")), "DELIVER"));
    var noHold = new VerifiedMarketPurchaseEvidence(channel, Optional.of(
        claim -> new Verification(Status.RELEASED, organization, cohort, student, reference, OFFER, CREDITS, null)));
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> noHold.requireEvidence(order(MarketEvidence.hold(null)), "CANCEL"));
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> foreign.requireEvidence(order("forged"), "DELIVER"));
    var otherCohort = new VerifiedMarketPurchaseEvidence(channel, Optional.of(claim -> new Verification(
        Status.COMMITTED, organization, UUID.randomUUID(), student, reference, OFFER, CREDITS, "h")));
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> otherCohort.requireEvidence(order(MarketEvidence.hold("h")), "DELIVER"));
    var otherOperation = new VerifiedMarketPurchaseEvidence(channel,
        Optional.of(claim -> Verification.contradiction()));
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> otherOperation.requireEvidence(order(MarketEvidence.hold("h")), "DELIVER"));
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> otherOperation.requireEvidence(order(MarketEvidence.hold("h")), "CANCEL"));
  }

  @Test
  void onlyCommittedDeliversAndOnlyATerminalNonDebitCancels() {
    for (Status status : Status.values()) {
      var evidence = answering(status);
      ThrowingCallable deliver = () -> evidence.requireEvidence(order(MarketEvidence.hold("h")), "DELIVER");
      ThrowingCallable cancel = () -> evidence.requireEvidence(order(MarketEvidence.hold("h")), "CANCEL");
      switch (status) {
        case COMMITTED -> {
          assertThatCode(deliver).doesNotThrowAnyException();
          expect(Code.PAYMENT_COMMITTED, cancel);
        }
        case HELD -> {
          expect(Code.PAYMENT_HELD, deliver);
          expect(Code.PAYMENT_HELD, cancel);
        }
        case RELEASED -> {
          expect(Code.PAYMENT_RELEASED, deliver);
          assertThatCode(cancel).doesNotThrowAnyException();
        }
        default -> {
          expect(Code.PAYMENT_UNVERIFIABLE, deliver);
          expect(Code.PAYMENT_UNVERIFIABLE, cancel);
        }
      }
    }
  }

  @Test
  void humanPoolReductionAndReleaseStayClosedPendingAgreement() {
    var evidence = new VerifiedMarketPurchaseEvidence(channel, Optional.empty());
    var context = new FundingRequestPort.Context(new CreditProvenancePort.Checkpoint(
        new CreditProvenancePort.Scope(organization, UUID.randomUUID()), "e", "r", TRACE), UUID.randomUUID(), UUID.randomUUID());
    assertThatThrownBy(() -> evidence.requireCapRelease(new MarketCapacityPort.Cap(context, "offer", "DIRECT_PURCHASE",
        BigDecimal.ONE, 1))).isInstanceOf(IllegalStateException.class);
    assertThat(evidence.canReleaseClosedOffer(new MarketCapacityPort.Close(context, UUID.randomUUID(), 1))).isFalse();
  }

  @Test
  void evidenceReferencesAndClaimsRejectMalformedValues() {
    expect(Code.INVALID_REQUEST, () -> MarketEvidence.hold(" "));
    expect(Code.INVALID_REQUEST, () -> MarketEvidence.hold("x".repeat(MonetaryDebitVerificationPort.MAX_HOLD + 1)));
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> MarketEvidence.declaredHold(null));
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> MarketEvidence.declaredHold("b8:hold:"));
    assertThat(MarketEvidence.declaredHold(MarketEvidence.hold("abc"))).contains("abc");
    assertThat(MarketEvidence.declaredHold(MarketEvidence.hold(null))).isEmpty();
    assertThatThrownBy(() -> new Claim(organization, cohort, student, reference, OFFER, CREDITS, ""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Claim(organization, cohort, student, reference, OFFER, CREDITS, "y".repeat(121)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(Verification.unverifiable().status()).isEqualTo(Status.UNVERIFIABLE);
    assertThat(new Verification(Status.COMMITTED, organization, cohort, student, reference, OFFER, CREDITS, "h")
        .binds(new Claim(organization, cohort, student, reference, OFFER, CREDITS, null))).isTrue();
    assertThat(new Verification(Status.COMMITTED, organization, cohort, UUID.randomUUID(), reference, OFFER, CREDITS, "h")
        .binds(new Claim(organization, cohort, student, reference, OFFER, CREDITS, "h"))).isFalse();
    assertThat(new Verification(Status.COMMITTED, organization, cohort, student, "other", OFFER, CREDITS, "h")
        .binds(new Claim(organization, cohort, student, reference, OFFER, CREDITS, "h"))).isFalse();
  }

  private VerifiedMarketPurchaseEvidence answering(Status status) {
    return new VerifiedMarketPurchaseEvidence(channel, Optional.of(
        claim -> new Verification(status, claim.organization(), claim.cohort(), claim.student(), claim.order(), OFFER, CREDITS, "h")));
  }

  private MarketCapacityPort.Order order(String evidence) {
    return new MarketCapacityPort.Order(new CreditProvenancePort.Scope(organization, cohort),
        new CallerIdentity("tpi-market", null, "r", TRACE), UUID.randomUUID(), UUID.randomUUID(), reference, student,
        "DIRECT_PURCHASE", new BigDecimal("0.05"), evidence);
  }

  private static void expect(Code code, ThrowingCallable call) {
    assertThatThrownBy(call).isInstanceOfSatisfying(MarketChannelException.class,
        failure -> assertThat(failure.code()).isEqualTo(code));
  }
}
