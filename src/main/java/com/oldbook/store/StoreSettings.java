package com.oldbook.store;

import java.util.List;

/** Everything about the store, including the bank details that only the owner and paying customers may see. */
public record StoreSettings(String name, String address, String phone, String email, Integer deliveryFee,
		BankDetails bank, String policies) {

	public boolean isCheckoutOpen() {
		return deliveryFee != null;
	}

	public List<PaymentMethod> paymentMethods() {
		return bank.isComplete() ? List.of(PaymentMethod.CASH_ON_DELIVERY, PaymentMethod.BANK_TRANSFER)
				: List.of(PaymentMethod.CASH_ON_DELIVERY);
	}
}
