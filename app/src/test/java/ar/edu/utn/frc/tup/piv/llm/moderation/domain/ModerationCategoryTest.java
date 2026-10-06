package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/** El mapeo de §6.2 del contrato: lo que dice cada proveedor se publica con las siete categorías públicas. */
class ModerationCategoryTest {

    @ParameterizedTest
    @CsvSource({
        "HARASSMENT, HARASSMENT",
        "HARASSMENT_THREATENING, THREAT",
        "HATE, OFFENSIVE",
        "HATE_THREATENING, THREAT",
        "VIOLENCE, VIOLENCE",
        "VIOLENCE_GRAPHIC, VIOLENCE",
        "SEXUAL, SEXUAL",
        "SEXUAL_MINORS, SEXUAL",
        "SELF-HARM, SELF_HARM",
        "SELF-HARM_INTENT, SELF_HARM",
        "SELF-HARM_INSTRUCTIONS, SELF_HARM",
        "ILLICIT, OTHER",
        "ILLICIT_VIOLENT, OTHER"
    })
    void mapsOmniCategories(String raw, ModerationCategory expected) {
        assertThat(ModerationCategory.fromProvider(raw)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "INSULT, OFFENSIVE",
        "HATE, OFFENSIVE",
        "HARASSMENT, HARASSMENT",
        "DOXXING, HARASSMENT",
        "THREAT, THREAT",
        "COERCION, THREAT",
        "SEXUAL, SEXUAL",
        "SELF_HARM, SELF_HARM",
        "OTHER, OTHER"
    })
    void mapsSafeguardCategories(String raw, ModerationCategory expected) {
        assertThat(ModerationCategory.fromProvider(raw)).isEqualTo(expected);
    }

    /** The classifiers of the demo profile already speak the public names: they map to themselves. */
    @ParameterizedTest
    @CsvSource({"OFFENSIVE, OFFENSIVE", "HARASSMENT, HARASSMENT", "THREAT, THREAT", "SEXUAL, SEXUAL",
        "VIOLENCE, VIOLENCE", "SELF_HARM, SELF_HARM", "OTHER, OTHER"})
    void publicNamesMapToThemselves(String raw, ModerationCategory expected) {
        assertThat(ModerationCategory.fromProvider(raw)).isEqualTo(expected);
    }

    /** A provider word we do not know must not invent a category: it is OTHER. */
    @Test
    void unknownBlankOrNullIsOther() {
        assertThat(ModerationCategory.fromProvider("something-new")).isEqualTo(ModerationCategory.OTHER);
        assertThat(ModerationCategory.fromProvider(" ")).isEqualTo(ModerationCategory.OTHER);
        assertThat(ModerationCategory.fromProvider(null)).isEqualTo(ModerationCategory.OTHER);
    }

    @Test
    void ignoresCaseAndSeparators() {
        assertThat(ModerationCategory.fromProvider("self harm")).isEqualTo(ModerationCategory.SELF_HARM);
        assertThat(ModerationCategory.fromProvider("harassment/threatening")).isEqualTo(ModerationCategory.THREAT);
    }
}
