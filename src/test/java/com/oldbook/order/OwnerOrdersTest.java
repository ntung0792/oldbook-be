package com.oldbook.order;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import com.oldbook.IntegrationTest;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class OwnerOrdersTest extends OrderTestBase {

	private static final String CASH = "CASH_ON_DELIVERY";
	private static final String BANK = "BANK_TRANSFER";
	private static final List<String> STATUSES = List.of("NEW", "CONFIRMED", "SHIPPED", "COMPLETED", "CANCELLED");

	// Changing the status

	/** Every state an order can be in, with every status it could be asked to change to. */
	static Stream<Arguments> statusChanges() {
		Set<String> steps = Set.of("NEW>CONFIRMED", "CONFIRMED>SHIPPED", "SHIPPED>COMPLETED",
				"NEW>CANCELLED", "CONFIRMED>CANCELLED", "SHIPPED>CANCELLED");
		Set<String> unpaidRefused = Set.of(BANK + " NEW>CONFIRMED", CASH + " SHIPPED>COMPLETED");
		List<Arguments> all = new ArrayList<>();
		for (State state : states()) {
			for (String to : STATUSES) {
				String step = state.status() + ">" + to;
				String error = !steps.contains(step) ? "CHANGE_NOT_ALLOWED"
						: state.payment().equals("UNPAID") && unpaidRefused.contains(state.method() + " " + step)
								? "PAYMENT_REQUIRED"
								: null;
				all.add(Arguments.of(state, to, error));
			}
		}
		return all.stream();
	}

	@ParameterizedTest
	@MethodSource("statusChanges")
	void allowsOnlyTheApprovedStatusChanges(State state, String to, String error) throws Exception {
		long book = book("A", 50000, 5);
		String code = placeOrder(book, 2, state);
		ResultActions answer = changeStatus(code, 0, to, true);
		if (error == null) {
			boolean returned = to.equals("CANCELLED");
			answer.andExpect(status().isOk())
					.andExpect(jsonPath("$.status").value(to))
					.andExpect(jsonPath("$.paymentStatus").value(state.payment()))
					.andExpect(jsonPath("$.version").value(1))
					.andExpect(jsonPath("$.events[*].type").value(contains(to, "PLACED")));
			assertState(code, to, state.payment(), 2);
			assertThat(quantity(book)).isEqualTo(returned ? 5 : 3);
		}
		else {
			answer.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(error));
			assertState(code, state.status(), state.payment(), 1);
			assertThat(quantity(book)).isEqualTo(3);
		}
	}

	@Test
	void returnsAllCopiesOfEveryBookWhenCancelledBeforeShipping() throws Exception {
		long first = book("A", 50000, 1);
		long second = book("B", 40000, 4);
		String code = code(place(order(first, 1, 50000, second, 3, 40000)));
		assertThat(quantity(first)).isZero();
		// The owner's choice does not matter here.
		changeStatus(code, 0, "CANCELLED", false).andExpect(status().isOk());
		assertThat(quantity(first)).isEqualTo(1);
		assertThat(quantity(second)).isEqualTo(4);
	}

	@Test
	void processesAnOrderWhoseBookWasDeleted() throws Exception {
		long deleted = book("A", 50000, 1);
		long kept = book("B", 40000, 4);
		String cancelled = code(place(order(deleted, 1, 50000, kept, 3, 40000)));
		String before = send("GET", "/" + cancelled, null).andReturn().getResponse().getContentAsString();
		mvc.perform(MockMvcRequestBuilders.post("/api/admin/books/deletion").with(user("owner").roles("OWNER"))
				.with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[%d]}".formatted(deleted)))
				.andExpect(status().isNoContent());

		assertThat(send("GET", "/" + cancelled, null).andReturn().getResponse().getContentAsString()).isEqualTo(before);
		lookup(cancelled, "0900000123").andExpect(status().isOk()).andExpect(jsonPath("$.items").value(hasSize(2)));
		place(order(deleted, 1, 50000)).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("BOOK_UNAVAILABLE"));
		changeStatus(cancelled, 0, "CANCELLED", null).andExpect(status().isOk());
		assertThat(quantity(kept)).isEqualTo(4);
	}

	@Test
	void needsAReasonToCancelAndShowsItToTheCustomer() throws Exception {
		long book = book("A", 50000, 5);
		String code = placeOrder(book, 2, new State(CASH, "NEW", "UNPAID"));
		for (String value : List.of("", ",\"cancelReason\":null", ",\"cancelReason\":\" \\n \"")) {
			cancel(code, value).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.fields[0].field").value("cancelReason"))
					.andExpect(jsonPath("$.fields[0].code").value("REQUIRED"));
		}
		cancel(code, ",\"cancelReason\":\"" + "a".repeat(301) + "\"").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
		send("PUT", "/" + code + "/status", "{\"version\":0,\"status\":\"CONFIRMED\",\"cancelReason\":\"Hết sách\"}")
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields[0].field").value("cancelReason"))
				.andExpect(jsonPath("$.fields[0].code").value("INVALID"));
		assertState(code, "NEW", "UNPAID", 1);
		assertThat(quantity(book)).isEqualTo(3);

		cancel(code, ",\"cancelReason\":\" Sách bị hỏng \"").andExpect(status().isOk())
				.andExpect(jsonPath("$.cancelReason").value("Sách bị hỏng"));
		lookup(code, "0900000123").andExpect(jsonPath("$.cancelReason").value("Sách bị hỏng"));
	}

	private ResultActions cancel(String code, String reason) throws Exception {
		return send("PUT", "/" + code + "/status", "{\"version\":0,\"status\":\"CANCELLED\"%s}".formatted(reason));
	}

	@Test
	void letsTheOwnerDecideAboutTheCopiesAfterAFailedDelivery() throws Exception {
		long book = book("A", 50000, 5);
		String code = placeOrder(book, 2, new State(CASH, "SHIPPED", "UNPAID"));
		send("PUT", "/" + code + "/status", "{\"version\":0,\"status\":\"CANCELLED\"}")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("returnToStock"))
				.andExpect(jsonPath("$.fields[0].code").value("REQUIRED"));
		assertState(code, "SHIPPED", "UNPAID", 1);

		changeStatus(code, 0, "CANCELLED", false).andExpect(status().isOk());
		assertThat(quantity(book)).isEqualTo(3);
	}

	// Changing the payment

	/** Every state an order can be in, with both payment statuses. */
	static Stream<Arguments> paymentChanges() {
		Set<String> allowed = Set.of(
				CASH + " NEW UNPAID>PAID", CASH + " CONFIRMED UNPAID>PAID", CASH + " SHIPPED UNPAID>PAID",
				CASH + " NEW PAID>UNPAID", CASH + " CONFIRMED PAID>UNPAID", CASH + " SHIPPED PAID>UNPAID",
				BANK + " NEW UNPAID>PAID", BANK + " NEW PAID>UNPAID");
		return states().stream().flatMap(state -> Stream.of("PAID", "UNPAID")
				.map(to -> Arguments.of(state, to, allowed.contains(state + ">" + to))));
	}

	@ParameterizedTest
	@MethodSource("paymentChanges")
	void allowsOnlyTheApprovedPaymentChanges(State state, String to, boolean allowed) throws Exception {
		String code = placeOrder(book("A", 50000, 5), 2, state);
		ResultActions answer = changePayment(code, 0, to);
		if (allowed) {
			answer.andExpect(status().isOk())
					.andExpect(jsonPath("$.status").value(state.status()))
					.andExpect(jsonPath("$.paymentStatus").value(to))
					.andExpect(jsonPath("$.events[*].type").value(contains(to, "PLACED")));
			assertState(code, state.status(), to, 2);
		}
		else {
			answer.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHANGE_NOT_ALLOWED"));
			assertState(code, state.status(), state.payment(), 1);
		}
	}

	@Test
	void takesABankTransferOrderFromStartToEnd() throws Exception {
		String code = placeOrder(book("A", 50000, 1), 1, new State(BANK, "NEW", "UNPAID"));
		changePayment(code, 0, "PAID").andExpect(status().isOk());
		changeStatus(code, 1, "CONFIRMED", null).andExpect(status().isOk());
		changeStatus(code, 2, "SHIPPED", null).andExpect(status().isOk());
		changeStatus(code, 3, "COMPLETED", null).andExpect(status().isOk())
				.andExpect(jsonPath("$.events[*].type")
						.value(contains("COMPLETED", "SHIPPED", "CONFIRMED", "PAID", "PLACED")))
				.andExpect(jsonPath("$.events[0].at").isNotEmpty());
	}

	// Changes at the same time

	@Test
	void savesNothingWhenTheOrderChangedAfterItWasOpened() throws Exception {
		long book = book("A", 50000, 5);
		String code = placeOrder(book, 2, new State(CASH, "NEW", "UNPAID"));
		changeStatus(code, 0, "CONFIRMED", null).andExpect(status().isOk());

		for (ResultActions answer : List.of(changeStatus(code, 0, "CANCELLED", null), changePayment(code, 0, "PAID"),
				correct(code, delivery(0)), saveNote(code, 0, "Ghi chú"))) {
			answer.andExpect(status().isConflict())
					.andExpect(jsonPath("$.code").value("ORDER_CHANGED"))
					.andExpect(jsonPath("$.details.order.code").value(code))
					.andExpect(jsonPath("$.details.order.status").value("CONFIRMED"))
					.andExpect(jsonPath("$.details.order.version").value(1))
					.andExpect(jsonPath("$.details.order.recipientName").value("Nguyễn Thị Mẫu"));
		}
		assertState(code, "CONFIRMED", "UNPAID", 2);
		assertThat(quantity(book)).isEqualTo(3);
		send("GET", "/" + code, null).andExpect(jsonPath("$.ownerNote").isEmpty());
	}

	@RepeatedTest(3)
	void appliesOnlyOneOfTwoSimultaneousChanges() throws Exception {
		long book = book("A", 50000, 5);
		String code = placeOrder(book, 2, new State(CASH, "NEW", "UNPAID"));
		List<Integer> answers = together(2, i -> statusRequest(code, 0, i == 0 ? "CONFIRMED" : "CANCELLED", null));
		assertThat(answers).containsExactlyInAnyOrder(200, 409);
		assertThat(count("order_event")).isEqualTo(2);
		assertThat(quantity(book)).isEqualTo(answers.get(1) == 200 ? 5 : 3);
	}

	@RepeatedTest(3)
	void returnsCopiesOnceWhenCancelledTwiceAtTheSameMoment() throws Exception {
		long book = book("A", 50000, 5);
		String code = placeOrder(book, 2, new State(CASH, "NEW", "UNPAID"));
		assertThat(together(4, i -> statusRequest(code, 0, "CANCELLED", null)))
				.containsExactlyInAnyOrder(200, 409, 409, 409);
		assertThat(quantity(book)).isEqualTo(5);
	}

	@RepeatedTest(3)
	void keepsTheQuantityRightWhenAnOrderIsPlacedDuringACancellation() throws Exception {
		long first = book("A", 50000, 5);
		long second = book("B", 40000, 5);
		String code = code(place(order(first, 2, 50000, second, 2, 40000)));
		assertThat(together(2, i -> i == 0 ? statusRequest(code, 0, "CANCELLED", null)
				: request(order(second, 1, 40000, first, 1, 50000)))).containsExactly(200, 201);
		assertThat(quantity(first)).isEqualTo(4);
		assertThat(quantity(second)).isEqualTo(4);
	}

	// Shipping code

	@Test
	void needsAShippingCodeToShip() throws Exception {
		String code = placeOrder(book("A", 50000, 5), 1, new State(CASH, "CONFIRMED", "UNPAID"));
		for (String value : List.of("", ",\"shippingCode\":null", ",\"shippingCode\":\"  \"")) {
			ship(code, value).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.fields[0].field").value("shippingCode"))
					.andExpect(jsonPath("$.fields[0].code").value("REQUIRED"));
		}
		ship(code, ",\"shippingCode\":\"<b>\"").andExpect(jsonPath("$.fields[0].code").value("INVALID"));
		ship(code, ",\"shippingCode\":\"" + "1".repeat(51) + "\"")
				.andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
		assertState(code, "CONFIRMED", "UNPAID", 1);

		ship(code, ",\"shippingCode\":\" S1.A-2/3 \",\"carrier\":\" Giao Hàng A \"").andExpect(status().isOk())
				.andExpect(jsonPath("$.shippingCode").value("S1.A-2/3"))
				.andExpect(jsonPath("$.carrier").value("Giao Hàng A"));
		lookup(code, "0900000123").andExpect(jsonPath("$.shippingCode").value("S1.A-2/3"))
				.andExpect(jsonPath("$.carrier").value("Giao Hàng A"));
	}

	@ParameterizedTest
	@CsvSource({ "CONFIRMED, shippingCode", "CANCELLED, shippingCode", "CONFIRMED, carrier" })
	void refusesAShippingCodeForEveryOtherChange(String to, String field) throws Exception {
		String code = placeOrder(book("A", 50000, 5), 1, new State(CASH, "NEW", "UNPAID"));
		send("PUT", "/" + code + "/status", "{\"version\":0,\"status\":\"%s\",\"%s\":\"123\"}".formatted(to, field))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value(field))
				.andExpect(jsonPath("$.fields[0].code").value("INVALID"));
		assertState(code, "NEW", "UNPAID", 1);
	}

	@ParameterizedTest
	@CsvSource({ "NEW, false", "CONFIRMED, false", "SHIPPED, true", "COMPLETED, false", "CANCELLED, false" })
	void correctsTheShippingCodeOnlyWhileTheOrderIsOnItsWay(String status, boolean allowed) throws Exception {
		String code = placeOrder(book("A", 50000, 5), 1, new State(CASH, status, "PAID"));
		ResultActions answer = send("PUT", "/" + code + "/shipping", "{\"version\":0,\"shippingCode\":\" NEW-1 \"}");
		if (allowed) {
			answer.andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1))
					.andExpect(jsonPath("$.shippingCode").value("NEW-1")).andExpect(jsonPath("$.carrier").isEmpty());
			send("PUT", "/" + code + "/shipping", "{\"version\":0,\"shippingCode\":\"NEW-2\"}")
					.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ORDER_CHANGED"));
			send("PUT", "/" + code + "/shipping", "{\"version\":1,\"shippingCode\":\" \"}")
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields[0].code").value("REQUIRED"));
		}
		else {
			answer.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHANGE_NOT_ALLOWED"));
		}
	}

	private ResultActions ship(String code, String fields) throws Exception {
		return send("PUT", "/" + code + "/status", "{\"version\":0,\"status\":\"SHIPPED\"" + fields + "}");
	}

	// Delivery details and note

	@ParameterizedTest
	@CsvSource({ "NEW, true", "CONFIRMED, true", "SHIPPED, false", "COMPLETED, false", "CANCELLED, false" })
	void correctsDeliveryDetailsUntilTheOrderIsShipped(String status, boolean allowed) throws Exception {
		String code = placeOrder(book("A", 50000, 5), 1, new State(CASH, status, "PAID"));
		ResultActions answer = correct(code, delivery(0));
		if (allowed) {
			answer.andExpect(status().isOk())
					.andExpect(jsonPath("$.version").value(1))
					.andExpect(jsonPath("$.recipientName").value("Trần Văn Mẫu"))
					.andExpect(jsonPath("$.phone").value("0900000456"))
					.andExpect(jsonPath("$.email").value("moi@example.com"))
					.andExpect(jsonPath("$.province").value("Đà Nẵng"))
					.andExpect(jsonPath("$.ward").value("Phường Hải Châu"))
					.andExpect(jsonPath("$.street").value("34 Đường Mẫu"))
					.andExpect(jsonPath("$.deliveryNote").value("Giao buổi tối"));
		}
		else {
			answer.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHANGE_NOT_ALLOWED"));
		}
		lookup(code, "0900000456").andExpect(allowed ? status().isOk() : status().isNotFound());
		lookup(code, "0900000123").andExpect(allowed ? status().isNotFound() : status().isOk());
	}

	@ParameterizedTest
	@CsvSource({ "recipientName, A, LENGTH", "recipientName, ' ', REQUIRED", "phone, 0212345678, INVALID",
			"ward, ' ', REQUIRED", "street, 12, LENGTH",
			"email, khach@, INVALID" })
	void refusesInvalidDeliveryDetails(String field, String value, String error) throws Exception {
		String code = placeOrder(book("A", 50000, 5), 1, new State(CASH, "NEW", "UNPAID"));
		correct(code, delivery(0).with(field, "\"" + value + "\"")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value(field))
				.andExpect(jsonPath("$.fields[0].code").value(error));
	}

	@Test
	void refusesAnUnknownProvince() throws Exception {
		String code = placeOrder(book("A", 50000, 5), 1, new State(CASH, "NEW", "UNPAID"));
		correct(code, delivery(0).with("province", "\"Atlantis\"")).andExpect(status().isBadRequest());
		send("GET", "/" + code, null).andExpect(jsonPath("$.province").value("Thành phố Hồ Chí Minh"));
	}

	@Test
	void keepsAPrivateNoteEvenOnAFinishedOrder() throws Exception {
		String code = placeOrder(book("A", 50000, 5), 1, new State(CASH, "CANCELLED", "PAID"));
		saveNote(code, 0, " Đã hoàn tiền ").andExpect(status().isOk())
				.andExpect(jsonPath("$.ownerNote").value("Đã hoàn tiền"));
		lookup(code, "0900000123").andExpect(status().isOk()).andExpect(result -> assertThat(
				result.getResponse().getContentAsString()).doesNotContain("hoàn tiền", "ownerNote"));
		saveNote(code, 1, "a".repeat(1001)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
		saveNote(code, 1, " ").andExpect(status().isOk()).andExpect(jsonPath("$.ownerNote").isEmpty());
	}

	// Viewing

	@Test
	void showsEverythingAboutAnOrder() throws Exception {
		String code = code(place(order(book("Nhà giả kim", 55000, 2), 2, 55000)
				.with("deliveryNote", "\"Gọi trước\"")));
		send("GET", "/" + code, null).andExpect(status().isOk())
				.andExpect(jsonPath("$.code").value(code))
				.andExpect(jsonPath("$.version").value(0))
				.andExpect(jsonPath("$.placedAt").isNotEmpty())
				.andExpect(jsonPath("$.paymentMethod").value(CASH))
				.andExpect(jsonPath("$.items[0].title").value("Nhà giả kim"))
				.andExpect(jsonPath("$.items[0].quantity").value(2))
				.andExpect(jsonPath("$.subtotal").value(110000))
				.andExpect(jsonPath("$.deliveryFee").value(30000))
				.andExpect(jsonPath("$.total").value(140000))
				.andExpect(jsonPath("$.recipientName").value("Nguyễn Thị Mẫu"))
				.andExpect(jsonPath("$.phone").value("0900000123"))
				.andExpect(jsonPath("$.province").value("Thành phố Hồ Chí Minh"))
				.andExpect(jsonPath("$.ward").value("Phường Bến Thành"))
				.andExpect(jsonPath("$.street").value("12 Đường Mẫu"))
				.andExpect(jsonPath("$.deliveryNote").value("Gọi trước"));
		send("GET", "/AAAAAAAA", null).andExpect(status().isNotFound());
	}

	@Test
	void findsOrdersByCodePhoneAndStatus(CapturedOutput output) throws Exception {
		long book = book("A", 50000, 20);
		String first = placeOrder(book, 1, new State(CASH, "NEW", "UNPAID"));
		String second = code(place(order(book, 1, 50000).with("phone", "\"0911222333\"")));
		setState(second, new State(CASH, "SHIPPED", "PAID"));

		search("", null, null).andExpect(jsonPath("$.orders[*].code").value(contains(second, first)))
				.andExpect(jsonPath("$.total").value(2))
				.andExpect(jsonPath("$.pages").value(1))
				.andExpect(jsonPath("$.orders[0].phone").value("0911222333"))
				.andExpect(jsonPath("$.orders[0].recipientName").value("Nguyễn Thị Mẫu"))
				.andExpect(jsonPath("$.orders[0].total").value(80000));
		for (String text : List.of(first, first.substring(5).toLowerCase(), "0900 000 123", "+84900000123")) {
			search(text, null, null).andExpect(jsonPath("$.orders[*].code").value(contains(first)));
		}
		search("%", null, null).andExpect(jsonPath("$.orders").value(hasSize(0)));
		search("", "SHIPPED", null).andExpect(jsonPath("$.orders[*].code").value(contains(second)));
		search("", null, "UNPAID").andExpect(jsonPath("$.orders[*].code").value(contains(first)));
		search("", "SHIPPED", "UNPAID").andExpect(jsonPath("$.orders").value(hasSize(0)));
		send("GET", "/new-count", null).andExpect(jsonPath("$.count").value(1));

		send("GET", "/" + first, null).andExpect(status().isOk());
		assertThat(output).contains("POST /api/admin/orders/search 200", "GET /api/admin/orders/{code} 200")
				.doesNotContain("0900000123", "0911222333", first);
	}

	@Test
	void findsOrdersByDayInVietnameseTime() throws Exception {
		long book = book("A", 50000, 20);
		String early = placeOrder(book, 1, new State(CASH, "NEW", "UNPAID"));
		String late = placeOrder(book, 1, new State(CASH, "NEW", "UNPAID"));
		// The first and the last moment of 5 March in Vietnam.
		setTime(early, "2026-03-04T17:00:00Z");
		setTime(late, "2026-03-05T16:59:59.999999Z");

		between("\"2026-03-05\"", "\"2026-03-05\"").andExpect(jsonPath("$.orders[*].code").value(contains(late, early)));
		between("\"2026-03-06\"", "null").andExpect(jsonPath("$.total").value(0));
		between("null", "\"2026-03-04\"").andExpect(jsonPath("$.total").value(0));
		between("\"2026-03-05\"", "null").andExpect(jsonPath("$.total").value(2));
		between("null", "\"2026-03-05\"").andExpect(jsonPath("$.total").value(2));

		setTime(early, "2026-03-04T16:59:59Z");
		setTime(late, "2026-03-05T17:00:00Z");
		between("\"2026-03-05\"", "\"2026-03-05\"").andExpect(jsonPath("$.total").value(0));
	}

	@ParameterizedTest
	@CsvSource({ "2026-03-06, 2026-03-05", "2026-03-06, +10000-01-01", "+10000-01-01, 2026-03-05", "2026-02-30, 2026-03-05",
			"5/3/2026, 2026-03-05" })
	void refusesDaysThatMakeNoSense(String from, String to) throws Exception {
		between('"' + from + '"', '"' + to + '"').andExpect(status().isBadRequest());
	}

	private void setTime(String code, String time) {
		jdbc.sql("UPDATE orders SET created_at = :time::timestamptz WHERE code = :code").param("time", time)
				.param("code", code).update();
	}

	private ResultActions between(String from, String to) throws Exception {
		return send("POST", "/search", "{\"from\":%s,\"to\":%s,\"page\":1}".formatted(from, to));
	}

	@Test
	void showsTwentyOrdersOnAPage() throws Exception {
		String first = placeOrder(book("A", 50000, 1), 1, new State(CASH, "NEW", "UNPAID"));
		jdbc.sql("""
				INSERT INTO orders (code, status, payment_status, payment_method, recipient_name, phone, province, ward,
				    street, delivery_fee, total, idempotency_key, browser_hash, created_at)
				SELECT 'TEST-' || n, status, payment_status, payment_method, recipient_name, phone, province, ward,
				    street, delivery_fee, total, gen_random_uuid(), browser_hash, created_at
				FROM orders, generate_series(1, 20) n
				""").update();
		search("", null, null).andExpect(jsonPath("$.orders").value(hasSize(20)))
				.andExpect(jsonPath("$.total").value(21)).andExpect(jsonPath("$.pages").value(2));
		send("POST", "/search", "{\"page\":2}")
				.andExpect(jsonPath("$.orders[*].code").value(contains(first)));
	}

	@ParameterizedTest
	@CsvSource({ "BANK_TRANSFER, NEW, UNPAID, 49, true", "BANK_TRANSFER, NEW, UNPAID, 47, false",
			"BANK_TRANSFER, NEW, PAID, 49, false", "BANK_TRANSFER, CANCELLED, UNPAID, 49, false",
			"CASH_ON_DELIVERY, NEW, UNPAID, 49, false" })
	void marksTransfersThatAreMissingForMoreThan48Hours(String method, String status, String payment, int hours,
			boolean marked) throws Exception {
		String code = placeOrder(book("A", 50000, 1), 1, new State(method, status, payment));
		jdbc.sql("UPDATE orders SET created_at = now() - make_interval(hours => :hours)").param("hours", hours)
				.update();
		search("", null, null).andExpect(jsonPath("$.orders[0].transferOverdue").value(marked));
		send("GET", "/" + code, null).andExpect(jsonPath("$.transferOverdue").value(marked));
	}

	@Test
	void isOnlyForTheOwner() throws Exception {
		String code = placeOrder(book("A", 50000, 1), 1, new State(CASH, "NEW", "UNPAID"));
		for (var request : List.of(MockMvcRequestBuilders.get("/api/admin/orders/" + code),
				MockMvcRequestBuilders.post("/api/admin/orders/search").with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content("{\"page\":1}"),
				MockMvcRequestBuilders.put("/api/admin/orders/" + code + "/status").with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"version\":0,\"status\":\"CANCELLED\"}"))) {
			mvc.perform(request).andExpect(status().isUnauthorized());
		}
		assertState(code, "NEW", "UNPAID", 1);
	}

	// Helpers

	record State(String method, String status, String payment) {

		@Override
		public String toString() {
			return method + " " + status + " " + payment;
		}
	}

	/** A confirmed bank transfer and every completed order are always paid. */
	static List<State> states() {
		return Stream.of(CASH, BANK)
				.flatMap(method -> STATUSES.stream()
						.flatMap(status -> Stream.of("UNPAID", "PAID").map(paid -> new State(method, status, paid))))
				.filter(state -> state.payment().equals("PAID") || state.status().equals("NEW")
						|| state.status().equals("CANCELLED")
						|| state.method().equals(CASH) && !state.status().equals("COMPLETED"))
				.toList();
	}

	private String placeOrder(long book, int copies, State state) throws Exception {
		String code = code(place(order(book, copies, 50000).with("paymentMethod", "\"" + state.method() + "\"")));
		setState(code, state);
		return code;
	}

	private void setState(String code, State state) {
		jdbc.sql("UPDATE orders SET status = :status, payment_status = :payment WHERE code = :code")
				.param("status", state.status()).param("payment", state.payment()).param("code", code).update();
	}

	private void assertState(String code, String status, String payment, int events) {
		assertThat(jdbc.sql("SELECT status || ' ' || payment_status FROM orders WHERE code = :code")
				.param("code", code).query(String.class).single()).isEqualTo(status + " " + payment);
		assertThat(count("order_event")).isEqualTo(events);
	}

	private static Input delivery(int version) {
		return new Input(Map.of()).with("version", "" + version)
				.with("recipientName", "\"Trần Văn Mẫu\"")
				.with("phone", "\"0900 000 456\"")
				.with("email", "\" moi@example.com \"")
				.with("province", "\"Đà Nẵng\"")
				.with("ward", "\"Phường Hải Châu\"")
				.with("street", "\"34 Đường Mẫu\"")
				.with("deliveryNote", "\"Giao buổi tối\"");
	}

	private ResultActions changeStatus(String code, int version, String status, Boolean returnToStock)
			throws Exception {
		return mvc.perform(statusRequest(code, version, status, returnToStock));
	}

	private static MockHttpServletRequestBuilder statusRequest(String code, int version, String status,
			Boolean returnToStock) {
		return ownerRequest("PUT", "/" + code + "/status", "{\"version\":%d,\"status\":\"%s\",\"returnToStock\":%s%s}"
				.formatted(version, status, returnToStock,
						switch (status) {
							case "SHIPPED" -> ",\"shippingCode\":\"VD 123.456\"";
							case "CANCELLED" -> ",\"cancelReason\":\"Hết sách\"";
							default -> "";
						}));
	}

	private ResultActions changePayment(String code, int version, String status) throws Exception {
		return send("PUT", "/" + code + "/payment",
				"{\"version\":%d,\"paymentStatus\":\"%s\"}".formatted(version, status));
	}

	private ResultActions correct(String code, Input input) throws Exception {
		return send("PUT", "/" + code + "/delivery", input.json());
	}

	private ResultActions saveNote(String code, int version, String note) throws Exception {
		return send("PUT", "/" + code + "/note", "{\"version\":%d,\"note\":\"%s\"}".formatted(version, note));
	}

	private ResultActions search(String text, String status, String payment) throws Exception {
		return send("POST", "/search", "{\"q\":\"%s\",\"status\":%s,\"paymentStatus\":%s,\"page\":1}".formatted(text,
				status == null ? null : "\"" + status + "\"", payment == null ? null : "\"" + payment + "\""))
				.andExpect(status().isOk());
	}

	private ResultActions send(String method, String path, String body) throws Exception {
		return mvc.perform(ownerRequest(method, path, body));
	}

	private static MockHttpServletRequestBuilder ownerRequest(String method, String path, String body) {
		var request = MockMvcRequestBuilders.request(HttpMethod.valueOf(method), "/api/admin/orders" + path)
				.with(user("owner").roles("OWNER")).with(csrf());
		return body == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private ResultActions lookup(String code, String phone) throws Exception {
		return mvc.perform(MockMvcRequestBuilders.post("/api/orders/lookup").with(csrf())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"%s\",\"phone\":\"%s\"}".formatted(code, phone)));
	}
}
