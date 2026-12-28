package com.oldbook.order;

import com.oldbook.common.RandomCode;

final class OrderCode {

	private OrderCode() {
	}

	static String create() {
		return RandomCode.create(8);
	}
}
