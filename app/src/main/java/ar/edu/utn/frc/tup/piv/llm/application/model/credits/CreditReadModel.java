package ar.edu.utn.frc.tup.piv.llm.application.model.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Balance;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Hechos de lectura agrupados; nunca DTO estudiantil. */
public final class CreditReadModel {
  private CreditReadModel() { }

  /** @param course cohorte autorizada
   * @param student sujeto autorizado
   * @return identidad completa, nunca prueba de permiso */
  public static Account studentAccount(UUID course, UUID student) {
    return new Account(Objects.requireNonNull(course), Objects.requireNonNull(student));
  }

  /** @param course cohorte
   * @param student alumno */
  public record Account(UUID course,
      UUID student) { }

  /** @param topUps recargas explícitas
   * @param adjustments efecto firmado sobre capacidad
   * @param estimated evidencia estimada
   * @param partial evidencia parcial
   * @param pending intentos pendientes */
  public record FinancialEvidence(BigDecimal topUps,
      BigDecimal adjustments,
      boolean estimated,
      boolean partial,
      long pending) { }

  /** @param balance ledger
   * @param initialization estado observado
   * @param evidence calidad y totales */
  public record Finance(Balance balance,
      String initialization,
      FinancialEvidence evidence) {
    /** @return topUps de la proyección */
    public BigDecimal topUps() {
      return evidence.topUps();
    }
    /** @return adjustments de la proyección */
    public BigDecimal adjustments() {
      return evidence.adjustments();
    }
    /** @return estimated de la proyección */
    public boolean estimated() {
      return evidence.estimated();
    }
    /** @return partial de la proyección */
    public boolean partial() {
      return evidence.partial();
    }
    /** @return pending de la proyección */
    public long pending() {
      return evidence.pending();
    }
  }

  /** @param attempts dato canónico
   * @param input total nullable
   * @param output total nullable
   * @param knownInput subtotal
   * @param knownOutput subtotal */
  public record Tokens(long attempts,
      Long input,
      Long output,
      long knownInput,
      long knownOutput) { }

  /** @param estimates dato canónico
   * @param legacy dato canónico
   * @param partial dato canónico
   * @param unknown dato canónico
   * @param pending dato canónico */
  public record UsageFlags(boolean estimates,
      boolean legacy,
      long partial,
      long unknown,
      long pending) { }

  /** @param tokens dato canónico
   * @param flags dato canónico */
  public record Usage(Tokens tokens,
      UsageFlags flags) {
    /** @return attempts de la proyección */
    public long attempts() {
      return tokens.attempts();
    }
    /** @return input de la proyección */
    public Long input() {
      return tokens.input();
    }
    /** @return output de la proyección */
    public Long output() {
      return tokens.output();
    }
    /** @return knownInput de la proyección */
    public long knownInput() {
      return tokens.knownInput();
    }
    /** @return knownOutput de la proyección */
    public long knownOutput() {
      return tokens.knownOutput();
    }
    /** @return estimates de la proyección */
    public boolean estimates() {
      return flags.estimates();
    }
    /** @return legacy de la proyección */
    public boolean legacy() {
      return flags.legacy();
    }
    /** @return partial de la proyección */
    public long partial() {
      return flags.partial();
    }
    /** @return unknown de la proyección */
    public long unknown() {
      return flags.unknown();
    }
    /** @return pending de la proyección */
    public long pending() {
      return flags.pending();
    }
  }

  /** @param account dato canónico
   * @param asOf dato canónico
   * @param finance dato canónico
   * @param usage dato canónico
   * @param categories lo usado por dominio de IA; vacío fuera del modo cosmético */
  public record Summary(Account account,
      Instant asOf,
      Finance finance,
      Usage usage,
      List<CategoryUsage> categories) {
    /** Copia defensiva; ausencia significa sin desglose. */
    public Summary {
      categories = List.copyOf(Objects.requireNonNullElse(categories, List.of()));
    }

    /** @param accountParam cuenta
     * @param asOfParam instante
     * @param financeParam saldo
     * @param usageParam estadística física */
    public Summary(Account accountParam, Instant asOfParam, Finance financeParam, Usage usageParam) {
      this(accountParam, asOfParam, financeParam, usageParam, List.of());
    }
  }

  /** @param domain dominio de IA (tutor, assistant o agent para el Cuaderno)
   * @param usedUsd lo descontado en ese dominio */
  public record CategoryUsage(String domain, BigDecimal usedUsd) { }

  /** @param attempt dato canónico
   * @param operation dato canónico
   * @param source dato canónico
   * @param actor dato canónico
   * @param requestId dato canónico
   * @param traceparent dato canónico */
  public record Origin(UUID attempt,
      UUID operation,
      String source,
      UUID actor,
      String requestId,
      String traceparent) { }

  /** @param posted efecto firmado nullable
   * @param original reserva original nullable
   * @param held retención actual nullable
   * @param closedAt cierre registrado nullable
   * @param reservationState estado acreditable nullable */
  public record Posting(BigDecimal posted,
      BigDecimal original,
      BigDecimal held,
      Instant closedAt, String reservationState) { }

  /** @param quality dato canónico
   * @param late dato canónico
   * @param origin dato canónico */
  public record MovementEvidence(String quality,
      boolean late,
      Origin origin) { }

  /** @param id dato canónico
   * @param at dato canónico
   * @param kind dato canónico
   * @param posting dato canónico
   * @param evidence dato canónico
   * @param domain dominio de IA persistido; nulo si la fila no viene de IA */
  public record Movement(String id,
      Instant at,
      String kind,
      Posting posting,
      MovementEvidence evidence,
      String domain) {
    /** @return posted de la proyección */
    public BigDecimal posted() {
      return posting.posted();
    }
    /** @return original de la proyección */
    public BigDecimal original() {
      return posting.original();
    }
    /** @return held de la proyección */
    public BigDecimal held() {
      return posting.held();
    }
    /** @return closedAt de la proyección */
    public Instant closedAt() {
      return posting.closedAt();
    }
    /** @return quality de la proyección */
    public String quality() {
      return evidence.quality();
    }
    /** @return late de la proyección */
    public boolean late() {
      return evidence.late();
    }
    /** @return origin de la proyección */
    public Origin origin() {
      return evidence.origin();
    }
  }

  /** @param asOf dato canónico
   * @param items dato canónico
   * @param nextCursor dato canónico */
  public record History(Instant asOf,
      List<Movement> items,
      String nextCursor) { }

  /** @param provider dato canónico
   * @param model dato canónico
   * @param deployment dato canónico
   * @param credentialScope dato canónico */
  public record Target(String provider,
      String model,
      UUID deployment,
      String credentialScope) { }

  /** @param input dato canónico
   * @param output dato canónico
   * @param source dato canónico
   * @param effectiveFrom dato canónico */
  public record Price(BigDecimal input,
      BigDecimal output,
      String source,
      Instant effectiveFrom) { }

  /** @param input dato canónico
   * @param output dato canónico
   * @param quality dato canónico */
  public record UsageEvidence(Integer input,
      Integer output,
      String quality) { }

  /** @param cost dato canónico
   * @param costQuality dato canónico
   * @param outcome dato canónico
   * @param attemptState dato canónico */
  public record CostEvidence(BigDecimal cost,
      String costQuality,
      String outcome,
      String attemptState) { }

  /** @param usage dato canónico
   * @param costEvidence dato canónico */
  public record Physical(UsageEvidence usage,
      CostEvidence costEvidence) {
    /** @return input de la proyección */
    public Integer input() {
      return usage.input();
    }
    /** @return output de la proyección */
    public Integer output() {
      return usage.output();
    }
    /** @return quality de la proyección */
    public String quality() {
      return usage.quality();
    }
    /** @return cost de la proyección */
    public BigDecimal cost() {
      return costEvidence.cost();
    }
    /** @return costQuality de la proyección */
    public String costQuality() {
      return costEvidence.costQuality();
    }
    /** @return outcome de la proyección */
    public String outcome() {
      return costEvidence.outcome();
    }
    /** @return attemptState de la proyección */
    public String attemptState() {
      return costEvidence.attemptState();
    }
  }

  /** @param mode dato canónico
   * @param student dato canónico
   * @param posted dato canónico
   * @param count dato canónico */
  public record Link(String mode,
      UUID student,
      BigDecimal posted,
      long count) { }

  /** @param domain dato canónico
   * @param attributedUser dato canónico
   * @param course dato canónico */
  public record Attribution(String domain,
      UUID attributedUser,
      UUID course) { }

  /** @param target dato canónico
   * @param price dato canónico
   * @param physical dato canónico
   * @param link dato canónico
   * @param origin dato canónico */
  public record CallEvidence(Target target,
      Price price,
      Physical physical,
      Link link,
      Origin origin) { }

  /** @param id dato canónico
   * @param at dato canónico
   * @param sequence dato canónico
   * @param attribution dato canónico
   * @param evidence dato canónico */
  public record Call(UUID id,
      Instant at,
      Integer sequence,
      Attribution attribution,
      CallEvidence evidence) {
    /** @return domain de la proyección */
    public String domain() {
      return attribution.domain();
    }
    /** @return attributedUser de la proyección */
    public UUID attributedUser() {
      return attribution.attributedUser();
    }
    /** @return course de la proyección */
    public UUID course() {
      return attribution.course();
    }
    /** @return target de la proyección */
    public Target target() {
      return evidence.target();
    }
    /** @return price de la proyección */
    public Price price() {
      return evidence.price();
    }
    /** @return physical de la proyección */
    public Physical physical() {
      return evidence.physical();
    }
    /** @return link de la proyección */
    public Link link() {
      return evidence.link();
    }
    /** @return origin de la proyección */
    public Origin origin() {
      return evidence.origin();
    }
  }

  /** @param asOf dato canónico
   * @param items dato canónico
   * @param nextCursor dato canónico */
  public record Calls(Instant asOf,
      List<Call> items,
      String nextCursor) { }
}
