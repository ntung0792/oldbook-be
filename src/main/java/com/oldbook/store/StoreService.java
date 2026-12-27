package com.oldbook.store;

import com.oldbook.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class StoreService {

	private final JdbcClient jdbc;
	private final StoreMode mode;

	StoreService(JdbcClient jdbc, StoreProperties properties) {
		this.jdbc = jdbc;
		this.mode = properties.mode();
	}

	public StoreSettings settings() {
		return jdbc.sql("SELECT * FROM store_setting")
				.query((row, number) -> new StoreSettings(mode,
						row.getString("name"),
						row.getString("phone"),
						row.getString("email"),
						row.getObject("delivery_fee", Integer.class),
						mode == StoreMode.DEMO ? BankDetails.DEMO
								: new BankDetails(row.getString("bank_name"), row.getString("bank_account_number"),
										row.getString("bank_account_holder"))))
				.single();
	}

	/** Replaces all settings. In demo mode the bank details cannot be changed, so they may be left out. */
	void save(String name, String phone, String email, Integer deliveryFee, BankDetails bank) {
		if (mode == StoreMode.DEMO && bank != null && !bank.equals(BankDetails.DEMO)) {
			throw new ApiException(HttpStatus.CONFLICT, "DEMO_BANK_DETAILS");
		}
		BankDetails saved = mode == StoreMode.DEMO || bank == null ? BankDetails.EMPTY : bank;
		jdbc.sql("""
				UPDATE store_setting SET name = :name, phone = :phone, email = :email, delivery_fee = :fee,
				    bank_name = :bank, bank_account_number = :number, bank_account_holder = :holder
				""")
				.param("name", name.strip())
				.param("phone", phone.strip())
				.param("email", textOrNull(email))
				.param("fee", deliveryFee)
				.param("bank", textOrNull(saved.bankName()))
				.param("number", textOrNull(saved.accountNumber()))
				.param("holder", textOrNull(saved.accountHolder()))
				.update();
	}

	private static String textOrNull(String text) {
		return text == null || text.isBlank() ? null : text.strip();
	}
}
