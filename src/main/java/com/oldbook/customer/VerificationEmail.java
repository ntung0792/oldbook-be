package com.oldbook.customer;

import com.oldbook.mail.EmailBuilder;
import com.oldbook.mail.EmailText;
import com.oldbook.store.StoreSettings;

/**
 * The Vietnamese email to verify an address. It never contains personal details, because a mistyped address can belong to
 * someone else.
 */
final class VerificationEmail extends EmailBuilder<VerificationEmail> {

	private static final String SUBJECT = "Xác nhận địa chỉ email";

	private VerificationEmail(String storeName) {
		super(storeName);
	}

	@Override
	protected VerificationEmail self() {
		return this;
	}

	static EmailText withLink(StoreSettings store, String storeUrl, String token) {
		return new VerificationEmail(store.name())
				.paragraph("Địa chỉ email này vừa được nhập cho một tài khoản ở tiệm. Nếu đó là tài khoản của bạn, hãy bấm "
						+ "nút dưới đây và đăng nhập để xác nhận.")
				// Browsers do not send the part after # to the server, so the token never appears in its logs.
				.button("Xác nhận email", storeUrl + "/xac-nhan-email#" + token)
				.paragraph("Liên kết dùng được một lần, trong 24 giờ.")
				.small("Bạn không có tài khoản ở tiệm? Hãy bỏ qua email này. Đừng chuyển email này cho người khác.")
				.build(SUBJECT);
	}

	/** For an address of another account. Only its holder learns this. */
	static EmailText withoutLink(StoreSettings store, String storeUrl) {
		return new VerificationEmail(store.name())
				.paragraph("Địa chỉ email này vừa được nhập cho một tài khoản ở tiệm, nhưng nó đã thuộc về một tài khoản "
						+ "khác. Mỗi địa chỉ chỉ dùng được cho một tài khoản.")
				.paragraph("Nếu cả hai là của bạn, hãy đăng nhập vào tài khoản đã có địa chỉ này.")
				.button("Đăng nhập", storeUrl + "/dang-nhap")
				.small("Bạn không yêu cầu email này? Hãy bỏ qua.")
				.build(SUBJECT);
	}
}
