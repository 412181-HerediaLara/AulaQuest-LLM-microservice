package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** One fingerprint for the whole moderator: the decision service and the re-moderation worker must agree on it. */
class ContentHashTest {

    @Test
    void sha256MatchesTheKnownVector() {
        assertThat(ContentHash.sha256("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void nullTextHashesToEmptyNeverToTheText() {
        assertThat(ContentHash.sha256(null)).isEmpty();
    }

    @Test
    void onlyA64CharLowercaseHexIsRecognisedAsSha256() {
        assertThat(ContentHash.isSha256(ContentHash.sha256("hola"))).isTrue();
        assertThat(ContentHash.isSha256("1a2b3c4d")).as("v1.1 hashCode, 8 chars").isFalse();
        assertThat(ContentHash.isSha256("")).isFalse();
        assertThat(ContentHash.isSha256(null)).isFalse();
        assertThat(ContentHash.isSha256("z".repeat(64))).as("not hex").isFalse();
        assertThat(ContentHash.isSha256(ContentHash.sha256("hola").toUpperCase())).as("upper case").isFalse();
    }
}
