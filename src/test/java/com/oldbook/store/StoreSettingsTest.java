package com.oldbook.store;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.oldbook.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

class StoreSettingsTest {

	static final String FULL_BANK = """
			{"bankName":"Ngân hàng A","accountNumber":"123 456","accountHolder":"NGUYEN VAN A"}""";

	@Nested
	@IntegrationTest
	class InDemoMode extends Shared {

		@Test
		void alwaysUsesTheFakeAccount() throws Exception {
			save("30000", FULL_BANK).andExpect(status().isConflict())
					.andExpect(jsonPath("$.code").value("DEMO_BANK_DETAILS"));
			// Even details that reach the database in another way are never shown.
			jdbc.sql("UPDATE store_setting SET bank_name = 'x', bank_account_number = '1', bank_account_holder = 'y'")
					.update();
			settings().andExpect(jsonPath("$.bank.bankName").value("Ngân hàng Demo"))
					.andExpect(jsonPath("$.bank.accountNumber").value("0000 0000 0000"))
					.andExpect(jsonPath("$.bank.accountHolder").value("TAI KHOAN GIA"));
			store().andExpect(jsonPath("$.mode").value("DEMO"))
					.andExpect(jsonPath("$.paymentMethods.length()").value(2));
		}

		@Test
		void savesTheOtherSettings() throws Exception {
			save("30000", "null").andExpect(status().isOk()).andExpect(jsonPath("$.deliveryFee").value(30000));
			String demo = """
					{"bankName":"Ngân hàng Demo","accountNumber":"0000 0000 0000","accountHolder":"TAI KHOAN GIA"}""";
			save("25000", demo).andExpect(status().isOk()).andExpect(jsonPath("$.deliveryFee").value(25000));
		}
	}

	@Nested
	@IntegrationTest
	@TestPropertySource(properties = "STORE_MODE=real")
	class InRealMode extends Shared {

		@Test
		void offersBankTransferOnlyWithAllThreeDetails() throws Exception {
			store().andExpect(jsonPath("$.mode").value("REAL"))
					.andExpect(jsonPath("$.paymentMethods.length()").value(1))
					.andExpect(jsonPath("$.paymentMethods[0]").value("CASH_ON_DELIVERY"));

			save("0", FULL_BANK.replace("123 456", "  ")).andExpect(status().isOk());
			store().andExpect(jsonPath("$.paymentMethods.length()").value(1));

			save("0", FULL_BANK).andExpect(status().isOk())
					.andExpect(jsonPath("$.bank.accountHolder").value("NGUYEN VAN A"));
			store().andExpect(jsonPath("$.paymentMethods[1]").value("BANK_TRANSFER"));
		}
	}

	abstract static class Shared {

		@Autowired
		MockMvc mvc;

		@Autowired
		JdbcClient jdbc;

		@BeforeEach
		void clear() {
			jdbc.sql("""
					UPDATE store_setting SET name = DEFAULT, phone = NULL, email = NULL, delivery_fee = NULL,
					    bank_name = NULL, bank_account_number = NULL, bank_account_holder = NULL
					""").update();
		}

		@Test
		void keepsCheckoutClosedUntilAFeeIsSet() throws Exception {
			store().andExpect(jsonPath("$.name").value("Tiệm Sách Cũ"))
					.andExpect(jsonPath("$.deliveryFee").isEmpty())
					.andExpect(jsonPath("$.checkoutOpen").value(false));
			save("0", "null").andExpect(status().isOk());
			store().andExpect(jsonPath("$.deliveryFee").value(0)).andExpect(jsonPath("$.checkoutOpen").value(true));
			save("null", "null").andExpect(status().isOk());
			store().andExpect(jsonPath("$.checkoutOpen").value(false));
		}

		@Test
		void showsVisitorsTheContactDetailsButNotTheBankDetails() throws Exception {
			save("30000", "null").andExpect(status().isOk());
			String answer = store().andExpect(jsonPath("$.name").value("Tiệm A"))
					.andExpect(jsonPath("$.phone").value("0900 000 000"))
					.andExpect(jsonPath("$.email").value("a@example.com"))
					.andReturn().getResponse().getContentAsString();
			assertThat(answer).doesNotContain("bankName", "account", "GIA");
		}

		@Test
		void isForTheOwnerOnly() throws Exception {
			mvc.perform(get("/api/admin/settings")).andExpect(status().isUnauthorized());
			mvc.perform(put("/api/admin/settings").with(csrf())).andExpect(status().isUnauthorized());
		}

		@ParameterizedTest
		@CsvSource({ "-1,RANGE", "10000001,RANGE" })
		void refusesAFeeOutOfRange(String fee, String code) throws Exception {
			save(fee, "null").andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.fields[0].field").value("deliveryFee"))
					.andExpect(jsonPath("$.fields[0].code").value(code));
		}

		@Test
		void refusesAFeeThatIsNotAWholeNumber() throws Exception {
			save("30000.5", "null").andExpect(status().isBadRequest())
					.andExpect(content().json("{\"code\":\"INVALID_INPUT\"}"));
			settings().andExpect(jsonPath("$.deliveryFee").isEmpty());
		}

		@Test
		void namesEveryInvalidField() throws Exception {
			mvc.perform(put("/api/admin/settings").with(user("owner").roles("OWNER")).with(csrf())
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
							{"name":" ","phone":"call me","email":"none","bank":{"accountNumber":"1;2"}}"""))
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.fields[?(@.field=='name')].code").value("REQUIRED"))
					.andExpect(jsonPath("$.fields[?(@.field=='phone')].code").value("INVALID"))
					.andExpect(jsonPath("$.fields[?(@.field=='email')].code").value("INVALID"))
					.andExpect(jsonPath("$.fields[?(@.field=='bank.accountNumber')].code").value("INVALID"));
		}

		ResultActions store() throws Exception {
			return mvc.perform(get("/api/store")).andExpect(status().isOk());
		}

		ResultActions settings() throws Exception {
			return mvc.perform(get("/api/admin/settings").with(user("owner").roles("OWNER"))).andExpect(status().isOk());
		}

		ResultActions save(String fee, String bank) throws Exception {
			return mvc.perform(put("/api/admin/settings").with(user("owner").roles("OWNER")).with(csrf())
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
							{"name":" Tiệm A ","phone":"0900 000 000","email":"a@example.com","deliveryFee":%s,"bank":%s}"""
							.formatted(fee, bank)));
		}
	}
}
