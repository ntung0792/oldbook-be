package com.oldbook.order;

import com.oldbook.common.RandomCode;
import com.oldbook.store.StoreMode;

final class OrderCode {

	private OrderCode() {
	}

	static String create(StoreMode mode) {
		return (mode == StoreMode.DEMO ? "DEMO-" : "") + RandomCode.create(8);
	}
}
