package ar.edu.utn.frc.tup.piv.llm.adapter.out.market;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort.Claim;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort.Status;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort.Verification;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;

/** Strict decoder for the Accounting coin hold contract. */
final class AccountingHoldResponse {
  /** Purchase type supported by B8. */
  private static final String DIRECT_PURCHASE = "DIRECT_PURCHASE";
  /** Strict local decoder, isolated from application JSON policy. */
  private static final ObjectMapper JSON = new ObjectMapper()
      .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  private AccountingHoldResponse() { }

  static Verification verify(String body, Claim claim) {
    return toVerification(decode(body), claim);
  }

  private static Verification toVerification(HoldResponse hold, Claim claim) {
    Status status = hold == null ? null : status(hold.status());
    if (status == null || !hold.complete()) {
      return Verification.unverifiable();
    }
    if (!DIRECT_PURCHASE.equals(hold.orderType())) {
      return Verification.contradiction();
    }
    UUID organization = uuid(hold.organizationId());
    UUID cohort = uuid(hold.courseId());
    UUID student = uuid(hold.studentId());
    if (organization == null || cohort == null || student == null) {
      return Verification.unverifiable();
    }
    // Same hold, same order: keep the caller's spelling so only identity is compared.
    String holdId = claim.hold() != null && hold.holdId().equals(uuid(claim.hold())) ? claim.hold() : hold.holdId().toString();
    return new Verification(status, organization, cohort, student, order(hold.orderId(), claim.order()),
        hold.offerId(), hold.creditsQuantity(), holdId);
  }

  private static Status status(String value) {
    if (value == null) {
      return null;
    }
    return switch (value) {
      case "PENDING" -> Status.HELD;
      case "COMMITTED" -> Status.COMMITTED;
      case "RELEASED" -> Status.RELEASED;
      default -> null;
    };
  }

  private static String order(String reported, String claimed) {
    UUID left = uuid(reported);
    return left != null && left.equals(uuid(claimed)) ? claimed : reported;
  }

  static UUID uuid(String value) {
    try {
      UUID parsed = value == null ? null : UUID.fromString(value);
      return parsed != null && parsed.toString().equalsIgnoreCase(value) ? parsed : null;
    } catch (IllegalArgumentException invalid) {
      return null;
    }
  }

  // Fields of Accounting's CoinHoldStatusResponse that option B compares.
  private static HoldResponse decode(String body) {
    if (body == null) {
      return null;
    }
    try {
      JsonNode root = JSON.readTree(body);
      if (root == null || !root.isObject()) {
        return null;
      }
      JsonNode quantity = root.path("credits_quantity");
      return new HoldResponse(uuid(field(root, "hold_id")), field(root, "order_id"), field(root, "order_type"),
          field(root, "status"), field(root, "organization_id"), field(root, "student_id"), field(root, "course_id"),
          field(root, "offer_id"), quantity.isIntegralNumber() && quantity.canConvertToLong() && quantity.longValue() > 0
          ? quantity.longValue() : null);
    } catch (JsonProcessingException malformed) {
      return null;
    }
  }

  private static String field(JsonNode root, String name) {
    JsonNode value = root.path(name);
    return value.isTextual() && !value.textValue().isBlank() ? value.textValue() : null;
  }

  private record HoldResponse(UUID holdId, String orderId, String orderType, String status, String organizationId,
      String studentId, String courseId, String offerId, Long creditsQuantity) {

    /** @return true when every field option B compares is present */
    boolean complete() {
      return holdId != null && orderId != null && orderType != null && organizationId != null && studentId != null
          && courseId != null && offerId != null && creditsQuantity != null;
    }
  }
}
