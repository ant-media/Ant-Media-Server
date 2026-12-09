package io.antmedia.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;

import jakarta.servlet.ServletException;

// answers Let's Encrypt http-01 on 5080 for servers that redirect port 80 to 5080 with iptables
public class AcmeChallengeValve extends ValveBase {

	static final String PATH = "/.well-known/acme-challenge/";

	static final Map<String, String> TOKENS = new ConcurrentHashMap<>();

	public AcmeChallengeValve() {
		super(true);
	}

	@Override
	public void invoke(Request request, Response response) throws IOException, ServletException {
		String uri = request.getRequestURI();
		String content = uri.startsWith(PATH) ? TOKENS.get(uri.substring(PATH.length())) : null;
		if (content == null) {
			getNext().invoke(request, response);
			return;
		}
		response.setContentType("text/plain");
		response.getOutputStream().write(content.getBytes(StandardCharsets.US_ASCII));
	}
}
