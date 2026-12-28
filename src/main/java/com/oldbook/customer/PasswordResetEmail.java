package com.oldbook.customer;

import com.oldbook.mail.EmailBuilder;
import com.oldbook.mail.EmailText;
import com.oldbook.store.StoreSettings;

/**
 * The Vietnamese email for a customer who forgot the password. It never contains personal details, because a mistyped
 * address can belong to someone else.
 */
final class PasswordResetEmail extends EmailBuilder<PasswordResetEmail> {

	private static final String SUBJECT = "Đặt lại mật khẩu";

	private PasswordResetEmail(String storeName) {
		super(storeName);
	}

	@Override
	protected PasswordResetEmail self() {
		return this;
	}

	static EmailText withLink(StoreSettings store, String storeUrl, String token) {
		return new PasswordResetEmail(store.name())
				.paragraph("Bạn vừa yêu cầu đặt lại mật khẩu cho tài khoản ở tiệm. Bấm nút dưới đây để đặt mật khẩu mới.")
				// Browsers do not send the part after # to the server, so the token never appears in its logs.
				.button("Đặt mật khẩu mới", storeUrl + "/dat-lai-mat-khau#" + token)
				.paragraph("Liên kết dùng được một lần, trong 30 phút.")
				.small("Bạn không yêu cầu? Hãy bỏ qua email này. Mật khẩu của bạn không thay đổi. Đừng chuyển email này cho "
						+ "người khác.")
				.build(SUBJECT);
	}

	/** For an account that has no password. */
	static EmailText withGoogle(StoreSettings store, String storeUrl) {
		return new PasswordResetEmail(store.name())
				.paragraph("Tài khoản của bạn ở tiệm chưa có mật khẩu. Hãy đăng nhập bằng Google.")
				.button("Đăng nhập", storeUrl + "/dang-nhap")
				.small("Bạn không yêu cầu email này? Hãy bỏ qua.")
				.build(SUBJECT);
	}
}
