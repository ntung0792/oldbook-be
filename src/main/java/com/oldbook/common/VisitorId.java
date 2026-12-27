package com.oldbook.common;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

/** Turns a network address into an anonymous value. Without the secret key it cannot be traced back. */
@Component
public class VisitorId {

	private static final String IPV4 = "((25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(?!$)|$)){4}";
	private static final String IPV6_CHARACTERS = "[0-9a-fA-F:.]*:[0-9a-fA-F:.]*";

	private final SecretKeySpec key;

	VisitorId(VisitorProperties properties) {
		this.key = new SecretKeySpec(properties.key().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
	}

	public String of(String networkAddress) {
		return hash(normalize(networkAddress));
	}

	/** A value that nobody can calculate without the secret key. Different purposes give different values. */
	public String hash(String purpose, String text) {
		return hash((purpose + ":" + text).getBytes(StandardCharsets.UTF_8));
	}

	private String hash(byte[] value) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(key);
			return HexFormat.of().formatHex(mac.doFinal(value));
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private static byte[] normalize(String address) {
		// Java looks up anything else on the network, even 999.999.999.999. It never looks up text with a colon.
		if (address.matches(IPV4) || address.matches(IPV6_CHARACTERS)) {
			try {
				InetAddress parsed = InetAddress.getByName(address);
				// One IPv6 connection owns a whole /64 range, so the rest of the address is ignored.
				return parsed instanceof Inet6Address ? Arrays.copyOf(parsed.getAddress(), 8) : parsed.getAddress();
			}
			catch (UnknownHostException e) {
				// Not a valid address. It is used as it is.
			}
		}
		return address.getBytes(StandardCharsets.UTF_8);
	}
}
