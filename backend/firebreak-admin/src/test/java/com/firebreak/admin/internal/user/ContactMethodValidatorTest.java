package com.firebreak.admin.internal.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.ContactMethodType;
import com.firebreak.common.ValidationException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ContactMethodValidatorTest {

    private static ContactMethod phone(ContactMethodType t, String v) {
        return new ContactMethod(t, v, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"+14155550123", "+919812345678", "+442071838750", "+12345678", "+123456789012345"})
    void acceptsE164(String number) {
        assertThat(ContactMethodValidator.isE164(number)).isTrue();
        assertThatCode(() -> ContactMethodValidator.validate(List.of(phone(ContactMethodType.PHONE_SMS, number))))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"(415) 555-0123", "004415550123", "+0123", "+1234567890123456", "14155550123", "+1 415 555 0123",
            "+1415555012a", "+", "+1234567"})
    void rejectsEverythingElse(String number) {
        assertThat(ContactMethodValidator.isE164(number)).isFalse();
        assertThatThrownBy(() -> ContactMethodValidator.validate(List.of(phone(ContactMethodType.PHONE_VOICE, number))))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void allFourTypesAreAccepted() {
        assertThatCode(() -> ContactMethodValidator.validate(List.of(
                new ContactMethod(ContactMethodType.EMAIL, "pager@x.io", true),
                new ContactMethod(ContactMethodType.PHONE_SMS, "+14155550123", true),
                new ContactMethod(ContactMethodType.PHONE_VOICE, "+14155550123", true),
                new ContactMethod(ContactMethodType.SLACK, "U123ABC", true)))).doesNotThrowAnyException();
    }

    @Test
    void oneProgressiveEmailPrimaryAndOnePhonePrimaryAreFine() {
        assertThatCode(() -> ContactMethodValidator.validate(List.of(
                new ContactMethod(ContactMethodType.EMAIL, "a@x.io", true),
                new ContactMethod(ContactMethodType.PHONE_SMS, "+14155550123", true),
                new ContactMethod(ContactMethodType.EMAIL, "b@x.io", false)))).doesNotThrowAnyException();
    }

    @Test
    void twoPrimariesOfTheSameTypeAreRejected() {
        assertThatThrownBy(() -> ContactMethodValidator.validate(List.of(
                new ContactMethod(ContactMethodType.EMAIL, "a@x.io", true),
                new ContactMethod(ContactMethodType.EMAIL, "b@x.io", true))))
                .isInstanceOfSatisfying(ValidationException.class,
                        e -> assertThat(e.details()).anyMatch(d -> d.contains("primary")));
    }

    @Test
    void badEmailIsRejected() {
        assertThatThrownBy(() -> ContactMethodValidator.validate(List.of(
                new ContactMethod(ContactMethodType.EMAIL, "not-an-email", false)))).isInstanceOf(ValidationException.class);
    }

    @Test
    void emptyListIsAllowed() {
        assertThatCode(() -> ContactMethodValidator.validate(List.of())).doesNotThrowAnyException();
    }

    @Test
    void thereIsNoPushType() {
        assertThat(ContactMethodType.values()).extracting(Enum::name)
                .containsExactlyInAnyOrder("EMAIL", "PHONE_SMS", "PHONE_VOICE", "SLACK");
    }

    @Test
    void allProblemsAreReportedTogether() {
        assertThatThrownBy(() -> ContactMethodValidator.validate(List.of(
                phone(ContactMethodType.PHONE_SMS, "123"), new ContactMethod(ContactMethodType.EMAIL, "x", false))))
                .isInstanceOfSatisfying(ValidationException.class, e -> assertThat(e.details()).hasSize(2));
    }
}
