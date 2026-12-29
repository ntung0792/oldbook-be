package com.oldbook.store;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class StoreController {

	/**
	 * What every visitor may know. NotNull tells the API description which values are always present.
	 *
	 * @param emailsOn whether the store sends emails about orders, so asking for an address makes sense
	 * @param chatOn whether visitors can ask the AI assistant
	 */
	record PublicStore(@NotNull String name, String address, String phone, String email, Integer deliveryFee,
			@NotNull Boolean checkoutOpen, @NotNull List<PaymentMethod> paymentMethods,
			@NotNull Boolean emailsOn, String policies, @NotNull Boolean chatOn) {
	}

	record OwnerSettings(@NotNull String name, String address, String phone, String email,
			Integer deliveryFee, Integer freeDeliveryFrom, @NotNull BankDetails bank, String policies) {
	}

	record SettingsInput(
			@NotBlank @Size(max = 100) String name,
			@Size(max = 200) String address,
			@NotBlank @Pattern(regexp = "\\s*(\\+?[0-9][0-9 .-]{6,18}[0-9])?\\s*") String phone,
			@Email @Size(max = 254) String email,
			@Min(0) @Max(10_000_000) Integer deliveryFee,
			@Min(0) @Max(100_000_000) Integer freeDeliveryFrom,
			@Valid BankDetails bank,
			@Size(max = 6000) String policies) {
	}

	private final StoreService store;
	private final MailProperties mail;
	private final ChatProperties chat;

	StoreController(StoreService store, MailProperties mail, ChatProperties chat) {
		this.store = store;
		this.mail = mail;
		this.chat = chat;
	}

	@GetMapping("/store")
	PublicStore publicStore() {
		StoreSettings settings = store.settings();
		return new PublicStore(settings.name(), settings.address(), settings.phone(), settings.email(),
				settings.deliveryFee(), settings.isCheckoutOpen(), settings.paymentMethods(),
				mail.enabled(), settings.policies(), chat.enabled());
	}

	@GetMapping("/admin/settings")
	OwnerSettings settings() {
		StoreSettings settings = store.settings();
		return new OwnerSettings(settings.name(), settings.address(), settings.phone(), settings.email(),
				settings.deliveryFee(), settings.freeDeliveryFrom(), settings.bank(), settings.policies());
	}

	@PutMapping("/admin/settings")
	OwnerSettings save(@Valid @RequestBody SettingsInput input) {
		store.save(input.name(), input.address(), input.phone(), input.email(), input.deliveryFee(),
				input.freeDeliveryFrom(), input.bank(), input.policies());
		return settings();
	}
}
