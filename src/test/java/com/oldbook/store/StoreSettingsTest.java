package com.oldbook.store;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.List;

import javax.imageio.ImageIO;

import com.oldbook.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class StoreSettingsTest {

	static final String FULL_BANK = """
			{"bankName":"Ngân hàng A","accountNumber":"123 456","accountHolder":"NGUYEN VAN A"}""";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@BeforeEach
	void clear() {
		jdbc.sql("""
				UPDATE store_setting SET name = DEFAULT, address = NULL, phone = NULL, email = NULL, delivery_fee = NULL,
				    free_delivery_from = DEFAULT,
				    bank_name = NULL, bank_account_number = NULL, bank_account_holder = NULL,
				    bank_qr_code = NULL, policies = NULL
				""").update();
	}

	@Test
	void offersBankTransferOnlyWithAllThreeDetails() throws Exception {
		store().andExpect(jsonPath("$.paymentMethods.length()").value(1))
				.andExpect(jsonPath("$.paymentMethods[0]").value("CASH_ON_DELIVERY"));

		save("0", FULL_BANK.replace("123 456", "  ")).andExpect(status().isOk());
		store().andExpect(jsonPath("$.paymentMethods.length()").value(1));

		save("0", FULL_BANK).andExpect(status().isOk())
				.andExpect(jsonPath("$.bank.accountHolder").value("NGUYEN VAN A"));
		store().andExpect(jsonPath("$.paymentMethods[1]").value("BANK_TRANSFER"));
	}

	@Test
	void keepsCheckoutClosedUntilAFeeIsSet() throws Exception {
		store().andExpect(jsonPath("$.name").value("Tiệm Sách Cũ"))
				.andExpect(jsonPath("$.deliveryFee").isEmpty())
				.andExpect(jsonPath("$.checkoutOpen").value(false))
				.andExpect(jsonPath("$.emailsOn").value(false))
				.andExpect(jsonPath("$.chatOn").value(false));
		save("0", "null").andExpect(status().isOk());
		store().andExpect(jsonPath("$.deliveryFee").value(0)).andExpect(jsonPath("$.checkoutOpen").value(true));
		save("null", "null").andExpect(status().isOk());
		store().andExpect(jsonPath("$.checkoutOpen").value(false));
	}

	@Test
	void savesFromWhichAmountDeliveryIsFree() throws Exception {
		settings().andExpect(jsonPath("$.freeDeliveryFrom").value(500000));
		save("30000,\"freeDeliveryFrom\":400000", "null").andExpect(status().isOk())
				.andExpect(jsonPath("$.freeDeliveryFrom").value(400000));
		// An older website does not send it.
		save("30000", "null").andExpect(jsonPath("$.freeDeliveryFrom").value(400000));
		save("30000,\"freeDeliveryFrom\":0", "null").andExpect(jsonPath("$.freeDeliveryFrom").isEmpty());
		save("30000", "null").andExpect(jsonPath("$.freeDeliveryFrom").isEmpty());
		save("30000,\"freeDeliveryFrom\":100000001", "null").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("freeDeliveryFrom"));
	}

	@Test
	void showsVisitorsTheContactDetailsButNotTheBankDetails() throws Exception {
		save("30000", FULL_BANK).andExpect(status().isOk());
		String answer = store().andExpect(jsonPath("$.name").value("Tiệm A"))
				.andExpect(jsonPath("$.address").value("12 Đường Mẫu, Hà Nội"))
				.andExpect(jsonPath("$.phone").value("0900 000 000"))
				.andExpect(jsonPath("$.email").value("a@example.com"))
				.andReturn().getResponse().getContentAsString();
		assertThat(answer).doesNotContain("bankName", "account", "NGUYEN VAN A");
	}

	@Test
	void worksWithoutAnAddressAndRefusesALongOne() throws Exception {
		String input = "{\"name\":\"A\",\"phone\":\"0900 000 000\",\"address\":\"%s\"}";
		saveAs(input.formatted(" ")).andExpect(status().isOk());
		store().andExpect(jsonPath("$.address").isEmpty());
		saveAs(input.formatted("a".repeat(201))).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("address"))
				.andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
	}

	@Test
	void publishesChangesAndRemovesThePolicies() throws Exception {
		store().andExpect(jsonPath("$.policies").isEmpty());
		savePolicies(" Đổi trả:\\ntrong 3 ngày. ").andExpect(status().isOk())
				.andExpect(jsonPath("$.policies").value("Đổi trả:\ntrong 3 ngày."));
		store().andExpect(jsonPath("$.policies").value("Đổi trả:\ntrong 3 ngày."));
		savePolicies("Không đổi trả.").andExpect(status().isOk());
		store().andExpect(jsonPath("$.policies").value("Không đổi trả."));
		savePolicies(" ").andExpect(status().isOk());
		store().andExpect(jsonPath("$.policies").isEmpty());
	}

	@Test
	void keepsThePoliciesWhenAnOlderWebsiteDoesNotSendThem() throws Exception {
		savePolicies("Không đổi trả.").andExpect(status().isOk());
		save("30000", FULL_BANK).andExpect(status().isOk()).andExpect(jsonPath("$.policies").value("Không đổi trả."));
		settings().andExpect(jsonPath("$.policies").value("Không đổi trả."));
	}

	@Test
	void refusesPoliciesThatAreTooLong() throws Exception {
		savePolicies("a".repeat(6000)).andExpect(status().isOk());
		savePolicies("b".repeat(6001)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("policies"))
				.andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
		settings().andExpect(jsonPath("$.policies").value("a".repeat(6000)));
	}

	@Test
	void savesReplacesAndRemovesTheQrCode() throws Exception {
		saveQrCode(png(20, 20)).andExpect(status().isOk()).andExpect(jsonPath("$.bank.qrCode").value(png(20, 20)));
		saveQrCode(png(30, 30)).andExpect(status().isOk());
		settings().andExpect(jsonPath("$.bank.qrCode").value(png(30, 30)));
		assertThat(store().andReturn().getResponse().getContentAsString()).doesNotContain("qrCode", "data:image");
		saveQrCode("").andExpect(status().isOk());
		settings().andExpect(jsonPath("$.bank.qrCode").isEmpty());
	}

	@Test
	void refusesAQrCodeThatIsNotASmallPicture() throws Exception {
		String good = png(20, 20);
		for (String bad : List.of("https://example.com/qr.png", good.replace("png", "svg+xml"), "data:image/png;base64,%%%",
				"data:image/png;base64,", "data:image/png;base64,aGVsbG8=", good.substring(0, good.length() / 2),
				png(1001, 20))) {
			saveQrCode(bad).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.fields[0].field").value("bank.qrCode"))
					.andExpect(jsonPath("$.fields[0].code").value("INVALID"));
		}
		saveQrCode("a".repeat(400_001)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
		settings().andExpect(jsonPath("$.bank.qrCode").isEmpty());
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
						{"name":" Tiệm A ","address":" 12 Đường Mẫu, Hà Nội ","phone":"0900 000 000",
						"email":"a@example.com","deliveryFee":%s,"bank":%s}"""
						.formatted(fee, bank)));
	}

	ResultActions saveQrCode(String picture) throws Exception {
		return save("0", "{\"qrCode\":\"" + picture + "\"}");
	}

	ResultActions savePolicies(String policies) throws Exception {
		return saveAs("{\"name\":\"A\",\"phone\":\"0900 000 000\",\"policies\":\"" + policies + "\"}");
	}

	static String png(int width, int height) throws IOException {
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", file);
		return "data:image/png;base64," + Base64.getEncoder().encodeToString(file.toByteArray());
	}

	ResultActions saveAs(String input) throws Exception {
		return mvc.perform(put("/api/admin/settings").with(user("owner").roles("OWNER")).with(csrf())
				.contentType(MediaType.APPLICATION_JSON).content(input));
	}
}
