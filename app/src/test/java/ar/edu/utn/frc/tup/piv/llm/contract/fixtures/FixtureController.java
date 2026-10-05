package ar.edu.utn.frc.tup.piv.llm.contract.fixtures;

import ar.edu.utn.frc.tup.piv.llm.contract.fixtures.domain.FixtureDomainModel;
import ar.edu.utn.frc.tup.piv.llm.contract.fixtures.moderation.infrastructure.persistence.FixturePersistenceEntity;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Fake controller for the analyzer unit test.
 *
 * <p>Deliberately NOT annotated with {@code @RestController}: it is fed to the analyzer directly,
 * and keeping it out of the component scan prevents {@code @SpringBootTest} tests from picking it
 * up. The handler mapping annotations are real, which is all the analyzer reads.
 */
public class FixtureController {

  /** Valid: annotated request and response. */
  @PostMapping("/fixture/annotated")
  public FixtureAnnotatedResponse createAnnotated(@RequestBody FixtureAnnotatedRequest body) {
    return new FixtureAnnotatedResponse(body.someField(), body.id());
  }

  /** Broken: unannotated request and response. */
  @PostMapping("/fixture/unannotated")
  public ResponseEntity<FixtureUnannotatedResponse> createUnannotated(
      @RequestBody FixtureUnannotatedRequest body) {
    return ResponseEntity.ok(new FixtureUnannotatedResponse(body.someField(), body.id()));
  }

  /** Broken: nested DTO inside a list. */
  @GetMapping("/fixture/list")
  public List<FixtureUnannotatedResponse> list() {
    return List.of();
  }

  /** Broken: nested DTO as a map value. */
  @GetMapping("/fixture/map")
  public Map<String, FixtureUnannotatedResponse> map() {
    return Map.of();
  }

  /** Broken: internal domain type leaks to the wire. */
  @GetMapping("/fixture/domain")
  public FixtureDomainModel domain() {
    return new FixtureDomainModel("x", "1");
  }

  /** Broken: camelCase query parameter. */
  @GetMapping("/fixture/query")
  public FixtureAnnotatedResponse query(@RequestParam(required = false) String someCamelParam) {
    return new FixtureAnnotatedResponse(someCamelParam, "1");
  }

  /** Exempt: SCREAMING_SNAKE data keys, frozen challengeContext and a dynamic map. */
  @GetMapping("/fixture/exempt")
  public FixtureExemptions exempt() {
    return new FixtureExemptions("A", "B", "{}", Map.of());
  }

  /** Broken: persistence type outside {@code adapter.out.persistence} leaks to the wire. */
  @GetMapping("/fixture/persistence")
  public FixturePersistenceEntity persistence() {
    return new FixturePersistenceEntity("1");
  }

  /** Broken: {@code @JsonNaming} hides the wire names instead of declaring @JsonProperty. */
  @GetMapping("/fixture/json-naming")
  public FixtureJsonNaming jsonNaming() {
    return new FixtureJsonNaming("x", "1");
  }

  /** Valid: the camelCase validation getter carries {@code @JsonIgnore}. */
  @PostMapping("/fixture/ignored-getter")
  public FixtureAnnotatedResponse ignoredGetter(@RequestBody FixtureIgnoredGetterRequest body) {
    return new FixtureAnnotatedResponse(body.someField(), "1");
  }

  /** Broken: the camelCase validation getter is exposed by Jackson. */
  @PostMapping("/fixture/exposed-getter")
  public FixtureAnnotatedResponse exposedGetter(@RequestBody FixtureExposedGetterRequest body) {
    return new FixtureAnnotatedResponse(body.someField(), "1");
  }

  /** Broken: SCREAMING_SNAKE property that is not a rubric dimension key. */
  @PostMapping("/fixture/uppercase")
  public FixtureAnnotatedResponse uppercase(@RequestBody FixtureUppercaseRequest body) {
    return new FixtureAnnotatedResponse(body.clientId(), "1");
  }
}
