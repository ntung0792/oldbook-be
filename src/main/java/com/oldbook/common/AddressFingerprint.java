package com.oldbook.common;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Turns a network address into a keyed fingerprint, so that limits can be counted without keeping
 * the address. The key is random, lives only in memory and is replaced every day.
 */
@Component
public class AddressFingerprint {

	private volatile SecretKeySpec key = newKey();

	public String of(String address) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(key);
			return HexFormat.of().formatHex(mac.doFinal(network(address)), 0, 16);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	@Scheduled(cron = "0 0 0 * * *")
	void replaceKey() {
		key = newKey();
	}

	/** One household usually has a whole IPv6 /64, so addresses in it count as one. */
	private static byte[] network(String address) {
		try {
			if (!address.matches("[0-9a-fA-F:.]+(%.*)?")) {
				return new byte[0]; // never look up a name
			}
			InetAddress parsed = InetAddress.getByName(address);
			byte[] bytes = parsed.getAddress();
			return parsed instanceof Inet6Address ? Arrays.copyOf(bytes, 8) : bytes;
		}
		catch (UnknownHostException ex) {
			return new byte[0];
		}
	}

	private static SecretKeySpec newKey() {
		byte[] bytes = new byte[32];
		new SecureRandom().nextBytes(bytes);
		return new SecretKeySpec(bytes, "HmacSHA256");
	}
}
