package com.oldbook.store;

import java.util.List;

/**
 * Everything about the store, including the bank details that only the owner and paying customers may see.
 *
 * @param deliveryFee the normal fee. The fee of an order comes from {@link #deliveryFeeFor}.
 * @param freeDeliveryFrom what the books must cost for free delivery. Missing without such an offer.
 */
public record StoreSettings(String name, String address, String phone, String email, Integer deliveryFee,
		Integer freeDeliveryFrom, BankDetails bank, String policies) {

	public boolean isCheckoutOpen() {
		return deliveryFee != null;
	}

	/** @param subtotal the price of the books. Only for a store with a fee. */
	public int deliveryFeeFor(long subtotal) {
		return freeDeliveryFromFor(subtotal) == null ? deliveryFee : 0;
	}

	/** The amount that makes the delivery free, or null when it is not the reason. */
	public Integer freeDeliveryFromFor(long subtotal) {
		boolean free = isCheckoutOpen() && deliveryFee > 0 && freeDeliveryFrom != null && subtotal >= freeDeliveryFrom;
		return free ? freeDeliveryFrom : null;
	}

	public List<PaymentMethod> paymentMethods() {
		return bank.isComplete() ? List.of(PaymentMethod.CASH_ON_DELIVERY, PaymentMethod.BANK_TRANSFER)
				: List.of(PaymentMethod.CASH_ON_DELIVERY);
	}
}
