package io.antmedia.security;

import static io.antmedia.rest.model.SslConfigurationType.ANTMEDIA_SUBDOMAIN;
import static io.antmedia.rest.model.SslConfigurationType.CUSTOM_CERTIFICATE;
import static io.antmedia.rest.model.SslConfigurationType.CUSTOM_DOMAIN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.junit.jupiter.api.Assumptions.assumingThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigInteger;
import java.net.ConnectException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import javax.naming.directory.BasicAttributes;
import javax.naming.directory.InitialDirContext;

import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.io.FileUtils;
import org.apache.tomcat.util.net.jsse.PEMFile;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.openssl.PKCS8Generator;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;
import org.bouncycastle.openssl.jcajce.JcaPKCS8Generator;
import org.bouncycastle.openssl.jcajce.JceOpenSSLPKCS8EncryptorBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.shredzone.acme4j.util.KeyPairUtils;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import io.antmedia.UrlQueryUtils;
import io.antmedia.rest.model.Result;
import io.antmedia.settings.ServerSettings;
import io.antmedia.test.UnitTestBase;

@Tag("fast")
class SslConfiguratorTest extends UnitTestBase<SslConfigurator> {

	// SslConfigurator works in conf/ of the working directory, like the server does in its install directory
	private static final Path CONF = Paths.get("conf");
	private static final Path RED5_PROPERTIES = CONF.resolve("red5.properties");
	private static final Path JEE_CONTAINER = CONF.resolve("jee-container.xml");
	private static final Path FULL_CHAIN = CONF.resolve("fullchain.pem");
	private static final Path CHAIN = CONF.resolve("chain.pem");
	private static final Path PRIVATE_KEY = CONF.resolve("privkey.pem");
	private static final Path KEYSTORE = CONF.resolve("keystore.jks");
	private static final Path ACME_ACCOUNT_KEY = CONF.resolve("acme_account.pem");

	private static final String DOMAIN = "ams.example.com";
	private static final String LETS_ENCRYPT = "C=US,O=Let's Encrypt,CN=R11";
	private static final String LETS_ENCRYPT_STAGING = "C=US,O=(STAGING) Let's Encrypt,CN=(STAGING) Ersatz Edamame E1";
	private static final String OTHER_CA = "C=US,O=Example CA,CN=Example CA";
	// nothing listens there, every order fails with ORDERED, also one that a test makes by mistake
	private static final String UNREACHABLE_ACME_SERVER = "acme://pebble/localhost:1";
	private static final String ORDERED = "Let's Encrypt error for " + DOMAIN + ": ";
	private static final String IN_PROGRESS = "SSL configuration is already in progress";
	private static final long RETRY_DELAY_MS = TimeUnit.MINUTES.toMillis(15);

	private record TestCertificate(X509Certificate certificate, PrivateKey key, byte[] fullChain, byte[] privateKey) {
	}

	@BeforeEach
	void setUp() throws IOException {
		FileUtils.deleteDirectory(CONF.toFile());
		Files.createDirectories(CONF);
		Files.copy(Paths.get("src/main/server/conf/red5.properties"), RED5_PROPERTIES);
		Files.copy(Paths.get("src/main/server/conf/jee-container.xml"), JEE_CONTAINER);
		System.setProperty("acme.server", UNREACHABLE_ACME_SERVER);
		classUnderTest = new SslConfigurator(new ServerSettings());
		classUnderTest.challengePort = 0;
	}

	@AfterEach
	void tearDown() throws IOException {
		SslConfigurator.running.set(false);
		System.clearProperty("acme.server");
		FileUtils.deleteDirectory(CONF.toFile());
	}

	@Test
	void testUploadedCertificateIsInstalled() throws Exception {
		Files.setPosixFilePermissions(RED5_PROPERTIES, PosixFilePermissions.fromString("rw-rw-r--"));
		String jeeContainer = Files.readString(JEE_CONTAINER);
		TestCertificate rsa = certificate("RSA", OTHER_CA, DOMAIN, Duration.ofDays(1), Duration.ofDays(365));

		Result result = classUnderTest.configure(CUSTOM_CERTIFICATE, DOMAIN, new ByteArrayInputStream(rsa.fullChain()),
				new ByteArrayInputStream(rsa.privateKey()), new ByteArrayInputStream(rsa.fullChain()));

		assertThat(result.isSuccess()).isTrue();
		assertThat(FULL_CHAIN).hasBinaryContent(rsa.fullChain());
		assertThat(CHAIN).hasBinaryContent(rsa.fullChain());
		assertThat(PRIVATE_KEY).hasBinaryContent(rsa.privateKey());
		KeyStore keyStore = KeyStore.getInstance(KEYSTORE.toFile(), DOMAIN.toCharArray());
		assertThat(keyStore.getCertificateChain("tomcat")).containsExactly(rsa.certificate());
		assertThat(keyStore.getKey("tomcat", DOMAIN.toCharArray())).isEqualTo(rsa.key());
		assertThat(KeyStore.getInstance(CONF.resolve("truststore.jks").toFile(), DOMAIN.toCharArray()).getCertificate("tomcat"))
				.isEqualTo(rsa.certificate());
		assertThat(red5Properties()).containsEntry("server.name", DOMAIN).containsEntry("rtmps.enabled", "true")
				.containsEntry("rtmps.keystorepass", DOMAIN).containsEntry("rtmps.truststorepass", DOMAIN)
				.containsEntry("server.ssl_auto_renewal", "false").containsEntry("http.port", "5080");
		assertThat(JEE_CONTAINER).hasContent(jeeContainer.replace("<!-- https start", "<!-- https start -->")
				.replace("https end -->", "<!-- https end -->"));
		// private files are for the server user only, the others keep the mode they had
		assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(PRIVATE_KEY))).isEqualTo("rw-------");
		assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(KEYSTORE))).isEqualTo("rw-------");
		assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(FULL_CHAIN))).isEqualTo("rw-r--r--");
		assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(RED5_PROPERTIES))).isEqualTo("rw-rw-r--");
		assertThat(CONF.toFile().list()).containsExactlyInAnyOrder("red5.properties", "jee-container.xml", "fullchain.pem", "chain.pem",
				"privkey.pem", "keystore.jks", "truststore.jks");
		// nothing rewrites the files until the server restarts
		assertThat(classUnderTest.configure(CUSTOM_DOMAIN, DOMAIN, null, null, null).getMessage()).isEqualTo(IN_PROGRESS);

		SslConfigurator.running.set(false);
		String httpsEnabled = Files.readString(JEE_CONTAINER);
		TestCertificate ec = certificate("EC", OTHER_CA, "other.example.com", Duration.ofDays(1), Duration.ofDays(365));

		result = classUnderTest.configure(CUSTOM_CERTIFICATE, "other.example.com", new ByteArrayInputStream(ec.fullChain()),
				new ByteArrayInputStream(ec.privateKey()), new ByteArrayInputStream(ec.fullChain()));

		assertThat(result.isSuccess()).isTrue();
		assertThat(KeyStore.getInstance(KEYSTORE.toFile(), "other.example.com".toCharArray()).getCertificateChain("tomcat"))
				.containsExactly(ec.certificate());
		assertThat(red5Properties()).containsEntry("server.name", "other.example.com");
		assertThat(JEE_CONTAINER).hasContent(httpsEnabled);
	}

	@Test
	void testInvalidUploadIsRejected() throws Exception {
		TestCertificate certificate = certificate("RSA", OTHER_CA, DOMAIN, Duration.ofDays(1), Duration.ofDays(365));
		byte[] otherKey = certificate("RSA", OTHER_CA, DOMAIN, Duration.ofDays(1), Duration.ofDays(365)).privateKey();
		byte[] ecKey = certificate("EC", OTHER_CA, DOMAIN, Duration.ofDays(1), Duration.ofDays(365)).privateKey();
		byte[] encryptedKey = pem(new JcaPKCS8Generator(certificate.key(),
				new JceOpenSSLPKCS8EncryptorBuilder(PKCS8Generator.AES_256_CBC).setPassword("secret".toCharArray()).build()));
		byte[] garbage = "not a PEM file".getBytes(StandardCharsets.US_ASCII);
		byte[] tooLarge = new byte[1024 * 1024 + 1];
		String notPem = "Full chain file should have the certificate and private key file should have the private key in PEM format";
		record Upload(byte[] fullChain, byte[] privateKey, byte[] chain, String error) {
		}
		Map<String, String> before = snapshot();

		for (Upload upload : List.of(
				new Upload(certificate.fullChain(), otherKey, certificate.fullChain(), "Private key does not match the certificate"),
				new Upload(certificate.fullChain(), ecKey, certificate.fullChain(), "Private key does not match the certificate"),
				new Upload(certificate.fullChain(), garbage, certificate.fullChain(), notPem),
				new Upload(garbage, certificate.privateKey(), certificate.fullChain(), notPem),
				new Upload(certificate.fullChain(), encryptedKey, certificate.fullChain(), "A password is required to decrypt the private key"),
				new Upload(tooLarge, certificate.privateKey(), certificate.fullChain(), "Full chain file is larger than 1 MB"),
				new Upload(certificate.fullChain(), certificate.privateKey(), tooLarge, "Chain file is larger than 1 MB"))) {
			Result result = classUnderTest.configure(CUSTOM_CERTIFICATE, DOMAIN, new ByteArrayInputStream(upload.fullChain()),
					new ByteArrayInputStream(upload.privateKey()), new ByteArrayInputStream(upload.chain()));

			// a failed run releases the lock, so the next upload gets its own error and not "already in progress"
			assertThat(result.isSuccess()).isFalse();
			assertThat(result.getMessage()).isEqualTo(upload.error());
			assertThat(snapshot()).isEqualTo(before);
		}
	}

	@Test
	void testOnlyOneConfigurationRunsAtATime() throws Exception {
		CountDownLatch reading = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		// keeps the first upload running until the second request is answered
		InputStream blockingUpload = new InputStream() {
			@Override
			public int read() throws IOException {
				reading.countDown();
				try {
					release.await();
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new InterruptedIOException();
				}
				return -1;
			}
		};
		CompletableFuture<Result> first = CompletableFuture.supplyAsync(() -> classUnderTest.configure(CUSTOM_CERTIFICATE, DOMAIN,
				blockingUpload, InputStream.nullInputStream(), InputStream.nullInputStream()));
		assertThat(reading.await(10, TimeUnit.SECONDS)).isTrue();

		// every request has its own SslConfigurator, the lock is shared
		assertThat(new SslConfigurator(new ServerSettings()).configure(CUSTOM_DOMAIN, DOMAIN, null, null, null).getMessage()).isEqualTo(IN_PROGRESS);

		release.countDown();
		assertThat(first.get(10, TimeUnit.SECONDS).getMessage()).startsWith("Full chain file should have the certificate");
		TestCertificate certificate = certificate("RSA", OTHER_CA, DOMAIN, Duration.ofDays(1), Duration.ofDays(365));
		assertThat(classUnderTest.configure(CUSTOM_CERTIFICATE, DOMAIN, new ByteArrayInputStream(certificate.fullChain()),
				new ByteArrayInputStream(certificate.privateKey()), new ByteArrayInputStream(certificate.fullChain())).isSuccess()).isTrue();
	}

	@Test
	void testSetupStopsWhenFilesCanNotBeChanged() throws Exception {
		TestCertificate certificate = certificate("RSA", OTHER_CA, DOMAIN, Duration.ofDays(1), Duration.ofDays(365));
		Path backup = CONF.resolve("red5.properties.ssl.bak");
		Files.createFile(backup);
		Map<String, String> before = snapshot();

		Result result = classUnderTest.configure(CUSTOM_CERTIFICATE, DOMAIN, new ByteArrayInputStream(certificate.fullChain()),
				new ByteArrayInputStream(certificate.privateKey()), new ByteArrayInputStream(certificate.fullChain()));

		assertThat(result.getMessage()).isEqualTo(backup.toAbsolutePath() + " is left from an SSL setup that did not finish. Please check "
				+ RED5_PROPERTIES.toAbsolutePath() + ", restore it from this backup if needed, then delete the backup.");
		assertThat(snapshot()).isEqualTo(before);

		Files.delete(backup);
		Files.setPosixFilePermissions(JEE_CONTAINER, PosixFilePermissions.fromString("r--r--r--"));
		boolean ordinaryUser = !Files.isWritable(JEE_CONTAINER);
		Result readOnlyFile = classUnderTest.configure(CUSTOM_DOMAIN, DOMAIN, null, null, null);
		Files.setPosixFilePermissions(JEE_CONTAINER, PosixFilePermissions.fromString("rw-r--r--"));
		Files.setPosixFilePermissions(CONF, PosixFilePermissions.fromString("r-xr-xr-x"));
		Result readOnlyConf = classUnderTest.configure(CUSTOM_DOMAIN, DOMAIN, null, null, null);
		Files.setPosixFilePermissions(CONF, PosixFilePermissions.fromString("rwxr-xr-x"));

		// root can change them anyway
		assumingThat(ordinaryUser, () -> {
			assertThat(readOnlyFile.getMessage())
					.isEqualTo(JEE_CONTAINER.toAbsolutePath() + " can not be changed by Ant Media Server. Please check its owner and permissions.");
			assertThat(readOnlyConf.getMessage())
					.isEqualTo(CONF.toAbsolutePath() + " is not writable by Ant Media Server. Please check its owner and permissions.");
		});

		// a temporary file left by a stopped run does not block the next one
		Path temporary = CONF.resolve("jee-container.xml.ssl.tmp");
		Files.writeString(temporary, "left from a stopped run");
		result = classUnderTest.configure(CUSTOM_CERTIFICATE, DOMAIN, new ByteArrayInputStream(certificate.fullChain()),
				new ByteArrayInputStream(certificate.privateKey()), new ByteArrayInputStream(certificate.fullChain()));
		assertThat(result.isSuccess()).isTrue();
		assertThat(temporary).doesNotExist();
	}

	@Test
	void testFailedWriteChangesNothing() throws Exception {
		Files.write(FULL_CHAIN, certificate("RSA", OTHER_CA, DOMAIN, Duration.ofDays(100), Duration.ofDays(10)).fullChain());
		Files.setPosixFilePermissions(FULL_CHAIN, PosixFilePermissions.fromString("rw-r-----"));
		Files.setLastModifiedTime(FULL_CHAIN, FileTime.from(Instant.parse("2025-01-01T00:00:00Z")));
		// a file can not be moved over a directory, writing fails after the files before it are replaced
		Path truststore = CONF.resolve("truststore.jks");
		Files.createDirectory(truststore);
		Files.writeString(truststore.resolve("file"), "keeps the directory from being replaced");
		Map<String, String> before = snapshot();
		TestCertificate certificate = certificate("RSA", OTHER_CA, DOMAIN, Duration.ofDays(1), Duration.ofDays(365));

		Result result = classUnderTest.configure(CUSTOM_CERTIFICATE, DOMAIN, new ByteArrayInputStream(certificate.fullChain()),
				new ByteArrayInputStream(certificate.privateKey()), new ByteArrayInputStream(certificate.fullChain()));

		assertThat(result.isSuccess()).isFalse();
		assertThat(result.getMessage()).startsWith("SSL files can not be saved, writing " + truststore.toAbsolutePath() + " failed: ")
				.endsWith(". Nothing is changed.");
		// fullchain.pem is moved back from its backup, the files that were not there are removed
		assertThat(snapshot()).isEqualTo(before);

		FileUtils.deleteDirectory(truststore.toFile());
		result = classUnderTest.configure(CUSTOM_CERTIFICATE, DOMAIN, new ByteArrayInputStream(certificate.fullChain()),
				new ByteArrayInputStream(certificate.privateKey()), new ByteArrayInputStream(certificate.fullChain()));
		assertThat(result.isSuccess()).isTrue();
	}

	@Test
	void testValidLetsEncryptCertificateIsReused() throws Exception {
		// the domain is compared without case, like DNS does
		TestCertificate valid = certificate("RSA", LETS_ENCRYPT, DOMAIN.toUpperCase(), Duration.ofDays(10), Duration.ofDays(80));
		writeInstalledCertificate(valid);

		assertThat(classUnderTest.configure(CUSTOM_DOMAIN, DOMAIN, null, null, null).isSuccess()).isTrue();
		assertThat(red5Properties()).containsEntry("server.name", DOMAIN).containsEntry("server.ssl_auto_renewal", "true");
		assertThat(KeyStore.getInstance(KEYSTORE.toFile(), DOMAIN.toCharArray()).getCertificateChain("tomcat")).containsExactly(valid.certificate());
		assertThat(ACME_ACCOUNT_KEY).doesNotExist();

		// the free subdomain of a licensed server is taken from the installed certificate
		SslConfigurator.running.set(false);
		ServerSettings licensed = new ServerSettings();
		licensed.setLicenceKey("licence-key");
		SslConfigurator subdomainConfigurator = new SslConfigurator(licensed);
		subdomainConfigurator.challengePort = 0;
		writeInstalledCertificate(certificate("RSA", LETS_ENCRYPT, "ams-1234.antmedia.cloud", Duration.ofDays(10), Duration.ofDays(80)));
		Files.writeString(RED5_PROPERTIES, "rtmps.keystorepass=ams-1234.antmedia.cloud\n");

		assertThat(subdomainConfigurator.configure(ANTMEDIA_SUBDOMAIN, null, null, null, null).isSuccess()).isTrue();
		assertThat(red5Properties()).containsEntry("server.name", "ams-1234.antmedia.cloud");

		// everything else is ordered again
		SslConfigurator.running.set(false);
		for (TestCertificate notReusable : List.of(
				certificate("RSA", LETS_ENCRYPT_STAGING, DOMAIN, Duration.ofDays(10), Duration.ofDays(80)),
				certificate("RSA", LETS_ENCRYPT, DOMAIN, Duration.ofDays(60), Duration.ofDays(30)),
				certificate("RSA", LETS_ENCRYPT, "other.example.com", Duration.ofDays(10), Duration.ofDays(80)),
				certificate("RSA", OTHER_CA, DOMAIN, Duration.ofDays(10), Duration.ofDays(80)))) {
			writeInstalledCertificate(notReusable);
			assertThat(classUnderTest.configure(CUSTOM_DOMAIN, DOMAIN, null, null, null).getMessage()).startsWith(ORDERED);
		}
		writeInstalledCertificate(valid);
		Files.write(PRIVATE_KEY, certificate("RSA", LETS_ENCRYPT, DOMAIN, Duration.ofDays(10), Duration.ofDays(80)).privateKey());
		assertThat(classUnderTest.configure(CUSTOM_DOMAIN, DOMAIN, null, null, null).getMessage()).startsWith(ORDERED);
		writeInstalledCertificate(valid);
		Files.delete(PRIVATE_KEY);
		assertThat(classUnderTest.configure(CUSTOM_DOMAIN, DOMAIN, null, null, null).getMessage()).startsWith(ORDERED);
		writeInstalledCertificate(valid);
		Files.delete(CHAIN);
		assertThat(classUnderTest.configure(CUSTOM_DOMAIN, DOMAIN, null, null, null).getMessage()).startsWith(ORDERED);
	}

	@Test
	void testLetsEncryptSetupErrors() throws Exception {
		try (ServerSocket busy = new ServerSocket(0)) {
			classUnderTest.challengePort = busy.getLocalPort();
			assertThat(classUnderTest.configure(CUSTOM_DOMAIN, DOMAIN, null, null, null).getMessage())
					.isEqualTo("Port 80 is currently in use. Please stop the service using port 80 to proceed with Let's Encrypt (Free SSL).");
		}
		classUnderTest.challengePort = 0;

		Map<String, String> before = snapshot();
		assertThat(classUnderTest.configure(CUSTOM_DOMAIN, DOMAIN, null, null, null).getMessage()).startsWith(ORDERED);
		// only the account key is kept, the next try signs in with the same account
		assertThat(snapshot()).containsAllEntriesOf(before).hasSize(before.size() + 1);
		assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(ACME_ACCOUNT_KEY))).isEqualTo("rw-------");
		byte[] accountKey = Files.readAllBytes(ACME_ACCOUNT_KEY);
		assertThat(classUnderTest.configure(CUSTOM_DOMAIN, DOMAIN, null, null, null).getMessage()).startsWith(ORDERED);
		assertThat(ACME_ACCOUNT_KEY).hasBinaryContent(accountKey);
		// a damaged one is replaced with a new account
		Files.writeString(ACME_ACCOUNT_KEY, "damaged");
		assertThat(classUnderTest.configure(CUSTOM_DOMAIN, DOMAIN, null, null, null).getMessage()).startsWith(ORDERED);
		assertThat(KeyPairUtils.readKeyPair(new StringReader(Files.readString(ACME_ACCOUNT_KEY))).getPublic()).isNotNull();

		assertThat(classUnderTest.configure(ANTMEDIA_SUBDOMAIN, null, null, null, null).getMessage())
				.isEqualTo("Please make sure you enter your license key and use the Enterprise edition.");
	}

	@Test
	void testLetsEncryptCertificateIsOrdered() throws Exception {
		// Pebble is Let's Encrypt's test server, it checks the domain on port 5002 and the container reaches the host there
		String domain = "host.testcontainers.internal";
		int challengePort;
		try (ServerSocket socket = new ServerSocket(0)) {
			challengePort = socket.getLocalPort();
		}
		Testcontainers.exposeHostPorts(Map.of(challengePort, 5002));
		try (GenericContainer<?> pebble = new GenericContainer<>(DockerImageName.parse("ghcr.io/letsencrypt/pebble:2.10.3"))
				.withEnv("PEBBLE_VA_NOSLEEP", "1").withEnv("PEBBLE_WFE_NONCEREJECT", "0").withExposedPorts(14000)) {
			pebble.start();
			System.setProperty("acme.server", "acme://pebble/" + pebble.getHost() + ":" + pebble.getMappedPort(14000));
			SslConfigurator configurator = new SslConfigurator(new ServerSettings());
			configurator.challengePort = challengePort;

			assertThat(configurator.configure(CUSTOM_DOMAIN, domain, null, null, null).isSuccess()).isTrue();

			List<X509Certificate> fullChain = new PEMFile(FULL_CHAIN.toAbsolutePath().toString()).getCertificates();
			assertThat(fullChain).hasSize(2);
			assertThat(fullChain.get(0).getSubjectAlternativeNames()).containsExactly(List.of(2, domain));
			// Tomcat reads chain.pem as SSLCertificateChainFile
			assertThat(new PEMFile(CHAIN.toAbsolutePath().toString()).getCertificates()).containsExactly(fullChain.get(1));
			assertThat(Files.readAllLines(CHAIN)).allMatch(line -> line.length() <= 64);
			assertThat(CHAIN).content().startsWith("-----BEGIN CERTIFICATE-----\n").endsWith("\n-----END CERTIFICATE-----\n");
			KeyStore keyStore = KeyStore.getInstance(KEYSTORE.toFile(), domain.toCharArray());
			assertThat(keyStore.getCertificateChain("tomcat")).containsExactlyElementsOf(fullChain);
			assertThat(keyStore.getKey("tomcat", domain.toCharArray())).isEqualTo(new PEMFile(PRIVATE_KEY.toAbsolutePath().toString()).getPrivateKey());
			assertThat(red5Properties()).containsEntry("server.name", domain).containsEntry("server.ssl_auto_renewal", "true");
			assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(ACME_ACCOUNT_KEY))).isEqualTo("rw-------");

			// a Pebble certificate is not from Let's Encrypt, so it is ordered again, with the same account
			SslConfigurator.running.set(false);
			byte[] accountKey = Files.readAllBytes(ACME_ACCOUNT_KEY);
			assertThat(configurator.configure(CUSTOM_DOMAIN, domain, null, null, null).isSuccess()).isTrue();
			assertThat(new PEMFile(FULL_CHAIN.toAbsolutePath().toString()).getCertificates().get(0).getSerialNumber())
					.isNotEqualTo(fullChain.get(0).getSerialNumber());
			assertThat(ACME_ACCOUNT_KEY).hasBinaryContent(accountKey);

			// as a normal user port 80 can not be opened, the setup goes on for servers that forward port 80 to the http port
			SslConfigurator.running.set(false);
			configurator.challengePort = 80;
			Map<String, String> before = snapshot();
			assertThat(configurator.configure(CUSTOM_DOMAIN, "unresolvable.example.com", null, null, null).getMessage())
					.startsWith("Let's Encrypt can not verify unresolvable.example.com on port 80. ");
			assertThat(snapshot()).isEqualTo(before);
		}
	}

	@Test
	void testFreeSubdomainIsCreated() throws Exception {
		HttpClient client = mock(HttpClient.class);
		HttpClient.Builder builder = mock(HttpClient.Builder.class, RETURNS_SELF);
		when(builder.build()).thenReturn(client);
		// checkip.amazonaws.com gives the public IP and route.antmedia.io creates the subdomain for it, Let's Encrypt can not be reached
		Map<String, HttpResponse<String>> answers = new HashMap<>();
		List<String> routeQueries = new ArrayList<>();
		when(client.send(any(), any())).thenAnswer(invocation -> {
			URI uri = invocation.<HttpRequest>getArgument(0).uri();
			if ("route.antmedia.io".equals(uri.getHost())) {
				routeQueries.add(uri.getRawQuery());
			}
			HttpResponse<String> answer = answers.get(uri.getHost());
			if (answer == null) {
				throw new ConnectException("Connection refused");
			}
			return answer;
		});
		ServerSettings licensed = new ServerSettings();
		licensed.setLicenceKey("licence-key");
		ServerSettings marketplace = new ServerSettings();
		marketplace.setBuildForMarket(true);

		try (MockedStatic<HttpClient> httpClient = mockStatic(HttpClient.class);
				MockedConstruction<InitialDirContext> dns = mockConstruction(InitialDirContext.class, (context, arguments) ->
						when(context.getAttributes(anyString(), any(String[].class))).thenReturn(new BasicAttributes("A", "203.0.113.10")))) {
			httpClient.when(HttpClient::newBuilder).thenReturn(builder);
			answers.put("checkip.amazonaws.com", response(200, "203.0.113.10\n"));
			answers.put("route.antmedia.io", response(200, ""));
			SslConfigurator configurator = new SslConfigurator(licensed);
			configurator.challengePort = 0;

			String message = configurator.configure(ANTMEDIA_SUBDOMAIN, null, null, null, null).getMessage();

			String query = routeQueries.get(0);
			String domain = UrlQueryUtils.getParamValues(query, "domain").get(0) + ".antmedia.cloud";
			assertThat(domain).matches("ams-\\d+\\.antmedia\\.cloud");
			assertThat(UrlQueryUtils.getParamValues(query, "ip")).containsExactly("203.0.113.10");
			assertThat(UrlQueryUtils.getParamValues(query, "license")).containsExactly("licence-key");
			// the subdomain resolves, so its certificate is ordered
			assertThat(message).startsWith("Let's Encrypt error for " + domain + ": ");

			configurator = new SslConfigurator(marketplace);
			configurator.challengePort = 0;
			configurator.configure(ANTMEDIA_SUBDOMAIN, null, null, null, null);
			assertThat(UrlQueryUtils.getParamValues(routeQueries.get(1), "license")).containsExactly("marketplace");

			// route.antmedia.io answers an error as the status or as the body
			record Service(int ipStatus, String ip, int routeStatus, String route, String error) {
			}
			for (Service service : List.of(
					new Service(503, "", 200, "", "Public IP address of the server can not be found"),
					new Service(200, " \n", 200, "", "Public IP address of the server can not be found"),
					new Service(200, "203.0.113.10", 401, "", "The license key is invalid."),
					new Service(200, "203.0.113.10", 200, "401", "The license key is invalid."),
					new Service(200, "203.0.113.10", 400, "", "The domain exists, please try again."),
					new Service(200, "203.0.113.10", 200, "400", "The domain exists, please try again."),
					new Service(200, "203.0.113.10", 500, "", "Free domain service returned HTTP 500. Please try again later."))) {
				answers.put("checkip.amazonaws.com", response(service.ipStatus(), service.ip()));
				answers.put("route.antmedia.io", response(service.routeStatus(), service.route()));

				assertThat(configurator.configure(ANTMEDIA_SUBDOMAIN, null, null, null, null).getMessage()).isEqualTo(service.error());
			}

			// stopping the server interrupts the requests and the DNS wait
			doThrow(new InterruptedException()).when(client).send(any(), any());
			assertThat(configurator.configure(ANTMEDIA_SUBDOMAIN, null, null, null, null).getMessage()).isEqualTo("SSL configuration is interrupted");
			assertThat(Thread.interrupted()).isTrue();
		}
	}

	@Test
	void testAutoRenewalIsScheduled() {
		ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
		try (MockedStatic<Executors> executors = mockStatic(Executors.class)) {
			executors.when(() -> Executors.newSingleThreadScheduledExecutor(any(ThreadFactory.class))).thenReturn(scheduler);

			classUnderTest.startAutoRenewal();

			ArgumentCaptor<ThreadFactory> threadFactory = ArgumentCaptor.forClass(ThreadFactory.class);
			executors.verify(() -> Executors.newSingleThreadScheduledExecutor(threadFactory.capture()));
			Thread thread = threadFactory.getValue().newThread(() -> {
			});
			assertThat(thread.getName()).isEqualTo("ssl-renewal");
			assertThat(thread.isDaemon()).isTrue();
		}
		// once a minute after the start, for servers that are off at night, then every day at 03:00
		verify(scheduler).schedule(any(Runnable.class), eq(TimeUnit.MINUTES.toMillis(1)), eq(TimeUnit.MILLISECONDS));
		ArgumentCaptor<Long> untilRenewalTime = ArgumentCaptor.forClass(Long.class);
		verify(scheduler).scheduleAtFixedRate(any(Runnable.class), untilRenewalTime.capture(), eq(TimeUnit.DAYS.toMillis(1)),
				eq(TimeUnit.MILLISECONDS));
		LocalTime firstCheck = LocalTime.now().plus(Duration.ofMillis(untilRenewalTime.getValue()));
		assertThat(Duration.between(LocalTime.of(3, 0), firstCheck).abs()).isLessThan(Duration.ofSeconds(5));
	}

	@Test
	void testRenewalLeavesOtherCertificatesAlone() throws Exception {
		SslConfigurator configurator = spy(classUnderTest);
		TestCertificate due = certificate("RSA", LETS_ENCRYPT, DOMAIN, Duration.ofDays(70), Duration.ofDays(20));

		// an uploaded certificate is renewed by its owner
		Files.writeString(RED5_PROPERTIES, "rtmps.keystorepass=" + DOMAIN + "\nserver.ssl_auto_renewal=false\n");
		Files.write(FULL_CHAIN, due.fullChain());
		configurator.renewCertificate(0);

		Files.writeString(RED5_PROPERTIES, "rtmps.keystorepass=" + DOMAIN + "\n");
		Files.delete(FULL_CHAIN);
		configurator.renewCertificate(0);

		for (TestCertificate notDue : List.of(
				certificate("RSA", OTHER_CA, DOMAIN, Duration.ofDays(70), Duration.ofDays(20)),
				certificate("RSA", LETS_ENCRYPT, "other.example.com", Duration.ofDays(70), Duration.ofDays(20)),
				certificate("RSA", LETS_ENCRYPT, DOMAIN, Duration.ofDays(60), Duration.ofDays(30).plusHours(1)))) {
			Files.write(FULL_CHAIN, notDue.fullChain());
			configurator.renewCertificate(0);
		}

		verify(configurator, never()).configure(any(), any(), any(), any(), any());
	}

	@Test
	void testDueCertificateIsRenewedAndRetried() throws Exception {
		SslConfigurator configurator = spy(classUnderTest);
		ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
		configurator.renewalScheduler = scheduler;
		doNothing().when(configurator).restartServer();
		// renewed when a third of the lifetime is left
		Files.write(FULL_CHAIN, certificate("RSA", LETS_ENCRYPT, DOMAIN, Duration.ofDays(60), Duration.ofDays(30)).fullChain());

		// servers set up by enable_ssl.sh have no server.ssl_auto_renewal, their certificates are renewed too
		Files.writeString(RED5_PROPERTIES, "rtmps.keystorepass=" + DOMAIN + "\n");
		doReturn(new Result(true)).when(configurator).configure(CUSTOM_DOMAIN, DOMAIN, null, null, null);
		configurator.renewCertificate(0);
		verify(configurator).restartServer();
		verifyNoInteractions(scheduler);

		Files.writeString(RED5_PROPERTIES, "rtmps.keystorepass=" + DOMAIN + "\nserver.ssl_auto_renewal=true\n");
		doReturn(new Result(false, "Let's Encrypt can not verify " + DOMAIN)).when(configurator).configure(CUSTOM_DOMAIN, DOMAIN, null, null, null);
		configurator.renewCertificate(0);
		ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
		verify(scheduler).schedule(retry.capture(), eq(RETRY_DELAY_MS), eq(TimeUnit.MILLISECONDS));
		retry.getValue().run();
		verify(configurator).renewCertificate(1);
		verify(scheduler, times(2)).schedule(any(Runnable.class), eq(RETRY_DELAY_MS), eq(TimeUnit.MILLISECONDS));
		// the third retry is the last one, the daily check tries again
		configurator.renewCertificate(3);
		verifyNoMoreInteractions(scheduler);
		verify(configurator, times(4)).configure(CUSTOM_DOMAIN, DOMAIN, null, null, null);
		verify(configurator).restartServer();

		// an exception would stop the daily schedule
		doThrow(new IllegalStateException("unexpected")).when(configurator).configure(any(), any(), any(), any(), any());
		assertThatNoException().isThrownBy(() -> configurator.renewCertificate(0));
		verifyNoMoreInteractions(scheduler);
	}

	private static TestCertificate certificate(String algorithm, String issuer, String domain, Duration age, Duration left) throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance(algorithm);
		generator.initialize("EC".equals(algorithm) ? 256 : 2048);
		KeyPair keys = generator.generateKeyPair();
		Instant now = Instant.now();
		X509Certificate certificate = new JcaX509CertificateConverter().getCertificate(new JcaX509v3CertificateBuilder(new X500Name(issuer),
				BigInteger.valueOf(now.toEpochMilli()), Date.from(now.minus(age)), Date.from(now.plus(left)), new X500Name("CN=" + domain),
				keys.getPublic())
				.addExtension(Extension.subjectAlternativeName, false, new GeneralNames(new GeneralName(GeneralName.dNSName, domain)))
				.build(new JcaContentSignerBuilder("EC".equals(algorithm) ? "SHA256withECDSA" : "SHA256withRSA").build(keys.getPrivate())));
		return new TestCertificate(certificate, keys.getPrivate(), pem(certificate), pem(new JcaPKCS8Generator(keys.getPrivate(), null)));
	}

	private static byte[] pem(Object object) throws IOException {
		StringWriter pem = new StringWriter();
		try (JcaPEMWriter writer = new JcaPEMWriter(pem)) {
			writer.writeObject(object);
		}
		return pem.toString().getBytes(StandardCharsets.US_ASCII);
	}

	@SuppressWarnings("unchecked")
	private static HttpResponse<String> response(int status, String body) {
		HttpResponse<String> response = mock(HttpResponse.class);
		when(response.statusCode()).thenReturn(status);
		when(response.body()).thenReturn(body);
		return response;
	}

	private static void writeInstalledCertificate(TestCertificate certificate) throws IOException {
		Files.write(FULL_CHAIN, certificate.fullChain());
		Files.write(CHAIN, certificate.fullChain());
		Files.write(PRIVATE_KEY, certificate.privateKey());
	}

	private static Properties red5Properties() throws IOException {
		Properties properties = new Properties();
		try (InputStream input = Files.newInputStream(RED5_PROPERTIES)) {
			properties.load(input);
		}
		return properties;
	}

	// content, mode and modification time of everything in conf/
	private static Map<String, String> snapshot() throws IOException {
		Map<String, String> files = new TreeMap<>();
		try (Stream<Path> paths = Files.walk(CONF)) {
			for (Path path : paths.toList()) {
				files.put(path.toString(), Files.isDirectory(path) ? "directory"
						: PosixFilePermissions.toString(Files.getPosixFilePermissions(path)) + " " + Files.getLastModifiedTime(path) + " "
								+ DigestUtils.sha256Hex(Files.readAllBytes(path)));
			}
		}
		return files;
	}
}
