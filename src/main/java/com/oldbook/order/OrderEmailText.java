package com.oldbook.order;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import com.oldbook.catalog.BookCondition;
import com.oldbook.order.OrderEmails.Kind;
import com.oldbook.store.BankDetails;
import com.oldbook.store.PaymentMethod;
import com.oldbook.store.StoreSettings;
import org.springframework.web.util.HtmlUtils;

/**
 * The Vietnamese text of an email, once for programs that show HTML and once as plain text. It never contains the
 * recipient's name, phone number or address, because a mistyped email address can belong to someone else.
 */
record OrderEmailText(String subject, String html, String plain) {

	private static final String TEXT = "margin:0 0 18px;";
	private static final String SMALL = "margin:0 0 14px;font-size:14px;color:#5b6170;";
	private static final String CELL = "padding:6px 0;vertical-align:top;";

	/** @param storeUrl without a slash at the end */
	static OrderEmailText of(Kind kind, Order order, StoreSettings store, String storeUrl) {
		String code = order.getCode();
		// Browsers do not send the part after # to the server, so the code never appears in its logs.
		String orderUrl = storeUrl + "/tra-cuu#" + code;
		Builder email = new Builder(store.name());
		return switch (kind) {
			case PLACED -> {
				email.paragraph("Cảm ơn bạn đã đặt sách. Tiệm sẽ xem đơn và báo cho bạn khi đơn được xác nhận.")
						.highlight("Mã đơn hàng", code, null);
				if (order.awaitsTransfer()) {
					email.transfer(store.bank(), order);
				}
				email.books(order).payment(order).button("Xem đơn hàng", orderUrl).contact(store);
				yield email.build("Tiệm đã nhận đơn " + code);
			}
			case CONFIRMED -> email.paragraph("Tiệm đã xác nhận đơn của bạn và đang đóng gói sách.")
					.highlight("Mã đơn hàng", code, null)
					.books(order).payment(order).button("Xem đơn hàng", orderUrl).contact(store)
					.build("Đơn " + code + " đã được xác nhận");
			case SHIPPED -> email.paragraph("Tiệm đã gửi sách cho bạn.")
					.highlight("Mã vận đơn", order.getShippingCode(), order.getCarrier())
					.paragraph("Đơn hàng " + code + ".")
					.payment(order).button("Xem đơn hàng", orderUrl).contact(store)
					.build("Đơn " + code + " đang được giao");
			case COMPLETED -> {
				email.paragraph("Đơn hàng " + code + " đã hoàn thành. Cảm ơn bạn đã mua sách của tiệm.")
						.books(order).payment(order).button("Xem đơn hàng", storeUrl + "/tra-cuu#" + code);
				if (store.phone() != null) {
					email.small("Sách có vấn đề? Gọi tiệm: " + store.phone());
				}
				yield email.build("Đơn " + code + " đã hoàn thành");
			}
			case CANCELLED -> {
				email.paragraph("Đơn hàng " + code + " của bạn đã bị hủy.").books(order);
				if (store.phone() != null) {
					email.paragraph("Nếu bạn đã thanh toán hoặc cần hỗ trợ, hãy gọi tiệm: " + store.phone());
				}
				yield email.build("Đơn " + code + " đã bị hủy");
			}
			case NEW_ORDER -> email.paragraph("Có một đơn mới đang chờ bạn xem.").books(order)
					.paragraph("Thanh toán: " + (order.getPaymentMethod() == PaymentMethod.BANK_TRANSFER ? "chuyển khoản"
							: "tiền mặt khi nhận hàng"))
					.button("Mở đơn trong trang quản lý", storeUrl + "/quan-ly/don-hang/" + code)
					.build("Đơn mới " + code + ", " + price(order.getTotal()));
		};
	}

	/** 147000 becomes "147.000 ₫". The space does not break across lines. */
	private static String price(int amount) {
		return String.format(Locale.GERMANY, "%,d\u00a0₫", amount);
	}

	private static String label(BookCondition condition) {
		return switch (condition) {
			case LIKE_NEW -> "Như mới";
			case GOOD -> "Tốt";
			case FAIR -> "Khá";
			case WORN -> "Cũ nhiều";
		};
	}

	/** Adds every part to both versions of the text. Mail programs support only simple HTML with styles in it. */
	private static class Builder {

		private final StringBuilder html = new StringBuilder();
		private final StringBuilder plain = new StringBuilder();

		Builder(String storeName) {
			html.append("<p style=\"%sfont-size:19px;font-weight:bold;color:#17327f\">%s</p>".formatted(TEXT,
					escape(storeName)));
			plain.append(storeName).append("\n\n");
		}

		Builder paragraph(String text) {
			html.append("<p style=\"%s\">%s</p>".formatted(TEXT, escape(text)));
			plain.append(text).append("\n\n");
			return this;
		}

		Builder small(String text) {
			html.append("<p style=\"%s\">%s</p>".formatted(SMALL, escape(text)));
			plain.append(text).append("\n\n");
			return this;
		}

		/** @param carrier the delivery company, can be missing */
		Builder highlight(String label, String value, String carrier) {
			html.append("<div style=\"%spadding:16px 20px;background:#ffd033;border-radius:6px\">".formatted(TEXT))
					.append("<strong>%s</strong><br>".formatted(escape(label)))
					.append("<span style=\"font-size:24px;font-weight:bold\">%s</span>".formatted(escape(value)));
			plain.append(label).append(": ").append(value).append("\n");
			if (carrier != null) {
				html.append("<br>Đơn vị vận chuyển: <strong>%s</strong>".formatted(escape(carrier)));
				plain.append("Đơn vị vận chuyển: ").append(carrier).append("\n");
			}
			html.append("</div>");
			plain.append("\n");
			return this;
		}

		Builder transfer(BankDetails bank, Order order) {
			Map<String, String> details = new LinkedHashMap<>();
			details.put("Ngân hàng", bank.bankName());
			details.put("Số tài khoản", bank.accountNumber());
			details.put("Chủ tài khoản", bank.accountHolder());
			details.put("Số tiền", price(order.getTotal()));
			details.put("Nội dung", order.getCode());
			// The owner may have removed the account since the order was placed.
			details.values().removeIf(value -> value == null);

			String title = "Chuyển khoản để tiệm xác nhận";
			html.append("<div style=\"%spadding:16px 20px;border:1px solid #d9dce3;border-radius:6px\">".formatted(TEXT))
					.append("<strong>%s</strong><table role=\"presentation\" style=\"margin-top:8px\">".formatted(title));
			plain.append(title).append("\n");
			details.forEach((name, value) -> {
				html.append("<tr><td style=\"%spadding-right:18px;color:#5b6170\">%s</td><td style=\"%s\"><strong>%s</strong></td></tr>"
						.formatted(CELL, name, CELL, escape(value)));
				plain.append(name).append(": ").append(value).append("\n");
			});
			html.append("</table></div>");
			plain.append("\n");
			return this;
		}

		Builder books(Order order) {
			html.append("<table role=\"presentation\" width=\"100%\" style=\"margin:0 0 18px;border-collapse:collapse\">");
			for (OrderItem item : order.getItems()) {
				row(item.title(), label(item.condition()) + ", " + item.quantity() + " cuốn",
						price(item.price() * item.quantity()), "");
			}
			row("Tiền sách", null, price(order.getSubtotal()), "");
			row("Phí giao hàng", null, price(order.getDeliveryFee()), "");
			row("Tổng cộng", null, price(order.getTotal()), "font-weight:bold;font-size:18px;border-top:1px solid #1a1d24;");
			html.append("</table>");
			plain.append("\n");
			return this;
		}

		private void row(String name, String note, String amount, String style) {
			html.append("<tr><td style=\"%s\">%s%s</td><td align=\"right\" style=\"%swhite-space:nowrap\">%s</td></tr>".formatted(
					CELL + style, escape(name),
					note == null ? "" : "<br><span style=\"font-size:14px;color:#5b6170\">" + escape(note) + "</span>",
					CELL + style, amount));
			plain.append(name).append(note == null ? "" : " (" + note + ")").append(": ").append(amount).append("\n");
		}

		/** What the customer still has to pay. Transfer details have their own box. */
		Builder payment(Order order) {
			if (order.getPaymentStatus() == PaymentStatus.PAID) {
				return paragraph("Bạn đã thanh toán đơn này.");
			}
			return order.getPaymentMethod() == PaymentMethod.CASH_ON_DELIVERY
					? paragraph("Bạn trả " + price(order.getTotal()) + " tiền mặt khi nhận hàng.")
					: this;
		}

		Builder button(String label, String url) {
			html.append(("<p style=\"%s\"><a href=\"%s\" style=\"display:inline-block;padding:12px 20px;background:#17327f;"
					+ "color:#ffffff;font-weight:bold;text-decoration:none;border-radius:6px\">%s</a></p>")
					.formatted(TEXT, escape(url), label));
			plain.append(label).append(": ").append(url).append("\n\n");
			return this;
		}

		Builder contact(StoreSettings store) {
			return store.phone() == null ? this : small("Cần đổi hoặc hủy đơn? Gọi tiệm: " + store.phone());
		}

		OrderEmailText build(String subject) {
			return new OrderEmailText(subject, """
					<!DOCTYPE html>
					<html lang="vi"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width">
					<title>%s</title></head>
					<body style="margin:0;padding:16px;background:#f1f2f5">
					<div style="max-width:560px;margin:0 auto;padding:26px;background:#ffffff;border-radius:8px;\
					font-family:Arial,sans-serif;font-size:16px;line-height:1.5;color:#1a1d24">%s</div>
					</body></html>
					""".formatted(escape(subject), html), plain.toString().strip() + "\n");
		}

		private static String escape(String text) {
			return HtmlUtils.htmlEscape(text, StandardCharsets.UTF_8.name());
		}
	}
}
