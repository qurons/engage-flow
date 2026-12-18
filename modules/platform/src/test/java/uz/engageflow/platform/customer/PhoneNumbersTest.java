package uz.engageflow.platform.customer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PhoneNumbersTest {

    @Test
    void normalizesUzbekNumbersInCommonFormats() {
        assertThat(PhoneNumbers.toE164("+998 90 123 45 67", "UZ")).hasValue("+998901234567");
        assertThat(PhoneNumbers.toE164("998901234567", "UZ")).hasValue("+998901234567");
    }

    @Test
    void readsNationalNumbersInOrganizationCountry() {
        assertThat(PhoneNumbers.toE164("90 123 45 67", "UZ")).hasValue("+998901234567");
        assertThat(PhoneNumbers.toE164("(90) 123-45-67", "UZ")).hasValue("+998901234567");
    }

    @Test
    void keepsForeignNumbersWithCountryCode() {
        assertThat(PhoneNumbers.toE164("+7 701 123 4567", "UZ")).hasValue("+77011234567");
    }

    @Test
    void rejectsGarbage() {
        assertThat(PhoneNumbers.toE164("hello", "UZ")).isEmpty();
        assertThat(PhoneNumbers.toE164("123", "UZ")).isEmpty();
        assertThat(PhoneNumbers.toE164(null, "UZ")).isEmpty();
    }
}
