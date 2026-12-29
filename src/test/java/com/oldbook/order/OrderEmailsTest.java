package com.oldbook.order;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.stream.IntStream;

import com.jayway.jsonpath.JsonPath;
import com.oldbook.IntegrationTest;
import com.oldbook.mail.EmailText;
import com.oldbook.mail.Mailer;
import com.oldbook.store.MailProperties;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Sends emails to a real mail server, which keeps them for the tests. */
@IntegrationTest
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class OrderEmailsTest extends OrderTestBase {

	private static final String CUSTOMER = "khach@example.com";
	private static final String OWNER = "chutiem@example.com";

	@Container
	static final GenericContainer<?> MAILBOX = new GenericContainer<>("axllent/mailpit:v1.35.1")
			.withExposedPorts(1025, 8025);

	@DynamicPropertySource
	static void useMailbox(DynamicPropertyRegistry settings) {
		settings.add("MAIL_HOST", MAILBOX::getHost);
		settings.add("MAIL_PORT", () -> MAILBOX.getMappedPort(1025));
		settings.add("MAIL_FROM", () -> "tiem@example.com");
		settings.add("MAIL_OWNER", () -> OWNER);
		settings.add("STORE_URL", () -> "https://books.example.com/");
		settings.add("mail.encrypted", () -> false);
		// The tests decide when emails are sent.
		settings.add("mail.check-every", () -> "PT1H");
	}

	@Autowired
	OrderEmailSender sender;

	@MockitoSpyBean
	Mailer mailer;

	RestClient mailbox;
	long book;

	@BeforeEach
	void emptyMailbox() {
		mailbox = RestClient.create("http://" + MAILBOX.getHost() + ":" + MAILBOX.getMappedPort(8025) + "/api/v1");
		mailbox.delete().uri("/messages").retrieve().toBodilessEntity();
		jdbc.sql("UPDATE store_setting SET name = 'Tiệm Sách Cũ', phone = '0900 000 000'").update();
		book = book("Sách <b> & \"bạn\"", 50000, 20);
	}

	// Which emails are sent

	@Test
	void tellsTheCustomerAndTheOwnerAboutANewOrder() throws Exception {
		String code = code(place(withEmail().with("paymentMethod", "\"BANK_TRANSFER\"")));
		assertThat(received()).isEmpty();
		sender.sendWaiting();
		assertThat(received()).containsExactlyInAnyOrder(CUSTOMER + ": Tiệm đã nhận đơn " + code,
				OWNER + ": Đơn mới " + code + ", 130.000\u00a0₫");

		String plain = read(CUSTOMER, "Text");
		assertThat(plain).contains("Tiệm Sách Cũ", "Mã đơn hàng: " + code, "Sách <b> & \"bạn\" (Tốt, 2 cuốn): 100.000\u00a0₫",
				"Phí giao hàng: 30.000\u00a0₫", "Tổng cộng: 130.000\u00a0₫", "Ngân hàng: Ngân hàng A",
				"Số tài khoản: 0000 0000 0000", "Chủ tài khoản: NGUYEN THI MAU", "Nội dung: " + code,
				"https://books.example.com/tra-cuu#" + code, "Gọi tiệm: 0900 000 000").doesNotContain("tiền mặt");
		assertThat(read(CUSTOMER, "HTML")).contains("Sách &lt;b&gt; &amp; &quot;bạn&quot;", "0000 0000 0000",
				"href=\"https://books.example.com/tra-cuu#" + code + "\"").doesNotContain("Sách <b>");
		assertThat(read(OWNER, "Text")).contains("Thanh toán: chuyển khoản",
				"https://books.example.com/quan-ly/don-hang/" + code);
	}

	@Test
	void explainsWhyTheDeliveryIsFree() throws Exception {
		jdbc.sql("UPDATE store_setting SET free_delivery_from = 100000").update();
		place(withEmail().with("deliveryFee", "0")).andExpect(status().isCreated());
		sender.sendWaiting();
		assertThat(read(CUSTOMER, "Text")).contains(
				"Phí giao hàng (Miễn phí ship cho đơn hàng từ 100.000\u00a0₫): 0\u00a0₫", "Tổng cộng: 100.000\u00a0₫");
	}

	@Test
	void followsTheOrderToTheCustomer() throws Exception {
		String code = code(place(withEmail()));
		sender.sendWaiting();
		assertThat(read(CUSTOMER, "Text")).contains("Bạn trả 130.000\u00a0₫ tiền mặt khi nhận hàng.")
				.doesNotContain("Chuyển khoản");
		emptyMailbox();

		change(code, 0, "CONFIRMED", "").andExpect(status().isOk());
		sender.sendWaiting();
		assertThat(received()).containsExactly(CUSTOMER + ": Đơn " + code + " đã được xác nhận");
		assertThat(read(CUSTOMER, "Text")).contains("https://books.example.com/tra-cuu#" + code);
		emptyMailbox();

		change(code, 1, "SHIPPED", ",\"shippingCode\":\"VD-1\",\"carrier\":\"Giao <A>\"").andExpect(status().isOk());
		sender.sendWaiting();
		assertThat(received()).containsExactly(CUSTOMER + ": Đơn " + code + " đang được giao");
		assertThat(read(CUSTOMER, "Text")).contains("Mã vận đơn: VD-1", "Đơn vị vận chuyển: Giao <A>", "Đơn hàng " + code,
				"https://books.example.com/tra-cuu#" + code);
		assertThat(read(CUSTOMER, "HTML")).contains("Giao &lt;A&gt;").doesNotContain("Giao <A>");
		emptyMailbox();

		pay(code, 2);
		change(code, 3, "COMPLETED", "").andExpect(status().isOk())
				.andExpect(jsonPath("$.emails[0].kind").value("COMPLETED"));
		sender.sendWaiting();
		assertThat(received()).containsExactly(CUSTOMER + ": Đơn " + code + " đã hoàn thành");
		assertThat(read(CUSTOMER, "Text")).contains("Tổng cộng: 130.000\u00a0₫", "Bạn đã thanh toán đơn này.",
				"https://books.example.com/tra-cuu#" + code, "Gọi tiệm: 0900 000 000").doesNotContain("đổi hoặc hủy");
	}

	@Test
	void tellsTheCustomerAboutACancelledOrder() throws Exception {
		String code = code(place(withEmail()));
		sender.sendWaiting();
		emptyMailbox();
		change(code, 0, "CANCELLED", ",\"cancelReason\":\"Sách bị <hỏng>\"").andExpect(status().isOk());
		sender.sendWaiting();
		assertThat(received()).containsExactly(CUSTOMER + ": Đơn " + code + " đã bị hủy");
		assertThat(read(CUSTOMER, "Text")).contains("Lý do: Sách bị <hỏng>", "hãy gọi tiệm: 0900 000 000");
		assertThat(read(CUSTOMER, "HTML")).contains("Lý do: Sách bị &lt;hỏng&gt;");
	}

	@Test
	void neverContainsPersonalDetails() throws Exception {
		String code = code(place(withEmail().with("deliveryNote", "\"Gọi trước\"")));
		change(code, 0, "CONFIRMED", "");
		change(code, 1, "SHIPPED", ",\"shippingCode\":\"VD-1\"");
		change(code, 2, "CANCELLED", ",\"returnToStock\":true,\"cancelReason\":\"Hết sách\"").andExpect(status().isOk());
		sender.sendWaiting();
		String completed = code(place(withEmail()));
		jdbc.sql("UPDATE orders SET status = 'SHIPPED', payment_status = 'PAID' WHERE code = :code")
				.param("code", completed).update();
		change(completed, 0, "COMPLETED", "").andExpect(status().isOk());
		sender.sendWaiting();
		assertThat(received()).hasSize(8);
		for (Object id : messages()) {
			String message = mailbox.get().uri("/message/" + id).retrieve().body(String.class);
			assertThat(message).doesNotContain("Nguyễn", "Mẫu", "0900000123", "0900 000 123", "Bến Thành", "Gọi trước");
		}
	}

	@Test
	void sendsNothingToACustomerWithoutAnAddress() throws Exception {
		String code = code(place(order(book, 2, 50000)));
		change(code, 0, "CONFIRMED", "").andExpect(status().isOk());
		sender.sendWaiting();
		assertThat(received()).containsExactly(OWNER + ": Đơn mới " + code + ", 130.000\u00a0₫");
	}

	/** A page that was open before emails were turned on does not ask for an address. */
	@Test
	void usesTheAddressOfGoogleOnlyWhenThePageDidNotAsk() throws Exception {
		jdbc.sql("DELETE FROM customer").update();
		Cookie customer = mvc.perform(post("/api/customer/account").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Mẫu\",\"phone\":\"0900000123\",\"password\":\"sách cũ hay\"}"))
				.andReturn().getResponse().getCookie("customer-access");
		Input forAccount = order(book, 1, 50000).with("forAccount", "true");
		assertThat(addressAfter(customer, forAccount)).as("without Google").isEmpty();

		jdbc.sql("""
				INSERT INTO external_identity (provider, subject, customer_id, email)
				SELECT 'GOOGLE', '111', id, 'google@example.com' FROM customer
				""").update();
		assertThat(addressAfter(customer, forAccount)).contains("google@example.com");
		sender.sendWaiting();
		assertThat(received()).anyMatch(email -> email.startsWith("google@example.com: Tiệm đã nhận đơn"));

		assertThat(addressAfter(customer, forAccount.with("email", "\"khac@example.com\""))).contains("khac@example.com");
		assertThat(addressAfter(customer, forAccount.with("email", "\"\""))).as("removed by the customer").isEmpty();
		assertThat(addressAfter(customer, order(book, 1, 50000))).as("ordered as a guest").isEmpty();

		jdbc.sql("UPDATE external_identity SET email = 'khách@example.com'").update();
		assertThat(addressAfter(customer, forAccount)).as("an address the store cannot use").isEmpty();
		jdbc.sql("DELETE FROM customer").update();
	}

	/** Places the order, and cancels it so the limit for new orders is not reached. */
	private Optional<String> addressAfter(Cookie customer, Input input) throws Exception {
		jdbc.sql("DELETE FROM attempt").update();
		String code = code(mvc.perform(request(input.with("idempotencyKey", "\"" + UUID.randomUUID() + "\""))
				.cookie(customer)).andExpect(status().isCreated()));
		Object email = jdbc.sql("SELECT email FROM orders WHERE code = :code").param("code", code).query().singleRow()
				.get("email");
		jdbc.sql("UPDATE orders SET status = 'CANCELLED' WHERE code = :code").param("code", code).update();
		return Optional.ofNullable((String) email);
	}

	@Test
	void sendsOneEmailForARepeatedOrder() throws Exception {
		Input order = withEmail();
		var cookie = place(order).andReturn().getResponse().getCookie("browser");
		mvc.perform(request(order).cookie(cookie)).andExpect(status().isCreated());
		sender.sendWaiting();
		sender.sendWaiting();
		assertThat(received()).hasSize(2);
	}

	@Test
	void savesNoEmailWhenTheChangeIsRefused() throws Exception {
		String code = code(place(withEmail()));
		change(code, 0, "SHIPPED", ",\"shippingCode\":\"VD-1\"").andExpect(status().isConflict());
		change(code, 7, "CONFIRMED", "").andExpect(status().isConflict());
		assertThat(count("order_email")).isEqualTo(2);
	}

	// Correcting the shipping code and the address

	@Test
	void sendsACorrectedShippingCodeAgain() throws Exception {
		String code = shipped();
		sender.sendWaiting();
		emptyMailbox();
		correctCode(code, 2, "VD-2");
		sender.sendWaiting();
		assertThat(received()).containsExactly(CUSTOMER + ": Đơn " + code + " đang được giao");
		assertThat(read(CUSTOMER, "Text")).contains("VD-2").doesNotContain("VD-1");
		emptyMailbox();

		// Saving the same code again is no news.
		correctCode(code, 3, "VD-2");
		sender.sendWaiting();
		assertThat(received()).isEmpty();
	}

	@Test
	void sendsOnlyTheNewCodeWhenTheFirstEmailIsStillWaiting() throws Exception {
		String code = shipped();
		correctCode(code, 2, "VD-2");
		sender.sendWaiting();
		assertThat(received()).filteredOn(line -> line.contains("đang được giao")).hasSize(1);
		assertThat(jdbc.sql("SELECT count(*) FROM order_email WHERE kind = 'SHIPPED'").query(Integer.class).single())
				.isEqualTo(1);
	}

	/** The old code is just being sent, so the customer needs a second email. The owner does not wait for the first. */
	@Test
	void sendsTheNewCodeWhenTheOldOneIsJustBeingSent() throws Exception {
		String code = shipped();
		jdbc.sql("UPDATE order_email SET status = 'SENT', sent_at = now() WHERE kind <> 'SHIPPED'").update();
		CountDownLatch sending = new CountDownLatch(1);
		CountDownLatch corrected = new CountDownLatch(1);
		doAnswer(call -> {
			sending.countDown();
			corrected.await();
			return call.callRealMethod();
		}).doCallRealMethod().when(mailer).send(anyString(), anyString(), any());
		CompletableFuture<Void> run = CompletableFuture.runAsync(sender::sendWaiting);
		sending.await();
		correctCode(code, 2, "VD-2");
		corrected.countDown();
		run.join();
		assertThat(messages().stream().map(id -> read(id, "Text")).toList())
				.satisfiesExactlyInAnyOrder(text -> assertThat(text).contains("VD-1"),
						text -> assertThat(text).contains("VD-2"));
	}

	@Test
	void usesACorrectedAddressForWaitingEmails() throws Exception {
		String code = code(place(withEmail()));
		correctAddress(code, 0, "\"dung@example.com\"");
		sender.sendWaiting();
		assertThat(received()).anyMatch(line -> line.startsWith("dung@example.com"))
				.noneMatch(line -> line.startsWith(CUSTOMER));
	}

	@Test
	void forgetsWaitingEmailsWhenTheAddressIsRemoved() throws Exception {
		String code = code(place(withEmail()));
		correctAddress(code, 0, "null");
		sender.sendWaiting();
		assertThat(received()).hasSize(1).allMatch(line -> line.startsWith(OWNER));
		open(code).andExpect(jsonPath("$.emails[*].kind").value(contains("NEW_ORDER")));
	}

	// Problems with the mail service

	@Test
	void triesAgainLaterWhenTheMailServiceIsAway(CapturedOutput output) throws Exception {
		doThrow(new MailSendException("cannot reach " + CUSTOMER)).when(mailer).send(anyString(), anyString(), any());
		String code = code(place(withEmail()).andExpect(status().isCreated()));
		open(code).andExpect(jsonPath("$.emails[*].state").value(contains("WAITING", "WAITING")));
		sender.sendWaiting();
		sender.sendWaiting();
		sender.sendWaiting();
		change(code, 0, "CONFIRMED", "").andExpect(status().isOk())
				.andExpect(jsonPath("$.emails[*].kind").value(contains("CONFIRMED", "NEW_ORDER", "PLACED")))
				.andExpect(jsonPath("$.emails[*].state").value(contains("WAITING", "RETRYING", "RETRYING")));
		assertThat(jdbc.sql("SELECT attempts FROM order_email WHERE kind = 'PLACED'").query(Integer.class).single())
				.isEqualTo(1);
		assertThat(output).contains("(PLACED) was not sent: MailSendException").doesNotContain(CUSTOMER, code);

		doCallRealMethod().when(mailer).send(anyString(), anyString(), any());
		// Before the pause ends, the later email does not overtake the first one.
		sender.sendWaiting();
		assertThat(received()).isEmpty();
		makeDue();
		sender.sendWaiting();
		assertThat(received()).hasSize(3);
		open(code).andExpect(jsonPath("$.emails[*].state").value(contains("SENT", "SENT", "SENT")))
				.andExpect(jsonPath("$.emails[0].sentAt").isNotEmpty());
	}

	@Test
	void waitsLongerAfterEveryFailureButAtMostAnHour() throws Exception {
		doThrow(new MailSendException("away")).when(mailer).send(anyString(), anyString(), any());
		place(withEmail());
		jdbc.sql("DELETE FROM order_email WHERE kind = 'NEW_ORDER'").update();
		for (int minutes : List.of(1, 4, 9, 16, 25, 36, 49, 60, 60)) {
			makeDue();
			sender.sendWaiting();
			assertThat(jdbc.sql("SELECT round(extract(epoch FROM next_attempt_at - now()) / 60) FROM order_email")
					.query(Integer.class).single()).isEqualTo(minutes);
		}
	}

	@Test
	void givesUpAfter24Hours() throws Exception {
		String code = code(place(withEmail()));
		jdbc.sql("UPDATE order_email SET created_at = now() - interval '25 hours'").update();
		sender.sendWaiting();
		assertThat(received()).isEmpty();
		open(code).andExpect(jsonPath("$.emails[*].state").value(contains("FAILED", "FAILED")));
	}

	@Test
	void continuesAfterTheServerStoppedWhileSending() throws Exception {
		place(withEmail());
		jdbc.sql("UPDATE order_email SET status = 'SENDING', attempts = 1, next_attempt_at = now() + interval '1 minute'")
				.update();
		sender.sendWaiting();
		assertThat(received()).isEmpty();
		makeDue();
		sender.sendWaiting();
		assertThat(received()).hasSize(2);
	}

	@Test
	void sendsEveryEmailOnceWhenTwoServersSendAtTheSameMoment() throws Exception {
		for (int i = 0; i < 3; i++) {
			place(withEmail()).andExpect(status().isCreated());
		}
		CompletableFuture.allOf(CompletableFuture.runAsync(sender::sendWaiting),
				CompletableFuture.runAsync(sender::sendWaiting)).join();
		sender.sendWaiting();
		assertThat(received()).hasSize(6);
	}

	@Test
	void sendsNothingWithoutEncryption() {
		var encrypted = new MailProperties(MAILBOX.getHost(), MAILBOX.getMappedPort(1025), null, null, true,
				"tiem@example.com", null, "https://books.example.com");
		assertThatThrownBy(() -> new Mailer(encrypted).send(CUSTOMER, "Tiệm", new EmailText("A", "B", "C")))
				.hasStackTraceContaining("STARTTLS is required");
		assertThat(received()).isEmpty();
	}

	@Test
	void tellsTheWebsiteThatEmailsAreOn() throws Exception {
		mvc.perform(get("/api/store")).andExpect(jsonPath("$.emailsOn").value(true));
		mvc.perform(get("/api/health")).andExpect(status().isOk());
	}

	// Helpers

	private Input withEmail() {
		return order(book, 2, 50000).with("email", "\"" + CUSTOMER + "\"");
	}

	private String shipped() throws Exception {
		String code = code(place(withEmail()));
		change(code, 0, "CONFIRMED", "");
		change(code, 1, "SHIPPED", ",\"shippingCode\":\"VD-1\"").andExpect(status().isOk());
		return code;
	}

	private void makeDue() {
		jdbc.sql("UPDATE order_email SET next_attempt_at = now() WHERE status IN ('WAITING', 'SENDING')").update();
	}

	private ResultActions change(String code, int version, String status, String more) throws Exception {
		return owner(code + "/status", "{\"version\":%d,\"status\":\"%s\"%s}".formatted(version, status, more));
	}

	private void pay(String code, int version) throws Exception {
		owner(code + "/payment", "{\"version\":%d,\"paymentStatus\":\"PAID\"}".formatted(version))
				.andExpect(status().isOk());
	}

	private void correctCode(String code, int version, String shippingCode) throws Exception {
		owner(code + "/shipping", "{\"version\":%d,\"shippingCode\":\"%s\"}".formatted(version, shippingCode))
				.andExpect(status().isOk());
	}

	private void correctAddress(String code, int version, String email) throws Exception {
		owner(code + "/delivery", """
				{"version":%d,"recipientName":"Mẫu","phone":"0900000123","email":%s,"province":"Đà Nẵng",
				 "ward":"Phường Hải Châu","street":"12 Đường Mẫu"}""".formatted(version, email)).andExpect(status().isOk());
	}

	private ResultActions owner(String path, String json) throws Exception {
		return mvc.perform(put("/api/admin/orders/" + path).with(user("owner").roles("OWNER")).with(csrf())
				.contentType(MediaType.APPLICATION_JSON).content(json));
	}

	private ResultActions open(String code) throws Exception {
		return mvc.perform(get("/api/admin/orders/" + code).with(user("owner").roles("OWNER")));
	}

	private String inbox() {
		return mailbox.get().uri("/messages").retrieve().body(String.class);
	}

	private List<String> messages() {
		return JsonPath.read(inbox(), "$.messages[*].ID");
	}

	/** Every email as "address: subject". */
	private List<String> received() {
		String inbox = inbox();
		List<String> to = JsonPath.read(inbox, "$.messages[*].To[0].Address");
		List<String> subjects = JsonPath.read(inbox, "$.messages[*].Subject");
		return IntStream.range(0, to.size()).mapToObj(i -> to.get(i) + ": " + subjects.get(i)).toList();
	}

	/** One version of the newest email to this address, or of the email with this id. */
	private String read(String addressOrId, String version) {
		String id = addressOrId;
		if (addressOrId.contains("@")) {
			List<String> ids = JsonPath.read(inbox(), "$.messages[?(@.To[0].Address == '" + addressOrId + "')].ID");
			id = ids.getFirst();
		}
		String message = mailbox.get().uri("/message/" + id).retrieve().body(String.class);
		return JsonPath.<String>read(message, "$." + version).replace("\r\n", "\n");
	}
}
