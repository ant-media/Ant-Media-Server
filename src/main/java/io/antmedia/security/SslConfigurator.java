package io.antmedia.security;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringWriter;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Security;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import javax.naming.Context;
import javax.naming.NamingException;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;

import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.tomcat.util.net.jsse.PEMFile;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.shredzone.acme4j.Account;
import org.shredzone.acme4j.AccountBuilder;
import org.shredzone.acme4j.Authorization;
import org.shredzone.acme4j.Certificate;
import org.shredzone.acme4j.Order;
import org.shredzone.acme4j.Problem;
import org.shredzone.acme4j.Session;
import org.shredzone.acme4j.Status;
import org.shredzone.acme4j.challenge.Http01Challenge;
import org.shredzone.acme4j.exception.AcmeException;
import org.shredzone.acme4j.util.KeyPairUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.annotations.VisibleForTesting;
import com.sun.net.httpserver.HttpServer;

import io.antmedia.datastore.preference.PreferenceStore;
import io.antmedia.rest.model.Result;
import io.antmedia.rest.model.SslConfigurationType;
import io.antmedia.settings.ServerSettings;

public class SslConfigurator {

	private static final Logger logger = LoggerFactory.getLogger(SslConfigurator.class);

	private static final String RED5_PROPERTIES = "conf/red5.properties";
	private static final String JEE_CONTAINER = "conf/jee-container.xml";
	private static final String FULL_CHAIN = "conf/fullchain.pem";
	private static final String CHAIN = "conf/chain.pem";
	private static final String PRIVATE_KEY = "conf/privkey.pem";
	private static final String KEYSTORE = "conf/keystore.jks";
	private static final String TRUSTSTORE = "conf/truststore.jks";
	private static final String ACME_ACCOUNT_KEY = "conf/acme_account.pem";
	private static final Set<String> PRIVATE_FILES = Set.of(PRIVATE_KEY, KEYSTORE, ACME_ACCOUNT_KEY);
	private static final List<String> SSL_FILES = List.of(FULL_CHAIN, CHAIN, PRIVATE_KEY, KEYSTORE, TRUSTSTORE, RED5_PROPERTIES, JEE_CONTAINER, ACME_ACCOUNT_KEY);
	private static final String CONF = "conf";
	// own suffixes, sed -i .bak of the scripts on macOS leaves conf/red5.properties.bak
	private static final String TEMPORARY = ".ssl.tmp";
	private static final String BACKUP = ".ssl.bak";
	private static final String ALIAS = "tomcat";
	private static final String PUBLIC_FILE = "rw-r--r--";
	private static final String PRIVATE_FILE = "rw-------";
	private static final int MAX_UPLOAD_SIZE = 1024 * 1024;

	private static final int CHALLENGE_PORT = 80;
	private static final int CHALLENGE_THREADS = 4;
	private static final int KEY_SIZE = 2048;
	private static final Duration ACME_TIMEOUT = Duration.ofMinutes(2);
	private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(30);

	private static final String PUBLIC_IP_URL = "http://checkip.amazonaws.com";
	private static final String FREE_DOMAIN_URL = "https://route.antmedia.io/create";
	private static final String FREE_DOMAIN_SUFFIX = ".antmedia.cloud";
	private static final Pattern FREE_DOMAIN = Pattern.compile("ams-[0-9]+\\.antmedia\\.cloud");
	private static final long DNS_TIMEOUT_MS = 5 * 60 * 1000L;
	private static final long DNS_RETRY_MS = 10000;

	private static final int RESTART_EXIT_CODE = 1;
	private static final long RESTART_DELAY_MS = 2000;
	private static final long SHUTDOWN_TIMEOUT_MS = 10000;

	private static final String AUTO_RENEWAL = "server.ssl_auto_renewal";
	private static final LocalTime RENEWAL_TIME = LocalTime.of(3, 0);
	private static final long RENEWAL_PERIOD_MS = 24 * 60 * 60 * 1000L;
	private static final long RENEWAL_STARTUP_DELAY_MS = 60 * 1000L;
	private static final int RENEWAL_MAX_RETRY_COUNT = 3;
	private static final long RENEWAL_RETRY_DELAY_MS = 15 * 60 * 1000L;

	@VisibleForTesting
	static final AtomicBoolean running = new AtomicBoolean(false);
	private static final SecureRandom random = new SecureRandom();

	private final ServerSettings serverSettings;

	@VisibleForTesting
	int challengePort = CHALLENGE_PORT;

	private String challengePortError;

	private boolean autoRenewal;

	@VisibleForTesting
	ScheduledExecutorService renewalScheduler;

	// -Dacme.server=acme://letsencrypt.org/staging for testing without rate limits
	private final String acmeServer = System.getProperty("acme.server", "acme://letsencrypt.org");

	public SslConfigurator(ServerSettings serverSettings) {
		this.serverSettings = serverSettings;
	}

	public Result configure(SslConfigurationType type, String domain, InputStream fullChain, InputStream privateKey, InputStream chain) {
		if (!running.compareAndSet(false, true)) {
			return new Result(false, "SSL configuration is already in progress");
		}
		logger.info("SSL configuration with configuration type {} has started.", type);
		// only a certificate the server orders itself is renewed, an uploaded one is left to its owner
		autoRenewal = type != SslConfigurationType.CUSTOM_CERTIFICATE;
		boolean installed = false;
		try {
			checkFilesWritable();
			if (type == SslConfigurationType.CUSTOM_CERTIFICATE) {
				installCustomCertificate(domain, readUpload(fullChain, "Full chain file"), readUpload(privateKey, "Private key file"),
						readUpload(chain, "Chain file"));
			}
			else {
				installLetsEncryptCertificate(type == SslConfigurationType.ANTMEDIA_SUBDOMAIN ? null : domain);
			}
			installed = true;
			return new Result(true);
		}
		catch (InterruptedException e) {
			logger.warn("SSL configuration is interrupted");
			Thread.currentThread().interrupt();
			return new Result(false, "SSL configuration is interrupted");
		}
		catch (Exception e) {
			logger.error("SSL configuration failed {}", ExceptionUtils.getStackTrace(e));
			return new Result(false, e.getMessage() != null ? e.getMessage() : ExceptionUtils.getRootCauseMessage(e));
		}
		finally {
			// stays taken after success so nothing rewrites the files before the restart
			if (!installed) {
				running.set(false);
			}
		}
	}

	// replaces the antmedia-ssl-renew timer: checked every day at 03:00, and after a start for servers that are off at night
	public void startAutoRenewal() {
		renewalScheduler = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "ssl-renewal");
			thread.setDaemon(true);
			return thread;
		});
		long untilRenewalTime = Math.floorMod(Duration.between(LocalTime.now(), RENEWAL_TIME).toMillis(), RENEWAL_PERIOD_MS);
		renewalScheduler.schedule(() -> renewCertificate(0), RENEWAL_STARTUP_DELAY_MS, TimeUnit.MILLISECONDS);
		renewalScheduler.scheduleAtFixedRate(() -> renewCertificate(0), untilRenewalTime, RENEWAL_PERIOD_MS, TimeUnit.MILLISECONDS);
		logger.info("SSL auto renewal is started, the Let's Encrypt certificate is checked in {} seconds and then every day at {}",
				RENEWAL_STARTUP_DELAY_MS / 1000, RENEWAL_TIME);
	}

	// a renewal is the own domain setup run again for the installed domain
	@VisibleForTesting
	void renewCertificate(int retryCount) {
		try {
			PreferenceStore properties = new PreferenceStore(RED5_PROPERTIES);
			// servers set up by enable_ssl.sh do not have this property, their certbot certificates are renewed too
			if ("false".equals(properties.get(AUTO_RENEWAL))) {
				logger.info("SSL auto renewal: the certificate is uploaded, it is not renewed by the server");
				return;
			}
			// keystore password is the domain of the installed certificate, the old renewal script read it from here too
			String domain = properties.get("rtmps.keystorepass");
			X509Certificate certificate = getLetsEncryptCertificate(domain);
			if (certificate == null) {
				logger.info("SSL auto renewal: there is no Let's Encrypt certificate to renew");
				return;
			}
			if (!isRenewalDue(certificate)) {
				logger.info("SSL auto renewal: certificate of {} is valid until {}, it is not time to renew it", domain, certificate.getNotAfter());
				return;
			}
			logger.info("SSL auto renewal: certificate of {} expires on {}, renewing it", domain, certificate.getNotAfter());
			Result result = configure(SslConfigurationType.CUSTOM_DOMAIN, domain, null, null, null);
			if (result.isSuccess()) {
				logger.info("SSL auto renewal: certificate of {} is renewed", domain);
				restartServer();
			}
			else if (retryCount < RENEWAL_MAX_RETRY_COUNT) {
				logger.warn("SSL auto renewal: certificate of {} is not renewed, retry {} of {} is in {} minutes. {}", domain, retryCount + 1,
						RENEWAL_MAX_RETRY_COUNT, RENEWAL_RETRY_DELAY_MS / 60000, result.getMessage());
				renewalScheduler.schedule(() -> renewCertificate(retryCount + 1), RENEWAL_RETRY_DELAY_MS, TimeUnit.MILLISECONDS);
			}
			else {
				logger.error("SSL auto renewal: certificate of {} is not renewed after {} retries, it expires on {}. The next try is at the daily check. {}",
						domain, RENEWAL_MAX_RETRY_COUNT, certificate.getNotAfter(), result.getMessage());
			}
		}
		catch (Throwable e) {
			// anything thrown out of here would stop the daily schedule
			logger.error("SSL auto renewal check failed {}", ExceptionUtils.getStackTrace(e));
		}
	}

	public void restartServer() {
		Thread restart = new Thread(() -> {
			try {
				Thread.sleep(RESTART_DELAY_MS);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			logger.info("Restarting Ant Media Server to apply the SSL certificate");
			// non zero exit, systemd Restart=on-failure starts it again. halt like TimeoutStopSec if a shutdown hook hangs
			Thread halt = new Thread(() -> {
				try {
					Thread.sleep(SHUTDOWN_TIMEOUT_MS);
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				Runtime.getRuntime().halt(RESTART_EXIT_CODE);
			}, "ssl-restart-halt");
			halt.setDaemon(true);
			halt.start();
			System.exit(RESTART_EXIT_CODE);
		}, "ssl-restart");
		restart.start();
	}

	private static byte[] readUpload(InputStream input, String name) throws IOException {
		byte[] content = input.readNBytes(MAX_UPLOAD_SIZE + 1);
		if (content.length > MAX_UPLOAD_SIZE) {
			throw new IllegalStateException(name + " is larger than 1 MB");
		}
		return content;
	}

	private void installCustomCertificate(String domain, byte[] fullChain, byte[] privateKey, byte[] chain) throws Exception {
		List<X509Certificate> certificates = new PEMFile("fullChainFile", new ByteArrayInputStream(fullChain), null, null).getCertificates();
		PrivateKey key = new PEMFile("privateKeyFile", new ByteArrayInputStream(privateKey), null, null).getPrivateKey();
		if (certificates.isEmpty() || key == null) {
			throw new IllegalStateException("Full chain file should have the certificate and private key file should have the private key in PEM format");
		}
		if (!keyMatches(key, certificates.get(0))) {
			throw new IllegalStateException("Private key does not match the certificate");
		}
		// tomcat loads it as SSLCertificateChainFile, a broken one stops https from starting
		List<X509Certificate> intermediates = new PEMFile("chainFile", new ByteArrayInputStream(chain), null, null).getCertificates();
		logger.info("Installing certificate for {} with {} chain certificates", domain, intermediates.size());

		install(domain, fullChain, privateKey, chain, key, certificates);
	}

	private static boolean keyMatches(PrivateKey key, X509Certificate certificate) {
		PublicKey publicKey = certificate.getPublicKey();
		String algorithm = "EC".equals(publicKey.getAlgorithm()) ? "SHA256withECDSA" : "SHA256withRSA";
		byte[] probe = new byte[32];
		random.nextBytes(probe);
		try {
			Signature signer = Signature.getInstance(algorithm);
			signer.initSign(key);
			signer.update(probe);
			Signature verifier = Signature.getInstance(algorithm);
			verifier.initVerify(publicKey);
			verifier.update(probe);
			return verifier.verify(signer.sign());
		}
		catch (GeneralSecurityException e) {
			logger.warn("Private key can not be checked against the certificate: {}", e.getMessage());
			return false;
		}
	}

	private void installLetsEncryptCertificate(String customDomain) throws Exception {
		HttpServer challengeServer = startChallengeServer();
		try {
			String domain = customDomain != null ? customDomain : getFreeDomain();

			if (isLetsEncryptCertificateValid(domain)) {
				// certbot kept a valid certificate too, Let's Encrypt gives the same certificate only 5 times a week
				logger.info("Let's Encrypt certificate of {} is still valid, installing it again", domain);
				installCustomCertificate(domain, Files.readAllBytes(Paths.get(FULL_CHAIN)), Files.readAllBytes(Paths.get(PRIVATE_KEY)),
						Files.readAllBytes(Paths.get(CHAIN)));
				return;
			}

			try {
				orderCertificate(domain);
			}
			catch (AcmeException e) {
				throw new IllegalStateException("Let's Encrypt error for " + domain + ": " + e.getMessage(), e);
			}
		}
		finally {
			if (challengeServer != null) {
				challengeServer.stop(0);
				((ExecutorService) challengeServer.getExecutor()).shutdownNow();
			}
			AcmeChallengeValve.TOKENS.clear();
		}
	}

	private HttpServer startChallengeServer() throws IOException {
		challengePortError = null;
		HttpServer challengeServer;
		try {
			challengeServer = HttpServer.create(new InetSocketAddress(challengePort), 0);
		}
		catch (BindException e) {
			if (String.valueOf(e.getMessage()).contains("Address already in use")) {
				throw new IllegalStateException("Port 80 is currently in use. Please stop the service using port 80 to proceed with Let's Encrypt (Free SSL).", e);
			}
			// AcmeChallengeValve still answers on the http port when port 80 is forwarded there
			logger.warn("Port 80 can not be opened: {}. Let's Encrypt can reach this server only if port 80 is forwarded to the http port.", e.getMessage());
			challengePortError = e.getMessage();
			return null;
		}
		challengeServer.setExecutor(Executors.newFixedThreadPool(CHALLENGE_THREADS));
		challengeServer.createContext(AcmeChallengeValve.PATH, exchange -> {
			String content = AcmeChallengeValve.TOKENS.get(exchange.getRequestURI().getPath().substring(AcmeChallengeValve.PATH.length()));
			byte[] body = content == null ? new byte[0] : content.getBytes(StandardCharsets.US_ASCII);
			exchange.sendResponseHeaders(content == null ? 404 : 200, body.length == 0 ? -1 : body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		challengeServer.start();
		return challengeServer;
	}

	private boolean isLetsEncryptCertificateValid(String domain) {
		X509Certificate certificate = getLetsEncryptCertificate(domain);
		if (certificate == null || isRenewalDue(certificate)) {
			return false;
		}
		try {
			PrivateKey key = new PEMFile(PRIVATE_KEY, new ByteArrayInputStream(Files.readAllBytes(Paths.get(PRIVATE_KEY))), null, null).getPrivateKey();
			// staging certificates are not trusted, never reuse them
			return !certificate.getIssuerX500Principal().getName().contains("STAGING") && key != null && keyMatches(key, certificate)
					&& Files.isRegularFile(Paths.get(CHAIN));
		}
		catch (Exception e) {
			logger.debug("Certificate of {} can not be reused: {}", domain, e.getMessage());
			return false;
		}
	}

	// the certificate in conf if Let's Encrypt gave it for this domain, otherwise null
	private static X509Certificate getLetsEncryptCertificate(String domain) {
		try {
			X509Certificate certificate = new PEMFile(FULL_CHAIN, new ByteArrayInputStream(Files.readAllBytes(Paths.get(FULL_CHAIN))), null, null)
					.getCertificates().get(0);
			Collection<List<?>> names = certificate.getSubjectAlternativeNames();
			boolean coversDomain = names != null && names.stream()
					.anyMatch(name -> Integer.valueOf(2).equals(name.get(0)) && String.valueOf(name.get(1)).equalsIgnoreCase(domain));
			return certificate.getIssuerX500Principal().getName().contains("Let's Encrypt") && coversDomain ? certificate : null;
		}
		catch (Exception e) {
			logger.debug("There is no Let's Encrypt certificate for {}: {}", domain, e.getMessage());
			return null;
		}
	}

	// like certbot, a certificate is renewed when a third of its lifetime is left
	private static boolean isRenewalDue(X509Certificate certificate) {
		long lifetime = certificate.getNotAfter().getTime() - certificate.getNotBefore().getTime();
		long left = certificate.getNotAfter().getTime() - System.currentTimeMillis();
		return left <= lifetime / 3;
	}

	private void orderCertificate(String domain) throws Exception {
		if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
			Security.addProvider(new BouncyCastleProvider());
		}

		Session session = new Session(acmeServer);
		session.networkSettings().setProxySelector(ProxySelector.getDefault());
		Account account = new AccountBuilder().agreeToTermsOfService().useKeyPair(getAccountKey()).create(session);
		Order order = account.newOrder().domain(domain).create();
		for (Authorization authorization : order.getAuthorizations()) {
			if (authorization.getStatus() == Status.VALID) {
				continue;
			}
			Http01Challenge challenge = authorization.findChallenge(Http01Challenge.class)
					.orElseThrow(() -> new IllegalStateException("Let's Encrypt does not offer http-01 challenge for " + domain));
			AcmeChallengeValve.TOKENS.put(challenge.getToken(), challenge.getAuthorization());
			challenge.trigger();
			if (challenge.waitForCompletion(ACME_TIMEOUT) != Status.VALID) {
				String reason = challenge.getError().flatMap(Problem::getDetail).orElse("");
				if (challengePortError != null) {
					reason += (reason.isEmpty() || reason.endsWith(".") ? " " : ". ") + "Ant Media Server could not open port 80: " + challengePortError;
				}
				throw new IllegalStateException("Let's Encrypt can not verify " + domain + " on port 80. " + reason.trim());
			}
		}

		if (order.waitUntilReady(ACME_TIMEOUT) != Status.READY) {
			throw new IllegalStateException("Let's Encrypt order is not ready for " + domain + ". "
					+ order.getError().flatMap(Problem::getDetail).orElse(""));
		}
		KeyPair domainKey = KeyPairUtils.createKeyPair(KEY_SIZE);
		order.execute(domainKey);
		if (order.waitForCompletion(ACME_TIMEOUT) != Status.VALID) {
			throw new IllegalStateException("Let's Encrypt can not issue certificate for " + domain + ". "
					+ order.getError().flatMap(Problem::getDetail).orElse(""));
		}

		Certificate certificate = order.getCertificate();
		List<X509Certificate> certificates = certificate.getCertificateChain();
		StringWriter fullChain = new StringWriter();
		certificate.writeCertificate(fullChain);
		// not PEMFile.toPEM, in Tomcat 10.1 it leaves out the line breaks around the end line
		Base64.Encoder pem = Base64.getMimeEncoder(64, new byte[] {'\n'});
		StringBuilder chain = new StringBuilder();
		for (X509Certificate intermediate : certificates.subList(1, certificates.size())) {
			chain.append("-----BEGIN CERTIFICATE-----\n").append(pem.encodeToString(intermediate.getEncoded()))
					.append("\n-----END CERTIFICATE-----\n");
		}
		String privateKey = "-----BEGIN PRIVATE KEY-----\n" + pem.encodeToString(domainKey.getPrivate().getEncoded())
				+ "\n-----END PRIVATE KEY-----\n";

		install(domain, fullChain.toString().getBytes(StandardCharsets.US_ASCII), privateKey.getBytes(StandardCharsets.US_ASCII),
				chain.toString().getBytes(StandardCharsets.US_ASCII), domainKey.getPrivate(), certificates);
	}

	private String getFreeDomain() throws IOException, InterruptedException {
		String licence;
		if (StringUtils.isNotBlank(serverSettings.getLicenceKey())) {
			String existingDomain = new PreferenceStore(RED5_PROPERTIES).get("rtmps.keystorepass");
			if (existingDomain != null && FREE_DOMAIN.matcher(existingDomain).matches()) {
				return existingDomain;
			}
			licence = serverSettings.getLicenceKey();
		}
		else if (serverSettings.isBuildForMarket()) {
			licence = "marketplace";
		}
		else {
			throw new IllegalStateException("Please make sure you enter your license key and use the Enterprise edition.");
		}

		String hostname = "ams-" + random.nextInt(32768);
		try (HttpClient client = HttpClient.newBuilder().connectTimeout(HTTP_TIMEOUT).build()) {
			HttpResponse<String> ipResponse = client.send(HttpRequest.newBuilder(URI.create(PUBLIC_IP_URL)).timeout(HTTP_TIMEOUT).build(),
					HttpResponse.BodyHandlers.ofString());
			String ip = ipResponse.body().trim();
			if (ipResponse.statusCode() != 200 || ip.isEmpty()) {
				throw new IllegalStateException("Public IP address of the server can not be found");
			}

			URI uri = URI.create(FREE_DOMAIN_URL + "?domain=" + hostname + "&ip=" + URLEncoder.encode(ip, StandardCharsets.UTF_8)
					+ "&license=" + URLEncoder.encode(licence, StandardCharsets.UTF_8));
			HttpRequest request = HttpRequest.newBuilder(uri).timeout(HTTP_TIMEOUT)
					.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.noBody()).build();
			HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
			String answer = response.body().trim();
			if (response.statusCode() == 400 || "400".equals(answer)) {
				throw new IllegalStateException("The domain exists, please try again.");
			}
			if (response.statusCode() == 401 || "401".equals(answer)) {
				throw new IllegalStateException("The license key is invalid.");
			}
			if (response.statusCode() / 100 != 2) {
				throw new IllegalStateException("Free domain service returned HTTP " + response.statusCode() + ". Please try again later.");
			}
		}

		String domain = hostname + FREE_DOMAIN_SUFFIX;
		waitForDns(domain);
		logger.info("DNS success, installing the SSL certificate for {}", domain);
		return domain;
	}

	private void waitForDns(String domain) throws InterruptedException {
		Hashtable<String, String> environment = new Hashtable<>();
		environment.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.dns.DnsContextFactory");
		environment.put(Context.PROVIDER_URL, "dns://8.8.8.8");
		long deadline = System.currentTimeMillis() + DNS_TIMEOUT_MS;
		while (System.currentTimeMillis() < deadline) {
			try {
				DirContext dns = new InitialDirContext(environment);
				try {
					if (dns.getAttributes(domain, new String[] {"A"}).get("A") != null) {
						return;
					}
				}
				finally {
					dns.close();
				}
			}
			catch (NamingException e) {
				logger.debug("{} is not resolved yet: {}", domain, e.getMessage());
			}
			logger.info("Waiting for DNS validation of {}", domain);
			Thread.sleep(DNS_RETRY_MS);
		}
		throw new IllegalStateException("DNS record of " + domain + " is not ready. Please try again in a few minutes.");
	}

	private KeyPair getAccountKey() throws IOException {
		Path path = Paths.get(ACME_ACCOUNT_KEY);
		if (Files.exists(path)) {
			try (Reader reader = Files.newBufferedReader(path)) {
				return KeyPairUtils.readKeyPair(reader);
			}
			catch (IOException | RuntimeException e) {
				logger.warn("Can not read {}, creating a new Let's Encrypt account key. {}", ACME_ACCOUNT_KEY, e.getMessage());
			}
		}
		KeyPair accountKey = KeyPairUtils.createKeyPair(KEY_SIZE);
		StringWriter pem = new StringWriter();
		KeyPairUtils.writeKeyPair(accountKey, pem);
		writeFiles(Map.of(ACME_ACCOUNT_KEY, pem.toString().getBytes(StandardCharsets.US_ASCII)));
		return accountKey;
	}

	// writes the same files enable_ssl.sh wrote, keystore password is the domain like before
	private void install(String domain, byte[] fullChain, byte[] privateKey, byte[] chain, PrivateKey key, List<X509Certificate> certificates) throws Exception {
		char[] password = domain.toCharArray();
		KeyStore keyStore = KeyStore.getInstance("PKCS12");
		keyStore.load(null, null);
		keyStore.setKeyEntry(ALIAS, key, password, certificates.toArray(new X509Certificate[0]));
		ByteArrayOutputStream keyStoreBytes = new ByteArrayOutputStream();
		keyStore.store(keyStoreBytes, password);

		KeyStore trustStore = KeyStore.getInstance("PKCS12");
		trustStore.load(null, null);
		trustStore.setCertificateEntry(ALIAS, certificates.get(0));
		ByteArrayOutputStream trustStoreBytes = new ByteArrayOutputStream();
		trustStore.store(trustStoreBytes, password);

		Properties properties = new Properties();
		try (InputStream input = Files.newInputStream(Paths.get(RED5_PROPERTIES))) {
			properties.load(input);
		}
		properties.setProperty("server.name", domain);
		properties.setProperty("rtmps.enabled", "true");
		properties.setProperty("rtmps.keystorepass", domain);
		properties.setProperty("rtmps.truststorepass", domain);
		properties.setProperty(AUTO_RENEWAL, String.valueOf(autoRenewal));
		ByteArrayOutputStream propertiesBytes = new ByteArrayOutputStream();
		properties.store(propertiesBytes, null);

		String httpsEnabled = Files.readString(Paths.get(JEE_CONTAINER))
				.replaceAll("<!-- https start(?! -->)", "<!-- https start -->")
				.replaceAll("(?<!<!-- )https end -->", "<!-- https end -->");

		// https is turned on last, only after everything it reads is in place
		Map<String, byte[]> files = new LinkedHashMap<>();
		files.put(FULL_CHAIN, fullChain);
		files.put(CHAIN, chain);
		files.put(PRIVATE_KEY, privateKey);
		files.put(KEYSTORE, keyStoreBytes.toByteArray());
		files.put(TRUSTSTORE, trustStoreBytes.toByteArray());
		files.put(RED5_PROPERTIES, propertiesBytes.toByteArray());
		files.put(JEE_CONTAINER, httpsEnabled.getBytes(StandardCharsets.UTF_8));
		writeFiles(files);

		logger.info("SSL certificate is installed for {}", domain);
	}

	// runs before anything is ordered, a certificate that can not be saved is lost
	private static void checkFilesWritable() {
		Path conf = Paths.get(CONF).toAbsolutePath();
		if (!Files.isWritable(conf)) {
			throw new IllegalStateException(conf + " is not writable by Ant Media Server. Please check its owner and permissions.");
		}
		for (String file : SSL_FILES) {
			Path path = Paths.get(file).toAbsolutePath();
			if (Files.exists(Paths.get(file + BACKUP))) {
				throw new IllegalStateException(path + BACKUP + " is left from an SSL setup that did not finish. Please check " + path
						+ ", restore it from this backup if needed, then delete the backup.");
			}
			if (Files.exists(path) && (!Files.isReadable(path) || !Files.isWritable(path))) {
				throw new IllegalStateException(path + " can not be changed by Ant Media Server. Please check its owner and permissions.");
			}
		}
	}

	// all or nothing, a failed run puts the old files back so the next run starts clean
	private static void writeFiles(Map<String, byte[]> files) throws IOException {
		List<String> backups = new ArrayList<>();
		List<String> replaced = new ArrayList<>();
		String current = null;
		try {
			for (Map.Entry<String, byte[]> file : files.entrySet()) {
				current = file.getKey();
				Path target = Paths.get(current);
				Path temporary = Paths.get(current + TEMPORARY);
				Files.deleteIfExists(temporary);
				Set<PosixFilePermission> permissions = PosixFilePermissions.fromString(PRIVATE_FILES.contains(current) ? PRIVATE_FILE : PUBLIC_FILE);
				if (Files.exists(target)) {
					// never overwrites a backup, one left by an unfinished run can be the only good copy
					Files.copy(target, Paths.get(current + BACKUP), StandardCopyOption.COPY_ATTRIBUTES);
					backups.add(current);
					if (!PRIVATE_FILES.contains(current)) {
						permissions = Files.getPosixFilePermissions(target);
					}
				}
				Files.createFile(temporary, PosixFilePermissions.asFileAttribute(permissions));
				Files.setPosixFilePermissions(temporary, permissions);
				Files.write(temporary, file.getValue());
			}
			for (String file : files.keySet()) {
				current = file;
				Files.move(Paths.get(file + TEMPORARY), Paths.get(file), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
				replaced.add(file);
			}
		}
		catch (IOException e) {
			List<String> notRestored = new ArrayList<>();
			for (String file : replaced) {
				try {
					if (backups.contains(file)) {
						Files.move(Paths.get(file + BACKUP), Paths.get(file), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
					}
					else {
						Files.delete(Paths.get(file));
					}
				}
				catch (IOException rollbackException) {
					// its backup stays for restoring by hand, checkFilesWritable blocks the next run until it is gone
					backups.remove(file);
					notRestored.add(Paths.get(file).toAbsolutePath().toString());
					e.addSuppressed(rollbackException);
				}
			}
			String reason = e.getMessage();
			if (e instanceof FileSystemException fileError) {
				reason = fileError.getReason() != null ? fileError.getReason() : e.getClass().getSimpleName();
			}
			String message = "SSL files can not be saved, writing " + Paths.get(current).toAbsolutePath() + " failed: " + reason + ". ";
			throw new IOException(notRestored.isEmpty() ? message + "Nothing is changed."
					: message + "Restoring " + String.join(", ", notRestored) + " failed, please check them and the " + BACKUP + " files next to them.", e);
		}
		finally {
			for (String file : files.keySet()) {
				FileUtils.deleteQuietly(new File(file + TEMPORARY));
			}
			for (String file : backups) {
				FileUtils.deleteQuietly(new File(file + BACKUP));
			}
		}
	}
}
