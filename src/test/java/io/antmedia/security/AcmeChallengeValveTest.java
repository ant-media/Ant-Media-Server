package io.antmedia.security;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.apache.catalina.Valve;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import io.antmedia.test.UnitTestBase;
import jakarta.servlet.ServletOutputStream;

@Tag("fast")
class AcmeChallengeValveTest extends UnitTestBase<AcmeChallengeValve> {

	@AfterEach
	void tearDown() {
		AcmeChallengeValve.TOKENS.clear();
	}

	@Test
	void testAnswersOnlyChallengesInProgress() throws Exception {
		classUnderTest = new AcmeChallengeValve();
		Valve next = mock(Valve.class);
		classUnderTest.setNext(next);
		AcmeChallengeValve.TOKENS.put("token", "token.thumbprint");
		Request challenge = mock(Request.class);
		when(challenge.getRequestURI()).thenReturn("/.well-known/acme-challenge/token");
		Response response = mock(Response.class);
		ServletOutputStream body = mock(ServletOutputStream.class);
		when(response.getOutputStream()).thenReturn(body);

		classUnderTest.invoke(challenge, response);

		verify(response).setContentType("text/plain");
		verify(body).write("token.thumbprint".getBytes(StandardCharsets.US_ASCII));
		verifyNoInteractions(next);

		// everything else goes on to the applications
		for (String uri : List.of("/.well-known/acme-challenge/other", "/LiveApp/token", "/")) {
			Request request = mock(Request.class);
			when(request.getRequestURI()).thenReturn(uri);

			classUnderTest.invoke(request, response);

			verify(next).invoke(request, response);
		}
	}
}
