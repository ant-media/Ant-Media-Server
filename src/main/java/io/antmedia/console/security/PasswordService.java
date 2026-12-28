package io.antmedia.console.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import org.apache.commons.codec.binary.Hex;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

/** Verifies console and REST credentials against legacy and salted Argon2id records. */
public class PasswordService {

	private static final String ARGON2_PREFIX = "$argon2";

	private final Argon2PasswordEncoder argon2PasswordEncoder;

	public PasswordService() {
		this(new Argon2PasswordEncoder(16, 32, 2, 65536, 3));
	}

	public PasswordService(Argon2PasswordEncoder argon2PasswordEncoder) {
		this.argon2PasswordEncoder = argon2PasswordEncoder;
	}

	// Apply the same server-side MD5 step as legacy writes before wrapping with Argon2id.
	public String hashSubmittedPassword(String credential) {
		return hash(getMD5Hash(credential));
	}

	public String hash(String credential) {
		return argon2PasswordEncoder.encode(credential);
	}

	public PasswordVerificationResult verify(String credential, String storedPassword) {
		if (credential == null || storedPassword == null) {
			return PasswordVerificationResult.failed();
		}

		// Migration wraps the old database value. Keep the same client formats
		// on both sides of the upgrade, including double MD5 from older panels.
		boolean argon2 = isArgon2Hash(storedPassword);
		String md5 = getMD5Hash(credential);
		try {
			boolean verified = matches(credential, storedPassword, argon2) // Dashboard login for a REST-created account (single MD5)
					|| matches(md5, storedPassword, argon2) // Backward compatibility when creation and login use the same client format
					|| matches(getMD5Hash(md5), storedPassword, argon2); // Plain REST login for a dashboard-created account (double MD5)
			return new PasswordVerificationResult(verified, verified && !argon2);
		}
		catch (IllegalArgumentException e) {
			return PasswordVerificationResult.failed();
		}
	}

	private boolean matches(String candidate, String storedPassword, boolean argon2) {
		return argon2 ? argon2PasswordEncoder.matches(candidate, storedPassword) : storedPassword.equals(candidate);
	}

	public boolean isArgon2Hash(String storedPassword) {
		return storedPassword != null && storedPassword.startsWith(ARGON2_PREFIX);
	}

	public static String getMD5Hash(String pass) {
		String passResult;
		try {
			MessageDigest m = MessageDigest.getInstance("MD5");
			m.reset();
			m.update(pass.getBytes(StandardCharsets.UTF_8));
			byte[] digestResult = m.digest();
			passResult = Hex.encodeHexString(digestResult);
		} catch (NoSuchAlgorithmException e) {
            // MD5 is guaranteed to be present in the JDK
            throw new IllegalStateException(e);
		}
		return passResult;
	}

	public static class PasswordVerificationResult {
		private final boolean verified;
		private final boolean needsRehash;

		public PasswordVerificationResult(boolean verified, boolean needsRehash) {
			this.verified = verified;
			this.needsRehash = needsRehash;
		}

		public static PasswordVerificationResult failed() {
			return new PasswordVerificationResult(false, false);
		}

		public boolean isVerified() {
			return verified;
		}

		public boolean isNeedsRehash() {
			return needsRehash;
		}
	}
}
