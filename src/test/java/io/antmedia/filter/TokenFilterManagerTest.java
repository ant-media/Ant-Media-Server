package io.antmedia.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.context.ConfigurableWebApplicationContext;
import org.springframework.web.context.WebApplicationContext;

import io.antmedia.AppSettings;
import io.antmedia.datastore.db.types.Token;
import io.antmedia.security.ITokenService;
import io.antmedia.test.UnitTestBase;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

@Tag("fast")
class TokenFilterManagerTest extends UnitTestBase<TokenFilterManager> {

	private static final String STREAM_ID = "Bvl0ArpW6InEm0CSnHcFce6f";
	private static final String TOKEN_ID = "110390541094334968724116";
	private static final String SESSION_ID = "5F74F4CAB206113DDB029B9C0F9149F6";

	private ITokenService tokenService;

	@BeforeEach
	void setUp() throws Exception {
		classUnderTest = new TokenFilterManager();
		AppSettings settings = new AppSettings();
		settings.resetDefaults();
		settings.setPlayTokenControlEnabled(true);
		tokenService = mock(ITokenService.class);

		ConfigurableWebApplicationContext appContext = mock(ConfigurableWebApplicationContext.class);
		when(appContext.isRunning()).thenReturn(true);
		when(appContext.getBean(AppSettings.BEAN_NAME)).thenReturn(settings);
		when(appContext.getBean(ITokenService.BeanName.TOKEN_SERVICE.toString())).thenReturn(tokenService);

		ServletContext servletContext = mock(ServletContext.class);
		when(servletContext.getAttribute(WebApplicationContext.ROOT_WEB_APPLICATION_CONTEXT_ATTRIBUTE)).thenReturn(appContext);

		FilterConfig filterConfig = mock(FilterConfig.class);
		when(filterConfig.getServletContext()).thenReturn(servletContext);
		classUnderTest.init(filterConfig);
	}

	private HttpServletResponse runFilter(String method, boolean secure, String forwardedProto, boolean validToken, List<String> setCookies) throws Exception {
		HttpServletRequest request = mock(HttpServletRequest.class);
		HttpSession session = mock(HttpSession.class);
		when(session.getId()).thenReturn(SESSION_ID);
		when(request.getSession()).thenReturn(session);
		when(request.getMethod()).thenReturn(method);
		when(request.getRequestURI()).thenReturn("/live/streams/" + STREAM_ID + ".mp4");
		when(request.getParameter("token")).thenReturn(TOKEN_ID);
		when(request.getRemoteAddr()).thenReturn("127.0.0.1");
		when(request.isSecure()).thenReturn(secure);
		when(request.getHeader("X-Forwarded-Proto")).thenReturn(forwardedProto);

		HttpServletResponse response = mock(HttpServletResponse.class);
		when(response.getHeaders("Set-Cookie")).thenReturn(setCookies);
		when(tokenService.checkToken(TOKEN_ID, STREAM_ID, SESSION_ID, Token.PLAY_TOKEN)).thenReturn(validToken);

		classUnderTest.doFilter(request, response, mock(FilterChain.class));
		return response;
	}

	@Test
	void doesNotInterpretNdiStreamsEndpointAsMediaStreamPath() {
		assertThat(TokenFilterManager.getStreamId("/live/rest/v2/broadcasts/ndi-streams")).isNull();
		assertThat(TokenFilterManager.getStreamId("/live/streams/sample.m3u8")).isEqualTo("sample");
	}

	@Test
	void extractsStreamIdFromFmp4InitSegment() {
		assertThat(TokenFilterManager.getStreamId("/LiveApp/streams/camera_one_1794339203077_init.mp4"))
				.isEqualTo("camera_one");
		assertThat(TokenFilterManager.getStreamId("/LiveApp/streams/camera_one_720p_1794339203077_init.mp4"))
				.isEqualTo("camera_one");
	}

	@Test
	void rewritesSessionCookieForHttpsAndProxy() throws Exception {
		HttpServletResponse https = runFilter("GET", true, null, true,
				List.of("JSESSIONID=" + SESSION_ID + "; Path=/live; Secure; HttpOnly"));
		verify(https).setHeader("Set-Cookie",
				"JSESSIONID=" + SESSION_ID + "; Path=/live; Secure; HttpOnly; SameSite=None; Partitioned");

		HttpServletResponse proxy = runFilter("HEAD", false, "https, http", true,
				List.of("JSESSIONID=" + SESSION_ID + "; Path=/live; HttpOnly"));
		verify(proxy).setHeader("Set-Cookie",
				"JSESSIONID=" + SESSION_ID + "; Path=/live; HttpOnly; Secure; SameSite=None; Partitioned");
	}

	@Test
	void preservesOtherCookiesAndAvoidsDuplicateAttributes() throws Exception {
		HttpServletResponse response = runFilter("GET", true, null, true, Arrays.asList(
				"viewerId=v1; Path=/; HttpOnly; Secure; SameSite=None",
				null,
				"JSESSIONID=" + SESSION_ID + "; Path=/live; Secure; HttpOnly; Partitioned"));

		verify(response).setHeader("Set-Cookie", "viewerId=v1; Path=/; HttpOnly; Secure; SameSite=None");
		verify(response).addHeader("Set-Cookie",
				"JSESSIONID=" + SESSION_ID + "; Path=/live; Secure; HttpOnly; Partitioned; SameSite=None");
	}

	@Test
	void leavesCookieUntouchedWhenHttpExplicitSameSiteRejectedOrMissing() throws Exception {
		List<String> sessionCookie = List.of("JSESSIONID=" + SESSION_ID + "; Path=/live; HttpOnly");
		List<HttpServletResponse> untouched = List.of(
				runFilter("GET", false, null, true, sessionCookie),
				runFilter("GET", false, "http", true, sessionCookie),
				runFilter("GET", true, null, true, List.of("JSESSIONID=" + SESSION_ID + "; Path=/live; Secure; HttpOnly; SameSite=Strict")),
				runFilter("GET", true, null, false, sessionCookie),
				runFilter("GET", true, null, true, List.of()),
				runFilter("GET", true, null, true, null));

		for (HttpServletResponse response : untouched) {
			verify(response, never()).setHeader(eq("Set-Cookie"), anyString());
		}
	}
}
