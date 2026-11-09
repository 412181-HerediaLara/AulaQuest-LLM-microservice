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
import com.fasterxml.jackson.databind.node.ObjectNode;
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

  /** Máximo de filas por página en el listado paginado de credenciales. */
  private static final int MAX_PAGE_SIZE = 100;

  /** Máximo de caracteres de la consulta de texto libre (q). */
  private static final int MAX_FILTER_QUERY_LENGTH = 200;

  /** Fondos declarados. */
  private final AiProviderFundsPort funds;

  /** Consumo registrado. */
  private final AiConsumptionQueryPort queries;

  /** Idempotencia y auditoría, compartidas con la carga por proveedor. */
  private final FundsBookkeeping bookkeeping;

  /** Reloj UTC. */
  private final Clock clock;

  /** Nombres configurados que se muestran por proveedor en Backoffice. */
  private final ProviderNames names;

  /** @param fundsParam fondos declarados
   * @param queriesParam consumo registrado
   * @param bookkeepingParam idempotencia y auditoría
   * @param clockParam reloj UTC
   * @param namesParam nombres configurados de proveedores */
  public AiCredentialFundsService(AiProviderFundsPort fundsParam, AiConsumptionQueryPort queriesParam,
      FundsBookkeeping bookkeepingParam, Clock clockParam, ProviderNames namesParam) {
    this.funds = fundsParam;
    this.queries = queriesParam;
    this.bookkeeping = bookkeepingParam;
    this.clock = clockParam;
    this.names = namesParam;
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
    List<CredentialBalance> balances = credentials(filter.includeNonAi());
    List<UUID> ids = balances.stream().map(CredentialBalance::credentialId).toList();
    Map<UUID, BigDecimal> spent = queries.spentInPeriod(filter, ids).byCredential();
    return balances.stream()
        .map(balance -> new KeySpend(balance, spent.getOrDefault(balance.credentialId(), zero())))
        .toList();
  }

  /**
   * Claves del admin filtradas, ordenadas y paginadas (Backoffice).
   * @param filter período del gasto.
   * @param page página desde cero.
   * @param size filas, 1 a {@value #MAX_PAGE_SIZE}.
   * @param query nombre key/proveedor/protocolo.
   * @param sort columna y dirección, ej. remaining-desc.
   * @return página con total de ítems, clampeada si se pasa de rango.
   */
  public CredentialPage credentialsInPeriod(ConsumptionFilter filter, int page, int size, String query,
      String sort) {
    if (page < 0) {
      throw new InvalidConsumptionParameterException("page", "page no puede ser negativa");
    }
    if (size < 1 || size > MAX_PAGE_SIZE) {
      throw new InvalidConsumptionParameterException("size", "size debe estar entre 1 y " + MAX_PAGE_SIZE);
    }
    String normalizedQuery = query == null ? "" : query.trim();
    if (normalizedQuery.length() > MAX_FILTER_QUERY_LENGTH) {
      throw new InvalidConsumptionParameterException("q", "q admite hasta " + MAX_FILTER_QUERY_LENGTH
          + " caracteres");
    }
    String normalizedSort = sort == null || sort.isBlank() ? "key-asc" : sort;
    if (!List.of("key-asc", "key-desc", "funded-asc", "funded-desc", "consumed-asc", "consumed-desc",
        "remaining-asc", "remaining-desc", "periodSpent-asc", "periodSpent-desc", "lastMovement-asc",
        "lastMovement-desc").contains(normalizedSort)) {
      throw new InvalidConsumptionParameterException("sort", "sort no es una columna ordenable");
    }
    List<CredentialBalance> balances = balances(KeyAccess.admin(), filter.includeNonAi(),
        funds.keys(normalizedQuery, names.keysMatching(normalizedQuery)));
    List<UUID> ids = balances.stream().map(CredentialBalance::credentialId).toList();
    Map<UUID, BigDecimal> spent = queries.spentInPeriod(filter, ids).byCredential();
    List<KeySpend> ordered = balances.stream()
        .map(balance -> new KeySpend(balance, spent.getOrDefault(balance.credentialId(), zero())))
        .sorted(spendOrder(normalizedSort)).toList();
    int totalPages = (ordered.size() + size - 1) / size;
    // Si la página pedida supera el total, se devuelve la última página válida
    // en lugar de fallar, para que el backoffice nunca reciba una página vacía
    // inesperada al cambiar el tamaño de página.
    int effectivePage = Math.min(page, Math.max(0, totalPages - 1));
    int start = (int) ((long) effectivePage * size);
    return new CredentialPage(ordered.subList(start, Math.min(start + size, ordered.size())), effectivePage, size,
        ordered.size());
  }

  private static java.util.Comparator<KeySpend> spendOrder(String sort) {
    String[] parts = (sort == null || sort.isBlank() ? "key-asc" : sort).split("-", 2);
    String field = parts[0];
    boolean descending = parts.length == 2 && "desc".equalsIgnoreCase(parts[1]);
    java.util.Comparator<KeySpend> tieBreak = java.util.Comparator
        .comparing((KeySpend item) -> item.balance().providerKey(), String.CASE_INSENSITIVE_ORDER)
        .thenComparing(item -> item.balance().displayName(), String.CASE_INSENSITIVE_ORDER)
        .thenComparing(item -> item.balance().credentialId());
    java.util.Comparator<KeySpend> primary = switch (field) {
      case "funded" -> java.util.Comparator.comparing(item -> item.balance().fundedUsd());
      case "consumed" -> java.util.Comparator.comparing(item -> item.balance().consumedUsd());
      case "remaining" -> java.util.Comparator.comparing(item -> item.balance().remainingUsd());
      case "periodSpent" -> java.util.Comparator.comparing(KeySpend::periodSpentUsd);
      case "lastMovement" -> java.util.Comparator.comparing(item -> item.balance().lastUpdate() == null
          ? Instant.MIN : item.balance().lastUpdate().createdAt());
      default -> tieBreak;
    };
    return (descending ? primary.reversed() : primary).thenComparing(tieBreak);
  }

  /** Las keys personales de un docente con lo que gastaron en el período, en
   * todos los cursos donde las usó. Solo lo ve su dueño.
   * @param owner docente
   * @param filter período del gasto y si cuenta el consumo de cursos sin IA
   * @return cada key personal activa del docente con su saldo y su gasto */
  public List<KeySpend> ownerCredentialsInPeriod(UUID owner, ConsumptionFilter filter) {
    List<CredentialBalance> balances = balances(KeyAccess.owner(owner), filter.includeNonAi());
    if (balances.isEmpty()) {
      return List.of();
    }
    List<UUID> ids = balances.stream().map(CredentialBalance::credentialId).toList();
    Map<UUID, BigDecimal> spent = queries.spentInPeriod(filter, ids).byCredential();
    return balances.stream()
        .map(balance -> new KeySpend(balance, spent.getOrDefault(balance.credentialId(), zero())))
        .toList();
  }

  /** @param access keys que se pueden ver
   * @param includeNonAi si cuenta el consumo de cursos sin IA
   * @return el saldo de cada key activa que permite el acceso */
  public List<CredentialBalance> balances(KeyAccess access, boolean includeNonAi) {
    return balances(access, includeNonAi, funds.keys());
  }

  private List<CredentialBalance> balances(KeyAccess access, boolean includeNonAi, List<FundedKey> candidates) {
    List<FundedKey> keys = candidates.stream().filter(access::allows).toList();
    if (keys.isEmpty()) {
      return List.of();
    }
    List<UUID> ids = keys.stream().map(FundedKey::id).toList();
    Map<UUID, List<KeyFundsMovement>> movements = funds.movementsByCredential(ids);
    Map<UUID, KeyFunds> ledgers = new HashMap<>();
    Map<UUID, Instant> since = new HashMap<>();
    for (FundedKey key : keys) {
      KeyFunds ledger = KeyFunds.of(movements.get(key.id()));
      ledgers.put(key.id(), ledger);
      if (ledger.since() != null) {
        since.put(key.id(), ledger.since());
      }
    }
    Map<UUID, BigDecimal> consumed = queries.consumedByCredentialSince(ids, since, includeNonAi);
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
      return fromStored(replayed.get()).orElseGet(() -> current(key));
    }
    try {
      var entry = new KeyFundsMovement(movement,
          new ProviderFundsEntry(UUID.randomUUID(), key.providerKey(), amount, why, author, clock.instant()));
      JsonNode stored = bookkeeping.commitKeyMovement(
          () -> funds.appendMovement(entry.entry(), credentialId, movement), actor,
          change.idempotencyKey(), entry, credentialId, () -> store(current(key)));
      return fromStored(stored).orElseGet(() -> current(key));
    } catch (RuntimeException exception) {
      bookkeeping.release(actor, change.idempotencyKey());
      throw exception;
    }
  }

  private CredentialBalance current(FundedKey key) {
    List<UUID> ids = List.of(key.id());
    KeyFunds ledger = KeyFunds.of(funds.movementsByCredential(ids).get(key.id()));
    Map<UUID, Instant> since = ledger.since() == null ? Map.of() : Map.of(key.id(), ledger.since());
    return new CredentialBalance(key, ledger,
        queries.consumedByCredentialSince(ids, since, false).getOrDefault(key.id(), zero()));
  }

  /** @param balance saldo ya calculado
   * @return el JSON que se guarda como respuesta idempotente */
  private JsonNode store(CredentialBalance balance) {
    ObjectNode node = bookkeeping.newNode()
        .put("credential_id", balance.credentialId().toString())
        .put("provider_key", balance.providerKey())
        .put("display_name", balance.displayName())
        .put("scope", balance.key().scope())
        .put("funded_usd", balance.fundedUsd().toPlainString())
        .put("consumed_usd", balance.consumedUsd().toPlainString());
    if (balance.key().courseCohortId() != null) {
      node.put("course_cohort_id", balance.key().courseCohortId().toString());
    }
    if (balance.key().ownerUserId() != null) {
      node.put("owner_user_id", balance.key().ownerUserId().toString());
    }
    if (balance.funds().since() != null) {
      node.put("since", balance.funds().since().toString());
    }
    ProviderFundsEntry last = balance.lastUpdate();
    if (last != null) {
      node.put("id", last.id().toString())
          .put("amount_usd", last.amountUsd().toPlainString())
          .put(REASON, last.reason())
          .put("created_by", last.createdBy().toString())
          .put("created_at", last.createdAt().toString())
          .put("movement", balance.funds().lastMovement().movement().name());
    }
    return node;
  }

  /** @param node respuesta idempotente guardada
   * @return el saldo que se devolvió en la carga, o vacío si la respuesta
   *     guardada es de una versión anterior y no trae el saldo completo */
  private static Optional<CredentialBalance> fromStored(JsonNode node) {
    if (node == null || !node.hasNonNull("credential_id") || !node.hasNonNull("provider_key")
        || !node.hasNonNull("display_name") || !node.hasNonNull("scope")
        || !node.hasNonNull("funded_usd") || !node.hasNonNull("consumed_usd")) {
      return Optional.empty();
    }
    UUID credentialId = UUID.fromString(node.get("credential_id").asText());
    var key = new FundedKey(
        credentialId,
        node.get("provider_key").asText(),
        node.get("display_name").asText(),
        node.get("scope").asText(),
        node.hasNonNull("course_cohort_id") ? UUID.fromString(node.get("course_cohort_id").asText()) : null,
        node.hasNonNull("owner_user_id") ? UUID.fromString(node.get("owner_user_id").asText()) : null);
    ProviderFundsEntry last = node.hasNonNull("created_at")
        ? new ProviderFundsEntry(
            UUID.fromString(node.get("id").asText()),
            key.providerKey(),
            new BigDecimal(node.get("amount_usd").asText()),
            node.path(REASON).asText(),
            UUID.fromString(node.get("created_by").asText()),
            Instant.parse(node.get("created_at").asText()))
        : null;
    KeyFunds ledger = new KeyFunds(
        new BigDecimal(node.get("funded_usd").asText()),
        node.hasNonNull("since") ? Instant.parse(node.get("since").asText()) : null,
        last == null ? null : new KeyFundsMovement(FundsMovement.valueOf(node.get("movement").asText()), last));
    return Optional.of(new CredentialBalance(key, ledger, new BigDecimal(node.get("consumed_usd").asText())));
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

  /** @param items filas de la pagina
   * @param number pagina base cero
   * @param size filas por pagina
   * @param totalItems total luego de filtrar */
  public record CredentialPage(List<KeySpend> items, int number, int size, long totalItems) { }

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
