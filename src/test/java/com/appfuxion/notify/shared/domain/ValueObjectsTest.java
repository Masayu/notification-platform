package com.appfuxion.notify.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ValueObjectsTest {

    @Test
    void tenantIdRejectsUppercaseAndTooShort() {
        assertThatThrownBy(() -> TenantId.of("Acme")).isInstanceOf(InvalidValueException.class);
        assertThatThrownBy(() -> TenantId.of("ab")).isInstanceOf(InvalidValueException.class);
        assertThat(TenantId.of("acme-corp").value()).isEqualTo("acme-corp");
    }

    @Test
    void phoneNumberMustBeE164() {
        assertThat(PhoneNumber.of("+60123456789").e164()).isEqualTo("+60123456789");
        assertThatThrownBy(() -> PhoneNumber.of("0123")).isInstanceOf(InvalidValueException.class);
        assertThatThrownBy(() -> PhoneNumber.of("")).isInstanceOf(InvalidValueException.class);
    }

    @Test
    void emailAddressIsValidatedAndTrimmed() {
        assertThat(EmailAddress.of("  a@b.com ").value()).isEqualTo("a@b.com");
        assertThatThrownBy(() -> EmailAddress.of("not-an-email")).isInstanceOf(InvalidValueException.class);
        assertThatThrownBy(() -> EmailAddress.of(null)).isInstanceOf(InvalidValueException.class);
    }

    @Test
    void recipientIdMustBeNonBlankAndBounded() {
        assertThatThrownBy(() -> RecipientId.of("  ")).isInstanceOf(InvalidValueException.class);
        assertThatThrownBy(() -> RecipientId.of("x".repeat(129))).isInstanceOf(InvalidValueException.class);
        assertThat(RecipientId.of("r-1").value()).isEqualTo("r-1");
    }

    @Test
    void channelParsesCaseInsensitively() {
        assertThat(Channel.parse("sms")).isEqualTo(Channel.SMS);
        assertThatThrownBy(() -> Channel.parse("fax")).isInstanceOf(InvalidValueException.class);
    }
}
