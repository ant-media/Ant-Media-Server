package io.antmedia.console.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

import io.antmedia.console.datastore.AbstractConsoleDataStore;
import io.antmedia.console.security.PasswordService;
import io.antmedia.datastore.db.types.User;
import io.antmedia.datastore.db.types.UserType;
import io.antmedia.test.UnitTestBase;

@Tag("fast")
class CommonRestServicePasswordTest extends UnitTestBase<CommonRestService> {

	private static final String EMAIL = "admin@example.com";
	private final String md5HashedPassword = PasswordService.getMD5Hash("password");
	private final Argon2PasswordEncoder encoder = new Argon2PasswordEncoder(8, 16, 1, 16, 1);
	private final PasswordService passwordService = new PasswordService(encoder);
	private AbstractConsoleDataStore dataStore;
	private MockHttpServletRequest request;

	@BeforeEach
	void setUp() {
		dataStore = mock(AbstractConsoleDataStore.class);
		request = new MockHttpServletRequest();
		classUnderTest = new CommonRestService() {
			@Override
			public boolean sendUserInfo(String email, String firstname, String lastname, String scope,
					String userType, Map<String, String> appNameUserTypeMap) {
				return true;
			}
		};
		classUnderTest.dataStore = dataStore;
		classUnderTest.setPasswordService(passwordService);
		classUnderTest.setRequestForTest(request);
	}

	@ParameterizedTest
	@CsvSource({"true,true", "true,false", "false,true", "false,false"})
	void shouldCreateAndAuthenticateAcrossClients(boolean initialUser, boolean console) {
		String submitted = console ? md5HashedPassword : "password";
		User storedUser = user(submitted);
		when(dataStore.addUser(storedUser)).thenReturn(true);
		when(dataStore.getUser(EMAIL)).thenReturn(storedUser);

		assertThat((initialUser ? classUnderTest.addInitialUser(storedUser) : classUnderTest.addUser(storedUser))
				.isSuccess()).isTrue();
		assertStoredCredential(storedUser, PasswordService.getMD5Hash(submitted));
		assertThat(classUnderTest.authenticateUser(user("password")).isSuccess()).isTrue();
		request.getSession().invalidate();
		assertThat(classUnderTest.authenticateUser(user(md5HashedPassword)).isSuccess()).isTrue();
		assertThat(CommonRestService.isAuthenticated(request.getSession())).isTrue();
		assertThat(request.getSession().getAttribute(CommonRestService.USER_PASSWORD)).isEqualTo("authenticated");
		verify(dataStore, never()).editUser(any());
	}

	@ParameterizedTest
	@CsvSource({"true,true", "true,false", "false,true", "false,false"})
	void shouldMigrateOnceAcrossConsoleAndRestLogins(boolean doubleMd5, boolean consoleFirst) {
		String legacy = doubleMd5 ? PasswordService.getMD5Hash(md5HashedPassword) : md5HashedPassword;
		User storedUser = user(legacy);
		when(dataStore.getUser(EMAIL)).thenReturn(storedUser);
		when(dataStore.editUser(storedUser)).thenReturn(true);

		String first = consoleFirst ? md5HashedPassword : "password";
		String second = consoleFirst ? "password" : md5HashedPassword;
		assertThat(classUnderTest.authenticateUser(user(first)).isSuccess()).isTrue();
		assertStoredCredential(storedUser, legacy);
		String migratedHash = storedUser.getPassword();
		request.getSession().invalidate();
		assertThat(classUnderTest.authenticateUser(user(second)).isSuccess()).isTrue();
		request.getSession().invalidate();
		assertThat(classUnderTest.authenticateUser(user(first)).isSuccess()).isTrue();
		assertThat(storedUser.getPassword()).isEqualTo(migratedHash);
		verify(dataStore, times(1)).editUser(storedUser);
	}

	@Test
	void shouldMigrateHexPlaintextWithoutGuessingTheFormat() {
		String plaintext = "abcdef1234567890abcdef1234567890";
		String digest = PasswordService.getMD5Hash(plaintext);
		User legacy = user(digest);
		when(dataStore.getUser(EMAIL)).thenReturn(legacy);
		when(dataStore.editUser(legacy)).thenReturn(true);
		assertThat(classUnderTest.authenticateUser(user(plaintext)).isSuccess()).isTrue();
		assertStoredCredential(legacy, digest);
		request.getSession().invalidate();
		assertThat(classUnderTest.authenticateUser(user(digest)).isSuccess()).isTrue();
		verify(dataStore, times(1)).editUser(legacy);
	}

	@Test
	void shouldNotMigrateLegacyPasswordAfterFailedLogin() {
		User storedUser = user(PasswordService.getMD5Hash(md5HashedPassword));
		when(dataStore.getUser(EMAIL)).thenReturn(storedUser);

		assertThat(classUnderTest.authenticateUser(user(PasswordService.getMD5Hash("wrong-password"))).isSuccess()).isFalse();
		assertThat(storedUser.getPassword()).isEqualTo(PasswordService.getMD5Hash(md5HashedPassword));
		verify(dataStore, never()).editUser(any());
	}

	@ParameterizedTest
	@ValueSource(strings = {"md5", "doubleMd5", "argon2"})
	void shouldChangePasswordUsingClientMd5(String format) {
		String storedPassword = switch (format) {
			case "md5" -> md5HashedPassword;
			case "doubleMd5" -> PasswordService.getMD5Hash(md5HashedPassword);
			default -> passwordService.hash(md5HashedPassword);
		};
		User storedUser = user(storedPassword);
		when(dataStore.getUser(EMAIL)).thenReturn(storedUser);
		when(dataStore.editUser(storedUser)).thenReturn(true);
		String newMd5HashedPassword = PasswordService.getMD5Hash("new-password");
		User changeRequest = user(md5HashedPassword);
		changeRequest.setNewPassword(newMd5HashedPassword);

		assertThat(classUnderTest.changeUserPasswordInternal(EMAIL, changeRequest).isSuccess()).isTrue();
		assertStoredCredential(storedUser, PasswordService.getMD5Hash(newMd5HashedPassword));
		assertThat(passwordService.verify(md5HashedPassword, storedUser.getPassword()).isVerified()).isFalse();
		assertThat(passwordService.verify("password", storedUser.getPassword()).isVerified()).isFalse();
		assertThat(classUnderTest.authenticateUser(user(newMd5HashedPassword)).isSuccess()).isTrue();
		request.getSession().invalidate();
		assertThat(classUnderTest.authenticateUser(user("new-password")).isSuccess()).isTrue();
	}

	@Test
	void shouldHashClientMd5WhenAdminResetsPassword() {
		request.getSession().setAttribute(CommonRestService.USER_EMAIL, "other-admin@example.com");
		User editedUser = user(null);
		editedUser.setNewPassword(md5HashedPassword);
		when(dataStore.doesUsernameExist(EMAIL)).thenReturn(true);
		when(dataStore.editUser(editedUser)).thenReturn(true);

		assertThat(classUnderTest.editUser(editedUser).isSuccess()).isTrue();
		assertStoredCredential(editedUser, PasswordService.getMD5Hash(md5HashedPassword));
		assertThat(editedUser.getNewPassword()).isNull();
	}

	private User user(String password) {
		return new User(EMAIL, password, UserType.ADMIN, CommonRestService.SCOPE_SYSTEM,
				Map.of(CommonRestService.SCOPE_SYSTEM, UserType.ADMIN.toString()));
	}

	private void assertStoredCredential(User user, String expectedDigest) {
		assertThat(user.getPassword()).startsWith("$argon2id$");
		assertThat(encoder.matches(expectedDigest, user.getPassword())).isTrue();
		assertThat(passwordService.verify("wrong-password", user.getPassword()).isVerified()).isFalse();
		assertThat(passwordService.verify(PasswordService.getMD5Hash(expectedDigest), user.getPassword()).isVerified()).isFalse();
	}
}
