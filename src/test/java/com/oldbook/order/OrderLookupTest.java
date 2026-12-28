package com.oldbook.order;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

import com.oldbook.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class OrderLookupTest extends OrderTestBase {

	private static final String PHONE = "0900000123";

	/** Codes had this prefix in stores that were installed in the former demo mode. */
	@Test
	void findsOlderOrdersWithAPrefixInTheCode() throws Exception {
		place(order(book("Nhà giả kim", 55000, 1), 1, 55000)).andExpect(status().isCreated());
		jdbc.sql("UPDATE orders SET code = 'DEMO-7KQ4M9XT'").update();
		lookup("demo-7kq4m9xt", PHONE).andExpect(status().isOk());
	}

	@Test
	void showsTheOrderWithPersonalDetailsPartlyHidden(CapturedOutput output) throws Exception {
		String code = placeOrder("BANK_TRANSFER");
		String answer = lookup(code, PHONE).andExpect(status().isOk())
				.andExpect(jsonPath("$.code").value(code))
				.andExpect(jsonPath("$.placedAt").isNotEmpty())
				.andExpect(jsonPath("$.status").value("NEW"))
				.andExpect(jsonPath("$.paymentStatus").value("UNPAID"))
				.andExpect(jsonPath("$.paymentMethod").value("BANK_TRANSFER"))
				.andExpect(jsonPath("$.items[0].title").value("Nhà giả kim"))
				.andExpect(jsonPath("$.subtotal").value(55000))
				.andExpect(jsonPath("$.deliveryFee").value(30000))
				.andExpect(jsonPath("$.total").value(85000))
				.andExpect(jsonPath("$.recipientName").value("N••••• T•• M••"))
				.andExpect(jsonPath("$.phone").value("•••• ••• 123"))
				.andExpect(jsonPath("$.address").value("••••••, Thành phố Hồ Chí Minh"))
				.andExpect(jsonPath("$.bank.accountHolder").value("NGUYEN THI MAU"))
				.andReturn().getResponse().getContentAsString();
		assertThat(answer).doesNotContain("Nguyễn", "Mẫu", PHONE, "Bến Thành", "Gọi trước");
		assertThat(output).contains("POST /api/orders/lookup 200").doesNotContain(PHONE, code);
	}

	@Test
	void showsTheShippingCodeButNeverTheEmailAddress() throws Exception {
		String code = placeOrder("CASH_ON_DELIVERY");
		lookup(code, PHONE).andExpect(jsonPath("$.shippingCode").isEmpty());
		jdbc.sql("UPDATE orders SET status = 'SHIPPED', email = 'khach@example.com', shipping_code = 'VD1', carrier = 'A'")
				.update();
		String answer = lookup(code, PHONE).andExpect(jsonPath("$.shippingCode").value("VD1"))
				.andExpect(jsonPath("$.carrier").value("A")).andReturn().getResponse().getContentAsString();
		assertThat(answer).doesNotContain("khach", "email");
	}

	@ParameterizedTest
	@ValueSource(strings = { "0900 000 123", "0900.000.123", "+84900000123", " +84 900 000 123 " })
	void acceptsEveryPhoneFormatAndSmallLetters(String phone) throws Exception {
		String code = placeOrder("CASH_ON_DELIVERY");
		lookup(" " + code.toLowerCase(Locale.ROOT) + " ", phone).andExpect(status().isOk());
	}

	@Test
	void findsAnOrderWhoseNameWasPastedWithSpecialSpaces() throws Exception {
		String code = code(place(order(book("A", 50000, 1), 1, 50000)
				.with("recipientName", "\"\u00a0Nguyễn\u00a0Mẫu\u00a0\"")));
		lookup(code, PHONE).andExpect(status().isOk()).andExpect(jsonPath("$.recipientName").value("N••••• M••"));
	}

	@Test
	void givesTheSameAnswerForEveryFailure() throws Exception {
		String code = placeOrder("CASH_ON_DELIVERY");
		for (String[] wrong : List.of(new String[] { code, "0900000124" }, new String[] { "AAAAAAAA", PHONE },
				new String[] { "AAAAAAAA", "0900000124" }, new String[] { code, "not a phone number" },
				new String[] { code, "." }, new String[] { "AAAAAAAA", "" })) {
			jdbc.sql("DELETE FROM attempt").update();
			lookup(wrong[0], wrong[1]).andExpect(status().isNotFound())
					.andExpect(content().json("{\"code\":\"NOT_FOUND\",\"fields\":[]}"));
		}
	}

	/** The link in an email contains only the code. */
	@Test
	void showsNothingAboutTheRecipientWithoutThePhoneNumber(CapturedOutput output) throws Exception {
		String code = placeOrder("BANK_TRANSFER");
		for (String phone : List.of("", ",\"phone\":null", ",\"phone\":\" \"")) {
			String answer = mvc.perform(post("/api/orders/lookup").with(csrf()).contentType(MediaType.APPLICATION_JSON)
							.content("{\"code\":\"%s\"%s}".formatted(code, phone)))
					.andExpect(status().isOk())
					.andExpect(jsonPath("$.code").value(code))
					.andExpect(jsonPath("$.items[0].title").value("Nhà giả kim"))
					.andExpect(jsonPath("$.total").value(85000))
					.andExpect(jsonPath("$.bank.accountHolder").value("NGUYEN THI MAU"))
					.andExpect(jsonPath("$.recipientName").isEmpty())
					.andExpect(jsonPath("$.phone").isEmpty())
					.andExpect(jsonPath("$.address").isEmpty())
					.andReturn().getResponse().getContentAsString();
			assertThat(answer).doesNotContain("•", "123", "Hồ Chí Minh", "Bến Thành");
		}
		assertThat(output).doesNotContain(code);
	}

	@Test
	void needsTheCode() throws Exception {
		lookup(" ", PHONE).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[?(@.field=='code')].code").value("REQUIRED"));
		assertThat(count("attempt")).isZero();
	}

	@Test
	void limitsGuessesWithoutAPhoneNumber() throws Exception {
		String code = placeOrder("CASH_ON_DELIVERY");
		for (int i = 0; i < 5; i++) {
			lookup("AAAAAAAA", "").andExpect(status().isNotFound());
		}
		lookup(code, "").andExpect(status().isTooManyRequests());
	}

	@Test
	void blocksAVisitorFor15MinutesAfterFiveFailures() throws Exception {
		String code = placeOrder("CASH_ON_DELIVERY");
		// Successful lookups do not count.
		for (int i = 0; i < 6; i++) {
			lookup(code, PHONE).andExpect(status().isOk());
		}
		for (int i = 0; i < 5; i++) {
			lookup("AAAAAAAA", PHONE).andExpect(status().isNotFound());
		}
		lookup(code, PHONE).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));
		mvc.perform(request(code, PHONE).with(visitor("203.0.113.9"))).andExpect(status().isOk());

		moveFailuresBack(14);
		lookup(code, PHONE).andExpect(status().isTooManyRequests());
		moveFailuresBack(1);
		lookup(code, PHONE).andExpect(status().isOk());
	}

	@Test
	void doesNotAllowMoreGuessesAtTheSameMoment() throws Exception {
		List<Integer> answers = together(12, i -> request("AAAAAAAA", PHONE));
		assertThat(Collections.frequency(answers, 404)).isEqualTo(5);
		assertThat(Collections.frequency(answers, 429)).isEqualTo(7);
	}

	@ParameterizedTest
	@CsvSource({ "BANK_TRANSFER, NEW, UNPAID, true", "BANK_TRANSFER, NEW, PAID, false",
			"BANK_TRANSFER, CONFIRMED, PAID, false", "BANK_TRANSFER, CANCELLED, UNPAID, false",
			"CASH_ON_DELIVERY, NEW, UNPAID, false" })
	void showsTheBankAccountOnlyWhileATransferIsExpected(String method, String status, String payment, boolean shown)
			throws Exception {
		String code = placeOrder(method);
		jdbc.sql("UPDATE orders SET status = :status, payment_status = :payment")
				.param("status", status).param("payment", payment).update();
		lookup(code, PHONE).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value(status))
				.andExpect(shown ? jsonPath("$.bank").isNotEmpty() : jsonPath("$.bank").isEmpty());
	}

	private String placeOrder(String method) throws Exception {
		return code(place(order(book("Nhà giả kim", 55000, 1), 1, 55000)
				.with("deliveryNote", "\"Gọi trước\"").with("paymentMethod", "\"" + method + "\"")));
	}

	private ResultActions lookup(String code, String phone) throws Exception {
		return mvc.perform(request(code, phone));
	}

	private static MockHttpServletRequestBuilder request(String code, String phone) {
		return post("/api/orders/lookup").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"%s\",\"phone\":\"%s\"}".formatted(code, phone));
	}

	private void moveFailuresBack(int minutes) {
		jdbc.sql("UPDATE attempt SET created_at = created_at - make_interval(mins => :minutes)")
				.param("minutes", minutes).update();
	}
}
