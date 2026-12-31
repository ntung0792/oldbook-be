package com.oldbook.chat;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AmountsTest {

	@Test
	void knowsAnAmountInEveryWayOfWriting() {
		assertThat(Amounts.unknown("Giá 50.000 ₫, 50.000đ, 50k, 50 nghìn đồng, 50 ngàn, 50,000 VND", "giá: 50.000 ₫")).isEmpty();
		assertThat(Amounts.unknown("Khoảng 1,5 triệu", "1.500.000 ₫")).isEmpty();
	}

	@Test
	void findsAmountsThatNobodyMentioned() {
		assertThat(Amounts.unknown("Chỉ 45.000 ₫ hoặc 40k, phí 30.000đ.", "50.000 ₫, phí 30.000 ₫"))
				.containsExactly(40_000L, 45_000L);
	}

	@Test
	void ignoresOtherNumbers() {
		assertThat(Amounts.unknown("Xuất bản năm 1988, còn 3 cuốn, 48 giờ, 2 đứa trẻ", "")).isEmpty();
	}
}
