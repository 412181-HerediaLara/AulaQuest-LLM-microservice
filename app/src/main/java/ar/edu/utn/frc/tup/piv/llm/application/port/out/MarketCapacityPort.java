package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Financial command boundary. */
public interface MarketCapacityPort {
  /** Database reference limit. */
  int MAX_REFERENCE = 200;
  /** Existing allocation metadata bound. */
  int MAX_CALLER = 64;
  /** Upper bound of packages per pool command, far above a course's capacity. */
  long MAX_PACKAGES = 100_000;
  /** @param command authorized teacher command
   * @return durable cap identity */
  UUID configureCap(Cap command);

  /** @param command authorized initial offer commitment
   * @param packageCredits immutable package size
   * @return atomically configured and bound pool */
  UUID provisionCap(Cap command, long packageCredits);

  /** Internal G03 command only; never exposed to the commercial caller.
   * @param binding authorized immutable package definition
   * @return durable audit command */
  UUID bindPackage(PackageBinding binding);

  /** Adds whole packages of the same immutable size to an OPEN direct pool,
   * committing exactly that much more usable cohort capacity. It never
   * reduces, reopens, rebinds or touches an order. A replay of the same
   * identity and terms returns the original result without new effects.
   * @param replenishment authorized, versioned positive increment
   * @return durable command and the pool version it produced */
  Replenished replenishCap(Replenishment replenishment);

  // context: verified human (the teacher, or the one Mercado relays), evidence
  // and key; caller: llm-service on the human route, the approved service
  // otherwise; packageCredits: the pool's immutable package; additionalPackages:
  // positive delta, never a total; expectedVersion: pool version the caller read.
  record Replenishment(FundingRequestPort.Context context, String caller, UUID cap, String offerReference,
      long packageCredits, long additionalPackages, long expectedVersion) {
    /** Rejects zero, negative, oversized and unversioned increments. */
    public Replenishment {
      CreditPresentationPolicy.usdForWholeCredits(Long.toString(packageCredits));
      if (context == null || cap == null || caller == null || caller.isBlank() || caller.length() > MAX_CALLER
          || offerReference == null
          || offerReference.isBlank() || offerReference.length() > MAX_REFERENCE || additionalPackages <= 0
          || additionalPackages > MAX_PACKAGES || expectedVersion <= 0) {
        throw new IllegalArgumentException("Invalid replenishment");
      }
    }

    /** @return exact USD committed: packages times package price, unrounded */
    public BigDecimal amountUsd() {
      return FundsAmount.parse(new BigDecimal(CreditPresentationPolicy.usdForWholeCredits(Long.toString(packageCredits)))
          .multiply(BigDecimal.valueOf(additionalPackages)).toPlainString());
    }
  }

  /** @param command durable command, the replenishment identity
   * @param cap replenished pool
   * @param resultingVersion pool version right after this replenishment
   * @param addedUsd exact capacity committed by this replenishment */
  record Replenished(UUID command, UUID cap, long resultingVersion, BigDecimal addedUsd) { }

  /** @param context authorized G03 human and evidence
   * @param cap existing pool
   * @param offerReference immutable offer identity
   * @param packageCredits exactly one package per new direct-purchase order
   * @param expectedVersion current pool version for the first binding */
  record PackageBinding(FundingRequestPort.Context context, UUID cap, String offerReference,
      long packageCredits, long expectedVersion) {
    /** Uses the existing exact conversion and monetary bounds. */
    public PackageBinding {
      Objects.requireNonNull(context, "context");
      Objects.requireNonNull(cap, "cap");
      CreditPresentationPolicy.usdForWholeCredits(Long.toString(packageCredits));
      if (offerReference == null || offerReference.isBlank() || offerReference.length() > MAX_REFERENCE || expectedVersion <= 0) {
        throw new IllegalArgumentException("Invalid package binding");
      }
    }
  }

  /** @param order verified technical identity and immutable order
   * @return durable financial order identity */
  UUID reserve(Order order);

  /** @param order same immutable order and evidence
   * @return delivered financial identity */
  UUID deliver(Order order);

  /** @param order same order, after commercial uncertainty is resolved
   * @return cancelled financial identity */
  UUID cancel(Order order);

  /** @param command authorized local closure, not proof of commercial closure
   * @return durable closure command identity */
  UUID close(Close command);

  /** @param order unresolved commercial operation; retains its financial hold
   * @return financial order identity */
  UUID uncertain(Order order);

  /** @param order purchase and committed hold
   * @param cause approved closure reason
   * @return irreversible disposition */
  Disposition closeUndelivered(Order order, String cause);

  /** @param order purchase and committed hold
   * @param context authorized institutional decision
   * @param cause withdrawal reason
   * @return irreversible disposition */
  Disposition withdrawDelivered(Order order, FundingRequestPort.Context context, String cause);

  /** @param order financial order identity
   * @return persisted disposition, if decided */
  Optional<Disposition> disposition(Order order);

  /** @param proof durable command identifier
   * @param reservation internal reservation
   * @param kind terminal outcome
   * @param at decision time
   * @param hold verified Accounting hold */
  record Disposition(UUID proof, UUID reservation, String kind, Instant at, String hold) { }

  /** @param scope authorized organization and cohort
   * @param cap financial cap
   * @return consistent capacity and closure state */
  CapSnapshot inspect(CreditProvenancePort.Scope scope, UUID cap);

  /** @param order immutable financial identity
   * @return known local result; never infers payment */
  OrderSnapshot inspect(Order order);

  /** @param context authorized human and durable evidence reference
   * @param cap financial offer commitment
   * @param expectedVersion optimistic cap version */
  record Close(FundingRequestPort.Context context, UUID cap, long expectedVersion) {
    /** A closure requires a complete, versioned identity. */
    public Close {
      Objects.requireNonNull(context, "context");
      Objects.requireNonNull(cap, "cap");
      if (expectedVersion <= 0) {
        throw new IllegalArgumentException("Positive cap version required");
      }
    }
  }

  /** @param cap financial identity
   * @param state OPEN, CLOSING or CLOSED
   * @param version optimistic version
   * @param amounts financial positions, excluding any coin balance */
  record CapSnapshot(UUID cap, String state, long version, CapAmounts amounts) { }

  /** @param allocatedUsd remaining cap commitment
   * @param availableUsd usable unreserved capacity
   * @param reservedUsd held orders, including uncertain results
   * @param frozenUsd restricted commitment, including restricted reservations
   * @param deliveredUsd historical delivered quantity, not another balance */
  record CapAmounts(BigDecimal allocatedUsd, BigDecimal availableUsd, BigDecimal reservedUsd,
      BigDecimal frozenUsd, BigDecimal deliveredUsd) { }

  /** @param order financial identity
   * @param state durable local state, not a payment assertion
   * @param version local order version */
  record OrderSnapshot(UUID order, String state, long version) { }

  /** @param context human actor
   * @param offerReference internal immutable offer identity
   * @param acquisition DIRECT_PURCHASE or AUCTION
   * @param amountUsd absolute financial commitment
   * @param expectedVersion zero for creation */
  record Cap(FundingRequestPort.Context context, String offerReference, String acquisition, BigDecimal amountUsd, long expectedVersion) {
    /** Requires explicit offer, acquisition and exact amount. */
    public Cap {
      Objects.requireNonNull(context, "context");
      if (offerReference == null || offerReference.isBlank() || offerReference.length() > MAX_REFERENCE || expectedVersion < 0
          || !"DIRECT_PURCHASE".equals(acquisition) && !"AUCTION".equals(acquisition)) {
        throw new IllegalArgumentException("Invalid internal cap");
      }
      amountUsd = FundsAmount.parse(Objects.requireNonNull(amountUsd, "amountUsd").toPlainString());
    }
  }


  record Order(CreditProvenancePort.Scope scope, CallerIdentity actor, UUID key, UUID cap, String reference,
      UUID student, String acquisition, BigDecimal amountUsd, String evidence) {
    /** Rejects human impersonation and incomplete identities. */
    public Order {
      Objects.requireNonNull(scope, "scope");
      Objects.requireNonNull(actor, "actor");
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(cap, "cap");
      Objects.requireNonNull(student, "student");
      amountUsd = FundsAmount.parse(Objects.requireNonNull(amountUsd, "amountUsd").toPlainString());
      if (actor.user() || actor.delegatedUserId() != null || actor.serviceId() == null || actor.serviceId().isBlank()
          || actor.serviceId().length() > MAX_CALLER || evidence != null && evidence.length() > MAX_REFERENCE
          || actor.requestId() == null || actor.traceparent() == null || amountUsd.signum() <= 0
          || reference == null || reference.isBlank() || reference.length() > MAX_REFERENCE || evidence == null || evidence.isBlank()
          || !"DIRECT_PURCHASE".equals(acquisition) && !"AUCTION".equals(acquisition)) {
        throw new IllegalArgumentException("Invalid internal commercial identity");
      }
    }
  }
}
