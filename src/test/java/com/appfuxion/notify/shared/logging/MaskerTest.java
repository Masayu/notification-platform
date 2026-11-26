package com.appfuxion.notify.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MaskerTest {

    @Test
    void phoneKeepsCountryPrefixAndLastTwoDigits() {
        assertThat(Masker.maskPhone("+60123456789")).isEqualTo("+60*******89");
    }

    @Test
    void emailKeepsFirstLetterOfLocalAndDomainLabel() {
        assertThat(Masker.maskEmail("masayu@yahoo.com")).isEqualTo("m***@y***.com");
    }

    @Test
    void nullOrBlankIsFullyMasked() {
        assertThat(Masker.maskEmail(null)).isEqualTo("***");
        assertThat(Masker.maskPhone("")).isEqualTo("***");
        assertThat(Masker.maskAny(null)).isEqualTo("***");
    }

    @Test
    void maskAnyDetectsEmailAndPhone() {
        assertThat(Masker.maskAny("a@b.com")).isEqualTo("a***@b***.com");
        assertThat(Masker.maskAny("+60123456789")).isEqualTo("+60*******89");
        assertThat(Masker.maskAny("device-token-xyz")).isEqualTo("de***yz");
    }
}
