package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AssistanceEnumsTest {
  @Test
  void parsesOnlyExactKnownValues() {
    assertThat(Assistance.parse("ASSISTED")).contains(Assistance.ASSISTED);
    assertThat(Assistance.parse(" AGENT ")).contains(Assistance.AGENT);
    assertThat(Assistance.parse("assisted")).isEmpty();
    assertThat(Assistance.parse("NONE")).isEmpty();
    assertThat(Assistance.parse(null)).isEmpty();
  }

  @Test
  void onlyAgentAllowsToolsAndOnlyNonSocraticAllowsCode() {
    assertThat(Assistance.AGENT.allowsTools()).isTrue();
    assertThat(Assistance.ASSISTED.allowsTools()).isFalse();
    assertThat(Assistance.ASSISTED.allowsCodeBlocks()).isTrue();
    assertThat(Assistance.SOCRATIC_TUTOR.allowsCodeBlocks()).isFalse();
  }

  @Test
  void hintStepDefaultsToTheIdea() {
    assertThat(HintStep.orDefault(null)).isEqualTo(HintStep.IDEA);
    assertThat(HintStep.orDefault(3)).isEqualTo(3);
    assertThat(HintStep.isValid(0)).isFalse();
    assertThat(HintStep.isValid(4)).isTrue();
    assertThat(HintStep.isValid(5)).isFalse();
  }

  @Test
  void findsFencedBlocksWithTheirLanguageAndLines() {
    String text = "a\n```Java\nint x;\n\nint y;\n```\nb\n```\nz\n```";
    var blocks = FencedCode.blocks(text);
    assertThat(blocks).hasSize(2);
    assertThat(blocks.get(0).language()).isEqualTo("java");
    assertThat(blocks.get(0).lines()).isEqualTo(2);
    assertThat(blocks.get(1).language()).isEmpty();
    assertThat(FencedCode.blocks(null)).isEmpty();
  }

  @Test
  void onlyAgentLeavesCodeShapedProseUntouched() {
    assertThat(Assistance.AGENT.hidesCodeShapedProse()).isFalse();
    assertThat(Assistance.ASSISTED.hidesCodeShapedProse()).isTrue();
    assertThat(Assistance.SOCRATIC_TUTOR.hidesCodeShapedProse()).isTrue();
  }
}
