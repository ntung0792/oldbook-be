package com.oldbook.store;

import java.sql.Types;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StoreService {

	private final JdbcClient jdbc;
	private final ApplicationEventPublisher events;

	StoreService(JdbcClient jdbc, ApplicationEventPublisher events) {
		this.jdbc = jdbc;
		this.events = events;
	}

	public StoreSettings settings() {
		return jdbc.sql("SELECT * FROM store_setting")
				.query((row, number) -> new StoreSettings(row.getString("name"),
						row.getString("address"),
						row.getString("phone"),
						row.getString("email"),
						row.getObject("delivery_fee", Integer.class),
						row.getObject("free_delivery_from", Integer.class),
						new BankDetails(row.getString("bank_name"), row.getString("bank_account_number"),
								row.getString("bank_account_holder"), row.getString("bank_qr_code")),
						row.getString("policies")))
				.single();
	}

	/**
	 * Replaces all settings. Without bank details, customers can only pay in cash.
	 *
	 * @param freeDeliveryFrom null keeps the saved amount, because older versions of the website do not send it. 0 removes
	 * it.
	 * @param policies null keeps the saved text, because older versions of the website do not send it. Blank removes it.
	 */
	@Transactional
	void save(String name, String address, String phone, String email, Integer deliveryFee,
			Integer freeDeliveryFrom, BankDetails bank, String policies) {
		BankDetails saved = bank == null ? BankDetails.EMPTY : bank;
		String qrCode = textOrNull(saved.qrCode());
		if (qrCode != null) {
			QrPicture.check(qrCode);
		}
		jdbc.sql("""
				UPDATE store_setting SET name = :name, address = :address, phone = :phone, email = :email,
				    delivery_fee = :fee,
				    free_delivery_from = nullif(coalesce(:freeFrom, free_delivery_from), 0),
				    bank_name = :bank, bank_account_number = :number, bank_account_holder = :holder,
				    bank_qr_code = :qrCode,
				    policies = CASE WHEN :keepPolicies THEN policies ELSE :policies END
				""")
				.param("name", name.strip())
				.param("address", textOrNull(address))
				.param("phone", phone.strip())
				.param("email", textOrNull(email))
				.param("fee", deliveryFee)
				.param("freeFrom", freeDeliveryFrom, Types.INTEGER)
				.param("bank", textOrNull(saved.bankName()))
				.param("number", textOrNull(saved.accountNumber()))
				.param("holder", textOrNull(saved.accountHolder()))
				.param("qrCode", qrCode)
				.param("keepPolicies", policies == null)
				.param("policies", textOrNull(policies))
				.update();
		events.publishEvent(new SettingsSaved());
	}

	private static String textOrNull(String text) {
		return text == null || text.isBlank() ? null : text.strip();
	}
}
