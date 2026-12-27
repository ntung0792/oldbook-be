package com.oldbook.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Province;
import com.oldbook.store.StoreMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class OrderInputTest {

	@ParameterizedTest
	@ValueSource(strings = { "0900000123", "0900 000 123", "0900.000.123", "+84900000123", "+84 900 000 123",
			"+84\u00a0900\u00a0000\u00a0123" })
	void storesPhoneNumbersInOneFormat(String entered) {
		assertThat(PhoneNumber.normalize(entered)).isEqualTo("0900000123").matches(PhoneNumber.PATTERN);
	}

	@ParameterizedTest
	@ValueSource(strings = { "0900 000", "09000001234", "0200000123", "84900000123", "+85900000123", "090000012a" })
	void refusesOtherNumbers(String entered) {
		assertThat(PhoneNumber.normalize(entered)).doesNotMatch(PhoneNumber.PATTERN);
	}

	@Test
	void createsCodesWithoutCharactersThatLookAlike() {
		String characters = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
		assertThat(characters).hasSize(31).doesNotContain("0", "O", "1", "I", "L");
		assertThat(OrderCode.create(StoreMode.DEMO)).matches("DEMO-[" + characters + "]{8}");
		assertThat(OrderCode.create(StoreMode.REAL)).matches("[" + characters + "]{8}");
	}

	@ParameterizedTest
	@CsvSource({ "Nguyễn Thị Mẫu, N••••• T•• M••", "A B, A• B•", "Ánh, Á••" })
	void hidesMostOfAName(String name, String hidden) {
		assertThat(FoundOrder.hideName(name)).isEqualTo(hidden);
	}

	@Test
	void knowsAllProvinces() {
		assertThat(Province.values()).hasSize(34);
	}
}
