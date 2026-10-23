package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.FundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.KeyFunds;
import ar.edu.utn.frc.tup.piv.llm.application.model.KeyFundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort.FundedKey;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Saldo aproximado por key (2026-10-23): cada key de proveedor lleva un saldo
 * que se descuenta con el costo de los tokens de sus llamadas
 * ({@code ai_call_log.credential_id}). Una corrección fija el saldo y el
 * consumo se cuenta desde ahí; una recarga le suma un monto. Vale para las
 * keys globales, las de curso y las personales; es informativo y no corta
 * ninguna llamada. */
@Service
public class AiCredentialFundsService {
  /** Campo del motivo, en errores y en la respuesta guardada. */
  private static final String REASON = "reason";

  /** Largo máximo del motivo, como en la carga por proveedor. */
  private static final int MAX_REASON_LENGTH = 500;

  /** Fondos declarados. */
  private final AiProviderFundsPort funds;

  /** Consumo registrado. */
  private final AiConsumptionQueryPort queries;

  /** Idempotencia y auditoría, compartidas con la carga por proveedor. */
  private final FundsBookkeeping bookkeeping;

  /** Reloj UTC. */
  private final Clock clock;

  /** @param fundsParam fondos declarados
   * @param queriesParam consumo registrado
   * @param bookkeepingParam idempotencia y auditoría
   * @param clockParam reloj UTC */
  public AiCredentialFundsService(AiProviderFundsPort fundsParam, AiConsumptionQueryPort queriesParam,
      FundsBookkeeping bookkeepingParam, Clock clockParam) {
    this.funds = fundsParam;
    this.queries = queriesParam;
    this.bookkeeping = bookkeepingParam;
    this.clock = clockParam;
  }

  /** @param includeNonAi si cuenta el consumo de cursos sin IA
   * @return el saldo de cada key global y de curso; las personales no, porque
   *     son de cada docente */
  public List<CredentialBalance> credentials(boolean includeNonAi) {
    return balances(KeyAccess.admin(), includeNonAi);
  }

  /** @param filter período del gasto y si cuenta el consumo de cursos sin IA
   * @return cada key global y de curso con su saldo y lo que gastó en el
   *     período; el saldo no depende del período */
  public List<KeySpend> credentialsInPeriod(ConsumptionFilter filter) {
    Map<UUID, BigDecimal> spent = queries.spentInPeriod(filter).byCredential();
    return credentials(filter.includeNonAi()).stream()
        .map(balance -> new KeySpend(balance, spent.getOrDefault(balance.credentialId(), zero())))
        .toList();
  }

  /** @param access keys que se pueden ver
   * @param includeNonAi si cuenta el consumo de cursos sin IA
   * @return el saldo de cada key activa que permite el acceso */
  public List<CredentialBalance> balances(KeyAccess access, boolean includeNonAi) {
    List<FundedKey> keys = funds.keys().stream().filter(access::allows).toList();
    if (keys.isEmpty()) {
      return List.of();
    }
    Map<UUID, List<KeyFundsMovement>> movements = funds.movementsByCredential();
    Map<UUID, KeyFunds> ledgers = new HashMap<>();
    Map<UUID, Instant> since = new HashMap<>();
    for (FundedKey key : keys) {
      KeyFunds ledger = KeyFunds.of(movements.get(key.id()));
      ledgers.put(key.id(), ledger);
      if (ledger.since() != null) {
        since.put(key.id(), ledger.since());
      }
    }
    Map<UUID, BigDecimal> consumed = queries.consumedByCredentialSince(since, includeNonAi);
    return keys.stream()
        .map(key -> new CredentialBalance(key, ledgers.get(key.id()), consumed.getOrDefault(key.id(), zero())))
        .toList();
  }

  /** Corrección: fija el saldo actual de la key y el consumo se cuenta desde ahora.
   * @param access keys que el actor puede tocar
   * @param credentialId key
   * @param change monto, motivo y clave de idempotencia
   * @param actor quien carga
   * @return el saldo de la key tras la corrección */
  public CredentialBalance correct(KeyAccess access, UUID credentialId, FundsChange change, CallerIdentity actor) {
    return move(access, credentialId, FundsMovement.SET, change, actor);
  }

  /** Recarga: suma un monto al saldo de la key.
   * @param access keys que el actor puede tocar
   * @param credentialId key
   * @param change monto (mayor que cero), motivo y clave de idempotencia
   * @param actor quien carga
   * @return el saldo de la key tras la recarga */
  public CredentialBalance topUp(KeyAccess access, UUID credentialId, FundsChange change, CallerIdentity actor) {
    return move(access, credentialId, FundsMovement.TOP_UP, change, actor);
  }

  private CredentialBalance move(KeyAccess access, UUID credentialId, FundsMovement movement, FundsChange change,
      CallerIdentity actor) {
    BigDecimal amount = FundsAmount.parse(change.amountUsd());
    if (movement == FundsMovement.TOP_UP && amount.signum() == 0) {
      throw new InvalidConsumptionParameterException("amount_usd", "Una recarga tiene que ser mayor que cero");
    }
    String why = requireReason(change.reason());
    UUID author = actor == null ? null : actor.delegatedUserId();
    if (author == null) {
      throw new InvalidConsumptionParameterException("actor", "Falta la identidad de quien carga el saldo");
    }
    FundedKey key = funds.keys().stream().filter(k -> k.id().equals(credentialId) && access.allows(k))
        .findFirst().orElseThrow(() -> new ResourceNotFoundException("La key no existe"));
    Optional<JsonNode> replayed = bookkeeping.replay(actor, change.idempotencyKey(),
        hash(credentialId, movement, amount, why));
    if (replayed.isPresent()) {
      return current(key);
    }
    try {
      var entry = new KeyFundsMovement(movement,
          new ProviderFundsEntry(UUID.randomUUID(), key.providerKey(), amount, why, author, clock.instant()));
      bookkeeping.commitKeyMovement(() -> funds.appendMovement(entry.entry(), credentialId, movement), actor,
          change.idempotencyKey(), entry, credentialId,
          bookkeeping.newNode().put("credential_id", credentialId.toString()).put("movement", movement.name()));
      return current(key);
    } catch (RuntimeException exception) {
      bookkeeping.release(actor, change.idempotencyKey());
      throw exception;
    }
  }

  private CredentialBalance current(FundedKey key) {
    KeyFunds ledger = KeyFunds.of(funds.movementsByCredential().get(key.id()));
    Map<UUID, Instant> since = ledger.since() == null ? Map.of() : Map.of(key.id(), ledger.since());
    return new CredentialBalance(key, ledger,
        queries.consumedByCredentialSince(since, false).getOrDefault(key.id(), zero()));
  }

  private static BigDecimal zero() {
    return BigDecimal.ZERO.setScale(FundsAmount.MAX_DECIMALS);
  }

  private static String requireReason(String reason) {
    if (reason == null || reason.isBlank()) {
      throw new InvalidConsumptionParameterException(REASON, "reason es obligatorio");
    }
    if (reason.length() > MAX_REASON_LENGTH) {
      throw new InvalidConsumptionParameterException(
          REASON, "reason admite como maximo " + MAX_REASON_LENGTH + " caracteres");
    }
    return reason.trim();
  }

  private static String hash(UUID credentialId, FundsMovement movement, BigDecimal amount, String reason) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(
          ("credential:" + credentialId + "|" + movement + "|" + amount.toPlainString() + "|" + reason)
              .getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 no disponible", exception);
    }
  }

  /** Qué keys puede ver o tocar quien pide: el admin las globales y las de
   * curso, el docente del curso las de su curso y cada docente sus personales.
   * @param scopes ámbitos permitidos
   * @param courseCohortId curso, para las keys de curso; o {@code null}
   * @param ownerUserId docente, para las personales; o {@code null} */
  public record KeyAccess(List<String> scopes, UUID courseCohortId, UUID ownerUserId) {
    /** @return el acceso del admin */
    public static KeyAccess admin() {
      return new KeyAccess(List.of(FundedKey.GLOBAL, FundedKey.COURSE), null, null);
    }

    /** @param courseCohortId curso
     * @return el acceso a las keys de ese curso */
    public static KeyAccess course(UUID courseCohortId) {
      return new KeyAccess(List.of(FundedKey.COURSE), Objects.requireNonNull(courseCohortId), null);
    }

    /** @param ownerUserId docente
     * @return el acceso a sus keys personales */
    public static KeyAccess owner(UUID ownerUserId) {
      return new KeyAccess(List.of(FundedKey.USER), null, Objects.requireNonNull(ownerUserId));
    }

    /** @param key key
     * @return si el acceso la alcanza */
    public boolean allows(FundedKey key) {
      return scopes.contains(key.scope())
          && (courseCohortId == null || courseCohortId.equals(key.courseCohortId()))
          && (ownerUserId == null || ownerUserId.equals(key.ownerUserId()));
    }
  }

  /** @param amountUsd monto, como texto
   * @param reason motivo
   * @param idempotencyKey clave de idempotencia */
  public record FundsChange(String amountUsd, String reason, UUID idempotencyKey) { }

  /** @param balance saldo de la key
   * @param periodSpentUsd lo que gastó la key en el período pedido */
  public record KeySpend(CredentialBalance balance, BigDecimal periodSpentUsd) { }

  /** @param key key
   * @param funds saldo cargado y desde cuándo se cuenta el consumo
   * @param consumedUsd consumo estimado desde la última corrección */
  public record CredentialBalance(FundedKey key, KeyFunds funds, BigDecimal consumedUsd) {
    /** @return id de la key */
    public UUID credentialId() {
      return key.id();
    }

    /** @return protocolo */
    public String providerKey() {
      return key.providerKey();
    }

    /** @return nombre visible */
    public String displayName() {
      return key.displayName();
    }

    /** @return saldo cargado desde la última corrección */
    public BigDecimal fundedUsd() {
      return funds.fundedUsd();
    }

    /** @return lo que queda: cargado menos consumido */
    public BigDecimal remainingUsd() {
      return funds.fundedUsd().subtract(consumedUsd);
    }

    /** @return el último movimiento, o {@code null} si nunca se cargó */
    public ProviderFundsEntry lastUpdate() {
      return funds.lastMovement() == null ? null : funds.lastMovement().entry();
    }
  }
}
