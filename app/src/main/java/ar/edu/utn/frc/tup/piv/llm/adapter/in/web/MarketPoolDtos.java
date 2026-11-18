package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort.PoolListing;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketPoolReplenishmentService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market.WholeCreditsDeserializer;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Teacher wire records of the B8 pool reads and replenishment: snake_case,
 * whole credits rounded down so capacity is never overstated, never coins.
 * The amounts come from the same projection as the M2M pool read. */
public final class MarketPoolDtos {
  /** Pool identity field. */
  private static final String POOL = "capacity_pool_id";
  /** Offer field. */
  private static final String OFFER = "offer_id";
  /** Package field. */
  private static final String PACKAGE = "package_credits";
  /** Evidence and reference bound of the B7 journal. */
  private static final int MAX_TEXT = 200;

  private MarketPoolDtos() { }

  /** @param listing pool identity, terms and positions
   * @return teacher projection */
  public static MarketPoolDetail detail(PoolListing listing) {
    var snapshot = listing.snapshot();
    var amounts = snapshot.amounts();
    Long size = listing.packageCredits();
    long available = MarketChannelCommands.credits(amounts.availableUsd());
    boolean direct = "DIRECT".equals(listing.kind());
    return new MarketPoolDetail(snapshot.cap(), listing.offer(), listing.kind(), snapshot.state(), snapshot.version(),
        CreditPresentationPolicy.VERSION, size, MarketChannelCommands.credits(amounts.allocatedUsd()), available,
        MarketChannelCommands.credits(amounts.reservedUsd()), MarketChannelCommands.credits(amounts.frozenUsd()),
        MarketChannelCommands.credits(amounts.deliveredUsd()), size == null ? 0 : available / size,
        direct && size != null && "OPEN".equals(snapshot.state()));
  }

  /** @param page one page of the cohort's pools
   * @return teacher list */
  public static MarketPoolPage page(MarketPoolReplenishmentService.Page page) {
    return new MarketPoolPage(page.items().stream().map(MarketPoolDtos::detail).toList(), page.total(), page.limit(), page.offset());
  }

  /** @param done durable replenishment and the pool after it
   * @return teacher or Mercado projection of the replenishment */
  public static MarketPoolReplenished replenished(MarketPoolReplenishmentService.Replenishment done) {
    return new MarketPoolReplenished(done.result().command(), done.result().cap(), done.offer(), done.addedPackages(),
        done.addedPackages() * done.packageCredits(), done.packageCredits(), done.result().resultingVersion(),
        detail(done.pool()));
  }

  /** @param offerId offer the teacher sees in Mercado; must be the pool's offer
   * @param additionalPackages positive number of packages to add, never a new total
   * @param expectedVersion pool version read from the list or the detail
   * @param evidence optional reason, recorded in the audit journal */
  public record MarketPoolReplenishmentRequest(@NotBlank @JsonProperty(OFFER) String offerId,
      @NotNull @Positive @JsonProperty("additional_packages") @JsonDeserialize(using = WholeCreditsDeserializer.class)
      Long additionalPackages,
      @NotNull @Positive @JsonProperty("expected_version") @JsonDeserialize(using = WholeCreditsDeserializer.class)
      Long expectedVersion,
      @Size(max = MAX_TEXT) String evidence) { }

  // version is the configuration version a replenishment must name;
  // package_credits is null for a legacy pool; allocated = still committed
  // (delivered excluded); available = can back a new order now; reserved =
  // held by open orders; restricted = on frozen or reviewed backing;
  // delivered = history; replenishable = DIRECT, OPEN and with a package.
  public record MarketPoolDetail(@JsonProperty(POOL) UUID pool, @JsonProperty(OFFER) String offer, String kind, String state,
      long version, @JsonProperty("credits_policy") String policy, @JsonProperty(PACKAGE) Long packageCredits,
      @JsonProperty("allocated_credits") long allocated, @JsonProperty("available_credits") long available,
      @JsonProperty("reserved_credits") long reserved, @JsonProperty("restricted_credits") long restricted,
      @JsonProperty("delivered_credits") long delivered, @JsonProperty("packages_available") long packagesAvailable,
      boolean replenishable) { }

  /** @param items pools of this page, open ones first
   * @param total pools of the cohort
   * @param limit page size
   * @param offset pools skipped */
  public record MarketPoolPage(List<MarketPoolDetail> items, long total, int limit, int offset) { }

  // replenishment_id: durable audit command, the same on a replay; same pool
  // and offer; added_credits = packages x package; resulting_version: the one
  // this produced; pool: as it is now (a replay may show later changes).
  public record MarketPoolReplenished(@JsonProperty("replenishment_id") UUID replenishment, @JsonProperty(POOL) UUID pool,
      @JsonProperty(OFFER) String offer, @JsonProperty("added_packages") long addedPackages,
      @JsonProperty("added_credits") long addedCredits, @JsonProperty(PACKAGE) long packageCredits,
      @JsonProperty("resulting_version") long resultingVersion, @JsonProperty("pool") MarketPoolDetail current) { }
}
