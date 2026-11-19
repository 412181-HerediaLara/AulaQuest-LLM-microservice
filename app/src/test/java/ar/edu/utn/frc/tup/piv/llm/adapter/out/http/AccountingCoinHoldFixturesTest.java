package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * B8-G03-02 (plan G03 de la issue #416): los fixtures sintéticos de Accounting
 * reproducen la forma real de {@code CoinHoldStatusResponse} y cada caso es
 * exactamente lo que dice ser. Cuando exista el adaptador (B8-G03-05/06) los usa
 * como entrada; hasta entonces esta prueba evita que un fixture "completo"
 * oculte el hueco del productor Mercado o que uno parcial se rellene con datos
 * de la reserva. No ratifica la opción B ni ningún formato pendiente.
 */
class AccountingCoinHoldFixturesTest {

  /** Ubicación del recurso de fixtures. */
  private static final String FIXTURES = "/accounting/coin-hold-fixtures.json";

  /** Snapshot de Accounting cuya forma reproducen los fixtures. */
  private static final String ACCOUNTING_SHA = "9d632d3c5f630328d6a41df943e184f4776a08a6";

  /** Campos de cable de CoinHoldStatusResponse en ese snapshot, en snake_case. */
  private static final Set<String> ACCOUNTING_FIELDS = Set.of(
      "hold_id", "order_id", "order_type", "amount", "status", "expires_at", "release_reason",
      "organization_id", "student_id", "course_id", "offer_id", "credits_quantity");

  /** Campos que vinculan un hold con la reserva G03 (comparados, nunca copiados). */
  private static final List<String> LINK_FIELDS = List.of(
      "organization_id", "student_id", "course_id", "order_id", "order_type", "offer_id",
      "credits_quantity", "hold_id");

  /** Valores de HoldOrderType. */
  private static final Set<String> ORDER_TYPES = Set.of("DIRECT_PURCHASE", "AUCTION_BID", "COLLECTIVE_PURCHASE");

  /** Valores de HoldStatus. */
  private static final Set<String> STATUSES = Set.of("PENDING", "COMMITTED", "RELEASED");

  /** Valores de HoldReleaseReason. */
  private static final Set<String> RELEASE_REASONS = Set.of(
      "AUCTION_LOST", "AUCTION_CANCELLED", "AUCTION_BID_WITHDRAWN", "PURCHASE_NOT_COMPLETED",
      "COLLECTIVE_GOAL_NOT_REACHED", "COLLECTIVE_CANCELLED", "COLLECTIVE_LATE_CONTRIBUTION", "TTL_EXPIRED",
      "ACCOUNT_DEACTIVATED");

  /** Largo máximo de coin_holds.offer_id (HoldPurchaseReference.MAX_OFFER_ID_LENGTH). */
  private static final int MAX_OFFER_ID_LENGTH = 64;

  /** Documento completo de fixtures. */
  private static JsonNode root;

  /** Términos durables de la reserva G03 contra los que se comparan los casos. */
  private static JsonNode reservation;

  /** Casos por nombre. */
  private static Map<String, JsonNode> cases;

  @BeforeAll
  static void load() throws IOException {
    try (InputStream in = AccountingCoinHoldFixturesTest.class.getResourceAsStream(FIXTURES)) {
      assertThat(in).as("recurso %s", FIXTURES).isNotNull();
      root = new ObjectMapper().readTree(in);
    }
    reservation = root.path("_meta").path("reservation");
    cases = StreamSupport.stream(
            ((Iterable<Map.Entry<String, JsonNode>>) root.path("cases")::fields).spliterator(), false)
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  @Test
  void fixturesDeclareSyntheticUnratifiedOriginAndTheAccountingSnapshot() {
    JsonNode meta = root.path("_meta");
    assertThat(meta.path("synthetic").asBoolean(false)).isTrue();
    assertThat(meta.path("ratified_contract").asBoolean(true)).isFalse();
    assertThat(meta.path("source").path("sha").asText()).isEqualTo(ACCOUNTING_SHA);
    assertThat(meta.path("source").path("files")).isNotEmpty();
    assertThat(meta.path("producer_gap").asText()).contains("offer_id", "credits_quantity");
  }

  @Test
  void everyBodyHasExactlyTheAccountingWireFields() {
    assertThat(cases).isNotEmpty();
    cases.forEach((name, fixture) -> assertThat(fieldNames(fixture.path("body")))
        .as("campos de %s", name)
        .isEqualTo(ACCOUNTING_FIELDS));
  }

  @Test
  void producibleCasesRespectAccountingTypesAndHostileOnesBreakOnlyTheirField() {
    cases.forEach((name, fixture) -> {
      List<String> violations = accountingViolations(fixture.path("body"));
      if (fixture.path("producible_by_accounting").asBoolean()) {
        assertThat(violations).as("%s debe ser una respuesta posible de Accounting", name).isEmpty();
      } else {
        assertThat(fixture.path("kind").asText()).as("kind de %s", name).isEqualTo("hostile");
        assertThat(violations).as("%s solo rompe su campo declarado", name)
            .containsExactly(fixture.path("invalid_field").asText());
      }
    });
  }

  @Test
  void completeCasesMatchEveryReservationLink() {
    assertThat(ofKind("complete")).isNotEmpty().allSatisfy(
        (name, fixture) -> assertThat(differingLinks(fixture.path("body"))).as("vínculos de %s", name).isEmpty());
  }

  @Test
  void partialCasesLeaveTheirMissingFieldsNullInsteadOfCopyingTheReservation() {
    assertThat(ofKind("partial")).isNotEmpty().allSatisfy((name, fixture) -> {
      Set<String> missing = new HashSet<>();
      fixture.path("missing").forEach(field -> missing.add(field.asText()));
      assertThat(missing).as("faltantes de %s", name).isNotEmpty();
      missing.forEach(field -> assertThat(fixture.path("body").get(field).isNull())
          .as("%s.%s ausente, no completado desde la reserva", name, field).isTrue());
      assertThat(differingLinks(fixture.path("body"))).as("vínculos de %s", name).isEqualTo(missing);
    });
  }

  @Test
  void foreignCasesDifferFromTheReservationInExactlyTheirDeclaredLink() {
    assertThat(ofKind("foreign")).isNotEmpty().allSatisfy(
        (name, fixture) -> assertThat(differingLinks(fixture.path("body")))
            .as("vínculo distinto de %s", name)
            .containsExactly(fixture.path("differs_in").asText()));
  }

  @Test
  void theCurrentProducerGapAndEveryMonetaryStateAreRepresented() {
    JsonNode today = cases.get("committed_without_purchase_reference").path("body");
    assertThat(today.get("offer_id").isNull()).isTrue();
    assertThat(today.get("credits_quantity").isNull()).isTrue();
    Set<String> statuses = cases.values().stream()
        .filter(fixture -> fixture.path("producible_by_accounting").asBoolean())
        .map(fixture -> fixture.path("body").path("status").asText())
        .collect(Collectors.toSet());
    assertThat(statuses).isEqualTo(STATUSES);
    assertThat(cases.get("prefixed_offer_pending_c1").path("pending_decision").asText()).isEqualTo("C1");
  }

  private static Map<String, JsonNode> ofKind(String kind) {
    return cases.entrySet().stream()
        .filter(entry -> kind.equals(entry.getValue().path("kind").asText()))
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  private static Set<String> fieldNames(JsonNode node) {
    Set<String> names = new HashSet<>();
    node.fieldNames().forEachRemaining(names::add);
    return names;
  }

  private static Set<String> differingLinks(JsonNode body) {
    return LINK_FIELDS.stream()
        .filter(field -> !reservation.path(field).equals(body.get(field)))
        .collect(Collectors.toSet());
  }

  /** Reglas de tipo y valor de CoinHoldStatusResponse/HoldPurchaseReference en el snapshot.
   * @param body cuerpo JSON del hold
   * @return campos que Accounting no podría producir así */
  private static List<String> accountingViolations(JsonNode body) {
    List<String> violations = new ArrayList<>();
    check(violations, "hold_id", isUuid(body.get("hold_id")));
    check(violations, "order_id", isNonBlankText(body.get("order_id")));
    check(violations, "order_type", isOneOf(body.get("order_type"), ORDER_TYPES));
    check(violations, "amount", body.get("amount").isNumber());
    check(violations, "status", isOneOf(body.get("status"), STATUSES));
    check(violations, "expires_at", isInstant(body.get("expires_at")));
    JsonNode reason = body.get("release_reason");
    check(violations, "release_reason", reason.isNull()
        || "RELEASED".equals(body.get("status").asText()) && isOneOf(reason, RELEASE_REASONS));
    // Accounting toma la organización de la cuenta dueña del hold; alumno y cohorte, del hold.
    check(violations, "organization_id", isNonBlankText(body.get("organization_id")));
    check(violations, "student_id", isNonBlankText(body.get("student_id")));
    check(violations, "course_id", isNonBlankText(body.get("course_id")));
    JsonNode offer = body.get("offer_id");
    check(violations, "offer_id", offer.isNull()
        || isNonBlankText(offer) && offer.asText().length() <= MAX_OFFER_ID_LENGTH);
    JsonNode credits = body.get("credits_quantity");
    check(violations, "credits_quantity", credits.isNull() || credits.isInt() && credits.intValue() > 0);
    return violations;
  }

  private static void check(List<String> violations, String field, boolean valid) {
    if (!valid) {
      violations.add(field);
    }
  }

  private static boolean isNonBlankText(JsonNode node) {
    return node != null && node.isTextual() && !node.asText().isBlank();
  }

  private static boolean isOneOf(JsonNode node, Set<String> values) {
    return node != null && node.isTextual() && values.contains(node.asText());
  }

  private static boolean isUuid(JsonNode node) {
    if (!isNonBlankText(node)) {
      return false;
    }
    try {
      return UUID.fromString(node.asText()).toString().equals(node.asText());
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static boolean isInstant(JsonNode node) {
    if (!isNonBlankText(node)) {
      return false;
    }
    try {
      Instant.parse(node.asText());
      return true;
    } catch (DateTimeParseException e) {
      return false;
    }
  }
}
