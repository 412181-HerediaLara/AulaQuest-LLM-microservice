package ar.edu.utn.frc.tup.piv.llm.application.inference;

import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.KEY;
import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.PAYLOAD;
import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.SCHEMA;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.FailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** Salida del proveedor que llega envuelta en un único bloque markdown. */
class InferenceReplyHandlerTest {
  private final InferenceTestDoubles.Budget budget = new InferenceTestDoubles.Budget();
  private final InferenceReplyHandler handler = new InferenceReplyHandler(budget, new ObjectMapper());

  private InferenceOperation close(String text) {
    return handler.close(InferenceOperation.accepted(KEY, "h", PAYLOAD).dispatched(), SCHEMA,
        InferenceTestDoubles.Model.reply(text));
  }

  @Test
  void aJsonCodeFenceCompletesWithTheCleanJson() {
    var done = close("```json\n{\"score\":80}\n```");

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(done.detail().output()).isEqualTo("{\"score\":80}");
    assertThat(budget.events).containsExactly("settle 0.015");
  }

  @Test
  void aCodeFenceWithoutLanguageAlsoCompletes() {
    var done = close("```\n{\"score\":81}\n```");

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(done.detail().output()).isEqualTo("{\"score\":81}");
  }

  @Test
  void aFencedOutputThatBreaksTheSchemaKeepsItsViolations() {
    var failed = close("```json\n{\"score\":120}\n```");

    assertThat(failed.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.SCHEMA_INVALID);
    assertThat(failed.detail().violations()).extracting(v -> v.pointer()).containsExactly("/score");
  }

  @Test
  void proseAroundTheFenceIsStillNotValidJson() {
    var failed = close("Aquí va el resultado:\n```json\n{\"score\":80}\n```");

    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.SCHEMA_INVALID);
    assertThat(failed.detail().violations()).extracting(v -> v.message())
        .containsExactly("output is not valid JSON");
  }

  @Test
  void twoFencesAreNotValidJson() {
    var reply = "```json\n{\"score\":80}\n```\n\n```json\n{\"score\":10}\n```";
    var failed = close(reply);

    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.SCHEMA_INVALID);
    assertThat(failed.detail().violations()).extracting(v -> v.message())
        .containsExactly("output is not valid JSON");
    assertThat(failed.detail().output()).isEqualTo(reply);
  }

  @Test
  void textAfterTheJsonInsideTheFenceIsNotValidJson() {
    var failed = close("```json\n{\"score\":80} y además texto\n```");

    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.SCHEMA_INVALID);
    assertThat(failed.detail().violations()).extracting(v -> v.message())
        .containsExactly("output is not valid JSON");
  }

  @Test
  void plainJsonWithoutAFenceIsCompletedExactlyAsBefore() {
    var plain = "  {\"score\":80}\n";
    var done = close(plain);

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(done.detail().output()).isEqualTo(plain);
  }

  @Test
  void aCopiedMetaSchemaKeyIsDroppedAndTheOutputCompletes() {
    var done = close("{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\",\"score\":23}");

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(done.detail().output()).isEqualTo("{\"score\":23}");
  }

  @Test
  void aCopiedMetaSchemaKeyInsideAFenceIsAlsoDropped() {
    var done = close("```json\n{\"$schema\":\"x\",\"score\":23}\n```");

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(done.detail().output()).isEqualTo("{\"score\":23}");
  }

  @Test
  void otherExtraKeysAreStillRejectedWithOriginalOutput() {
    var text = "{\"$schema\":\"x\",\"score\":23,\"extra\":1}";
    var failed = close(text);

    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.SCHEMA_INVALID);
    assertThat(failed.detail().violations()).extracting(v -> v.pointer())
        .contains("/$schema", "/extra");
    assertThat(failed.detail().output()).isEqualTo(text);
  }

  @Test
  void aSchemaThatDeclaresMetaSchemaKeepsItAsContent() {
    var schema = "{\"type\":\"object\",\"additionalProperties\":false,\"required\":[\"$schema\"],"
        + "\"properties\":{\"$schema\":{\"type\":\"string\"}}}";
    var text = "{\"$schema\":\"x\"}";
    var done = handler.close(InferenceOperation.accepted(KEY, "h", PAYLOAD).dispatched(), schema,
        InferenceTestDoubles.Model.reply(text));

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(done.detail().output()).isEqualTo(text);
  }

  @Test
  void aRequiredMetaSchemaWithoutPropertiesRemainsUnchanged() {
    var schema = "{\"type\":\"object\",\"required\":[\"$schema\"]}";
    var text = "{\"$schema\":\"dato\"}";
    var done = handler.close(InferenceOperation.accepted(KEY, "h", PAYLOAD).dispatched(), schema,
        InferenceTestDoubles.Model.reply(text));

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(done.detail().output()).isEqualTo(text);
  }

  @Test
  void anAllowedMetaSchemaRemainsUnchanged() {
    var schema = "{\"type\":\"object\"}";
    var text = "{\"$schema\":\"x\",\"a\":1}";
    var done = handler.close(InferenceOperation.accepted(KEY, "h", PAYLOAD).dispatched(), schema,
        InferenceTestDoubles.Model.reply(text));

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(done.detail().output()).isEqualTo(text);
  }

  @Test
  void aNonObjectOutputIsLeftToTheSchemaCheck() {
    var failed = close("[1]");

    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.SCHEMA_INVALID);
  }
}
