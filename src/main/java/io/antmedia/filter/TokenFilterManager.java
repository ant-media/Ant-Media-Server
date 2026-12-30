package io.antmedia.filter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.antmedia.AntMediaApplicationAdapter;
import io.antmedia.AppSettings;
import io.antmedia.datastore.db.types.Subscriber;
import io.antmedia.datastore.db.types.Token;
import io.antmedia.muxer.MuxAdaptor;
import io.antmedia.muxer.Muxer;
import io.antmedia.rest.RestServiceBase;
import io.antmedia.security.ITokenService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.HttpMethod;

public class TokenFilterManager extends AbstractFilter   {

	public static final String NOT_INITIALIZED= "Not initialized";
	protected static Logger logger = LoggerFactory.getLogger(TokenFilterManager.class);
	public static final String TOKEN_HEADER_FOR_NODE_COMMUNICATION = "ClusterAuthorization";
	private static final String STREAMS_URI_PREFIX = "/" + AntMediaApplicationAdapter.STREAMS + "/";
	private static final String M3U8_EXTENSION = ".m3u8";
	private static final String SET_COOKIE_HEADER = "Set-Cookie";
	private static final String SESSION_COOKIE_PREFIX = "JSESSIONID=";
	private static final Pattern WEBVTT_SUBTITLE_FILE_SUFFIX_PATTERN = Pattern.compile(
			"_subtitles_\\d+(?:_\\d+)?\\.(?:m3u8|vtt)$");


	@Override
	public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
			throws IOException, ServletException {

		HttpServletRequest httpRequest =(HttpServletRequest)request;
		HttpServletResponse httpResponse = (HttpServletResponse)response;

		String method = httpRequest.getMethod();
		String tokenId = ((HttpServletRequest) request).getParameter("token");
		String subscriberId = ((HttpServletRequest) request).getParameter("subscriberId");
		String subscriberCodeText = ((HttpServletRequest) request).getParameter("subscriberCode");

		if (tokenId != null) {
			tokenId = tokenId.replaceAll(RestServiceBase.REPLACE_CHARS, "_");
		}
		if (subscriberId != null) {
			subscriberId = subscriberId.replaceAll(RestServiceBase.REPLACE_CHARS, "_");
		}
		if (subscriberCodeText != null) {
			subscriberCodeText = subscriberCodeText.replaceAll(RestServiceBase.REPLACE_CHARS, "_");
		}
		AppSettings appSettings = getAppSettings();
		
		if (appSettings == null) {
			httpResponse.sendError(HttpServletResponse.SC_FORBIDDEN, "Server is getting initialized.");
			logger.warn("AppSettings not initialized. Server is getting started for request: {}", httpRequest.getRequestURI());
			return;
		}

		String sessionId = httpRequest.getSession().getId();
		String streamId = getStreamId(httpRequest.getRequestURI(), appSettings.getHlsSegmentFileSuffixFormat());

		String clientIP = httpRequest.getRemoteAddr().replaceAll(RestServiceBase.REPLACE_CHARS, "_");


		logger.debug("Client IP: {}, request url:  {}, token:  {}, sessionId: {},streamId:  {} ",clientIP 
				,httpRequest.getRequestURI(), tokenId, sessionId, streamId);



		/**
		 * In cluster mode, edges make HLS request to Origin. Token isn't passed with these requests.
		 * So if token is enabled, origin returns 403. In order to resolve this issue
		 * we generate an jwt token based on application secret key {@code AppSettings#clusterCommunicationKey} and add to the header {@code JWTFilter#JWT_TOKEN_HEADER}
		 * If there is a header like, it checks and bypass token control.
		 */


		if (HttpMethod.GET.equals(method) || HttpMethod.HEAD.equals(method))
		{
			if (streamId == null) {
				logger.warn("No streamId found in the request: {}", httpRequest.getRequestURI());
			}
			
			ITokenService tokenServiceTmp = getTokenService();

			if (tokenServiceTmp == null) {
				httpResponse.sendError(HttpServletResponse.SC_FORBIDDEN, TokenFilterManager.NOT_INITIALIZED);
				logger.warn("Token service is not initialized. Server is getting started for stream id:{} from request: {}", streamId, clientIP);
				return;
			}

			String jwtInternalCommunicationToken = httpRequest.getHeader(TOKEN_HEADER_FOR_NODE_COMMUNICATION);

			
			if (jwtInternalCommunicationToken != null) 
			{
				//if jwtInternalCommunicationToken is not null,
				//it means that this is the origin instance and receiving request from the edge node directly
				
				boolean checkJwtToken = false;
				if (streamId != null) {
					checkJwtToken = tokenServiceTmp.isJwtTokenValid(jwtInternalCommunicationToken, appSettings.getClusterCommunicationKey(), streamId, Token.PLAY_TOKEN);
				}

				if (!checkJwtToken) {
					httpResponse.sendError(HttpServletResponse.SC_FORBIDDEN, "Cluster communication token is not valid for streamId:" + streamId);
					logger.warn("Cluster communication token is not valid for streamId:{}" , streamId);
					return; 	
				}
			}
			else
			{
				// if it enters this block, it means 
				// 1. server may be is in cluster mode and this is edge node
				// 2. server in standalone mode
				
				//return forbidden if any security is enabled and streamId is null
				if (isAnySecurityEnabled(appSettings)
						&& StringUtils.isBlank(streamId)) 
				{
					httpResponse.sendError(HttpServletResponse.SC_FORBIDDEN, "Cannot specified the stream id from the url");
					logger.warn("Stream id is null");
					return;
				}
				
				//if there is no stream id found and there is no security defined, just pass the request

				if (appSettings.isEnableTimeTokenForPlay() && 
						!tokenServiceTmp.checkTimeBasedSubscriber(subscriberId, streamId, sessionId, subscriberCodeText, Subscriber.PLAY_TYPE)) {
					httpResponse.sendError(HttpServletResponse.SC_FORBIDDEN, "Time Based subscriber id or code is invalid");
					logger.warn("subscriber request for subscriberID or subscriberCode is not valid for streamId: {}", streamId);
					return; 					
				}

				if (appSettings.isPlayTokenControlEnabled() && !tokenServiceTmp.checkToken(tokenId, streamId, sessionId, Token.PLAY_TOKEN)) {
					httpResponse.sendError(HttpServletResponse.SC_FORBIDDEN, "Invalid Token for streamId:" + streamId);
					logger.warn("token {} is not valid for stream id:{}", tokenId, streamId);
					return; 
				}

				if (appSettings.isHashControlPlayEnabled() && !tokenServiceTmp.checkHash(tokenId, streamId, sessionId, Token.PLAY_TOKEN)) {
					httpResponse.sendError(HttpServletResponse.SC_FORBIDDEN,"Invalid Hash");
					logger.warn("hash {} is not valid", tokenId);
					return; 
				}

				if (appSettings.isPlayJwtControlEnabled() && !tokenServiceTmp.checkJwtToken(tokenId, streamId, sessionId, Token.PLAY_TOKEN)) {
					httpResponse.sendError(HttpServletResponse.SC_FORBIDDEN,"Invalid JWT Token");
					logger.warn("JWT token is not valid");
					return; 
				}
			}
			allowCrossSiteSessionCookie(httpRequest, httpResponse);
			chain.doFilter(request, response);	
		}
		else if (HttpMethod.OPTIONS.equals(method)) {
			chain.doFilter(request, response);	
		}
		else {
			httpResponse.sendError(HttpServletResponse.SC_FORBIDDEN, "Invalid Request Type");
			logger.warn("Invalid method type({}) for stream: {} and request uri: {}", method, streamId, httpRequest.getRequestURI());
		}
	}

	// Cross-site iframes drop default SameSite=Lax cookies, breaking follow-up range/segment requests
	private void allowCrossSiteSessionCookie(HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
		String forwardedProto = httpRequest.getHeader("X-Forwarded-Proto");
		if (!httpRequest.isSecure()
				&& (forwardedProto == null || !"https".equalsIgnoreCase(forwardedProto.split(",")[0].trim()))) {
			return;
		}
		Collection<String> headers = httpResponse.getHeaders(SET_COOKIE_HEADER);
		if (headers == null || headers.isEmpty()) {
			return;
		}
		List<String> updated = new ArrayList<>(headers.size());
		boolean changed = false;
		for (String header : headers) {
			if (header == null) {
				continue;
			}
			String rewritten = addCrossSiteCookieAttributes(header);
			changed |= !rewritten.equals(header);
			updated.add(rewritten);
		}
		if (!changed) {
			return;
		}
		httpResponse.setHeader(SET_COOKIE_HEADER, updated.get(0));
		for (int i = 1; i < updated.size(); i++) {
			httpResponse.addHeader(SET_COOKIE_HEADER, updated.get(i));
		}
	}

	private static String addCrossSiteCookieAttributes(String header) {
		String lower = header.toLowerCase(Locale.ROOT);
		if (!header.startsWith(SESSION_COOKIE_PREFIX) || lower.contains("samesite=")) {
			return header;
		}
		return header
				+ (lower.contains("; secure") ? "" : "; Secure")
				+ "; SameSite=None"
				+ (lower.contains("; partitioned") ? "" : "; Partitioned");
	}


	public static boolean isAnySecurityEnabled(AppSettings appSettings) {
		return appSettings.isPlayJwtControlEnabled() || appSettings.isEnableTimeTokenForPlay() || appSettings.isPlayTokenControlEnabled() ||appSettings.isHashControlPlayEnabled();
	}

	public static String getStreamId(String requestURI) {
		return getStreamId(requestURI, "");
	}

	public static String getStreamId(String requestURI, String suffixFormat) {
		if (StringUtils.isBlank(requestURI)) {
			logger.debug("requestURI is null or empty");
			return null;
		}
		
		requestURI = requestURI.replaceAll(RestServiceBase.REPLACE_CHARS, "_");

		int endIndex;
		int startIndex = requestURI.indexOf('/');

		if (requestURI.contains(STREAMS_URI_PREFIX)) {
			requestURI = requestURI.substring(requestURI.indexOf(STREAMS_URI_PREFIX) + STREAMS_URI_PREFIX.length() - 1);
			if (requestURI.startsWith("/drm/")) {
				requestURI = requestURI.substring(5);
				return requestURI.substring(0, requestURI.indexOf("/"));
			}
		}

		if (requestURI.matches(".*_\\d+_init\\.mp4$")) {
			String resourceName = requestURI.substring(requestURI.lastIndexOf('/') + 1);
			String nameWithoutInitSuffix = resourceName.substring(0, resourceName.length() - "_init.mp4".length());
			String streamName = nameWithoutInitSuffix.substring(0, nameWithoutInitSuffix.lastIndexOf('_'));
			return getStreamId(STREAMS_URI_PREFIX + streamName + M3U8_EXTENSION, suffixFormat);
		}

		if(requestURI.contains("m4s") || requestURI.contains("mpd")) {
			startIndex = requestURI.indexOf("/");
			endIndex = requestURI.lastIndexOf("/");
			if(endIndex == 0){
				return requestURI;
			}
			return requestURI.substring(startIndex+1, endIndex);
		}


		else if(requestURI.contains("chunked")) {
			requestURI = requestURI.split("chunked")[1];
			startIndex = requestURI.indexOf("/");
			endIndex = requestURI.lastIndexOf("/");
			return requestURI.substring(startIndex+1, endIndex);
		}

		Matcher webVttSubtitleMatcher = WEBVTT_SUBTITLE_FILE_SUFFIX_PATTERN.matcher(requestURI);
		if (webVttSubtitleMatcher.find()) {
			int streamIdStart = requestURI.lastIndexOf('/', webVttSubtitleMatcher.start()) + 1;
			if (streamIdStart < webVttSubtitleMatcher.start()) {
				return requestURI.substring(streamIdStart, webVttSubtitleMatcher.start());
			}
		}


		//if request is adaptive file (ending with _adaptive.m3u8)
		endIndex = requestURI.lastIndexOf(MuxAdaptor.ADAPTIVE_SUFFIX + M3U8_EXTENSION);
		if (endIndex != -1) {
			return requestURI.substring(requestURI.lastIndexOf("/")+1, endIndex);
		}
		//let's have the rule for streamId.
		//StreamId cannot have double __ in it
		//We can get the stream id in two ways
		//1. If it directly ends with extension (m3u8), then it's {streamId}.m3u8,
		//2. If it contains __ then it's {streamId}__{ANYTHING}.m3u8
		//3. In case of adaptive streaming we add an underscore example streamid_720p2000kbps.m3u8 if stream id already have underscore at the end it will lead to double underscore streamid__720p2000kbps.m3u8

		String tsRegex = "(.*)/(.*)__(.*)$";
		Pattern pattern = Pattern.compile(tsRegex);
		
		// Create a matcher for the input string
        java.util.regex.Matcher matcher = pattern.matcher(requestURI);
		if (matcher.matches()) 
		{
			//the file name may not have 'kbps' all the time
			//so this solution does not work in all cases
			//Even if the following 2 lines resolves this issue https://github.com/ant-media/Ant-Media-Server/issues/7066
			// it's not recommended to have stream id finish with _ 
			if(matcher.group(3).contains("kbps")){
				return matcher.group(2)+ "_";
			}
			return matcher.group(2);
		}

		//if specific bitrate is requested
		String hlsRegex = "(.*)_([0-9]+p|[0-9]+kbps|[0-9]+p[0-9]+kbps).m3u8$"; // matches ending with _[resolution]p[bitrate]kbps.m3u8 or _[resolution]p.m3u8 or _[bitrate]kbps.m3u8
		if (requestURI.matches(hlsRegex)) {
			endIndex = requestURI.lastIndexOf('_'); //because file format is [NAME]_[RESOLUTION]p[bitrate]kbps.m3u8 or [NAME]_[RESOLUTION]p.m3u8 or _[bitrate]kbps.m3u8
			return requestURI.substring(requestURI.lastIndexOf("/")+1, endIndex);
		}

		//if just the m3u8 file
		endIndex = requestURI.lastIndexOf(M3U8_EXTENSION);
		if (endIndex != -1) {
			return requestURI.substring(requestURI.lastIndexOf("/")+1, endIndex);
		}

		//if specific ts file requested
		tsRegex = "(.*)_([0-9]+p|[0-9]+kbps|[0-9]+p[0-9]+kbps)+[0-9]{" + Muxer.SEGMENT_INDEX_LENGTH + "}.(ts|fmp4)$";  // matches ending with _[_240p300kbps0000].ts or _[_300kbps0000].ts or _[_240p0000].ts default ts file extension _[0000].ts
		if (requestURI.matches(tsRegex)) {
			endIndex = requestURI.lastIndexOf('_'); //because file format is [NAME]_[RESOLUTION]p[0000].ts
			return requestURI.substring(requestURI.lastIndexOf("/")+1, endIndex);
		}
		
		//for different suffix with abr
		// Convert the suffix format into a regex pattern
        String suffixRegex = suffixFormat
            .replaceAll("%Y", "[0-9]{4}")   // Year as 4 digits
            .replaceAll("%y", "[0-9]{2}")   // Year as 2 digits
            .replaceAll("%m", "[0-9]{2}")   // Month as 2 digits
            .replaceAll("%d", "[0-9]{2}")   // Day as 2 digits
            .replaceAll("%s", "[0-9]{10}+");     // Seconds since epoch as digits

		tsRegex = "(.*)_([0-9]+p|[0-9]+kbps|[0-9]+p[0-9]+kbps)+" + suffixRegex + "\\.(ts|fmp4)$";  // matches file format with extension
		if (StringUtils.isNotBlank(suffixFormat) && requestURI.matches(tsRegex)) {
			pattern = Pattern.compile(tsRegex);
			matcher = pattern.matcher(requestURI);

			if (matcher.matches()) {
				endIndex = requestURI.lastIndexOf('_'); //because file format is [NAME]_[RESOLUTION]p[0000].ts
				return requestURI.substring(requestURI.lastIndexOf("/")+1, endIndex);
			}
		}
		
		//for different suffix without abr
		tsRegex = "(.*)+" + suffixRegex + "\\.(ts|fmp4)$";  // matches file format with extension
		if (StringUtils.isNotBlank(suffixFormat) && requestURI.matches(tsRegex)) {
			pattern = Pattern.compile(tsRegex);
			matcher = pattern.matcher(requestURI);

			if (matcher.matches()) {
				pattern = Pattern.compile(suffixRegex);
		        matcher = pattern.matcher(requestURI);
				if (matcher.find()) {
					endIndex = matcher.start();
					return requestURI.substring(requestURI.lastIndexOf("/")+1, endIndex);
				}
			}
		}

		//for backward compatibility
		tsRegex = "(.*)_([0-9]+p|[0-9]+kbps|[0-9]+p[0-9]+kbps)+[0-9]{4}.(ts|fmp4)$";  // matches ending with _[_240p300kbps0000].ts or _[_300kbps0000].ts or _[_240p0000].ts default ts file extension _[0000].ts
		if (requestURI.matches(tsRegex)) {
			endIndex = requestURI.lastIndexOf('_'); //because file format is [NAME]_[RESOLUTION]p[0000].ts
			return requestURI.substring(requestURI.lastIndexOf("/")+1, endIndex);
		}
		
		tsRegex = "(.*)[0-9]{"+ Muxer.SEGMENT_INDEX_LENGTH +"}.(ts|fmp4)$";  // matches default ts file extension  [0000].ts
		if (requestURI.matches(tsRegex)) {
			endIndex = requestURI.lastIndexOf('.'); //because file format is [NAME][0000].ts
			return requestURI.substring(requestURI.lastIndexOf("/")+1, endIndex-Muxer.SEGMENT_INDEX_LENGTH);
		}

		//for backward compatibility
		tsRegex = "(.*)[0-9]{4}.(ts|fmp4)$";  // matches default ts file extension  [0000].ts
		if (requestURI.matches(tsRegex)) {
			endIndex = requestURI.lastIndexOf('.'); //because file format is [NAME][0000].ts
			return requestURI.substring(requestURI.lastIndexOf("/")+1, endIndex-4);
		}
		
		//streamId_underline_test-2021-05-18_11-26-26.842.mp4 and streamId_underline_test-2021-05-18_11-26-26.842_360p500kbps.mp4 
		String vodDatetimeRegex = "(.*)+(-20)[0-9][0-9]+(-)+([0-9][0-9])+(.*)";
		String vodResolutionBitrateRegex = "(.*)+_[0-9]+p+[0-9]+kbps+(.*)";
		if (requestURI.matches(vodDatetimeRegex)) 
		{
			endIndex = requestURI.lastIndexOf('_'); //if multiple files with same id requested such as : 541211332342978513714151_480p_1.mp4 
			startIndex = requestURI.lastIndexOf("/");
			//_480p regex
			if(requestURI.matches(vodResolutionBitrateRegex)) {
				requestURI = requestURI.substring(startIndex, endIndex);
				endIndex = requestURI.lastIndexOf('.');
				//Remove -2021-05-18_11-26-26 character size
				endIndex -= Muxer.DATE_TIME_PATTERN.length()-3; 
				startIndex = 0;
			}
			else {
				//Remove -2021-05-18 character size
				endIndex -= Muxer.DATE_TIME_PATTERN.length()-12;
			}
			return requestURI.substring(startIndex+1, endIndex);
		}

		//if multiple files with same id requested such as : 541211332342978513714151_480p5000kbps_1.mp4 or 541211332342978513714151_480p500kbps.mp4 
		if (requestURI.matches(vodResolutionBitrateRegex)) 
		{
			endIndex = requestURI.lastIndexOf('_'); //if multiple files with same id requested such as : 541211332342978513714151_480p500kbps_1.mp4 
			startIndex = requestURI.lastIndexOf("/");
			if(requestURI.substring(startIndex+1, endIndex).matches(vodResolutionBitrateRegex)) 
			{
				requestURI = requestURI.substring(startIndex, endIndex);
				endIndex = requestURI.lastIndexOf('_');
				startIndex = 0;
			}
			return requestURI.substring(startIndex+1, endIndex);
		}

		//if default mp4 file requested such as: 541211332342978513714151.mp4, 541211332342978513714151_23.mp4
		String underScoreRegex = "(.*)_[0-9]+(.*)";
		endIndex = Math.max(requestURI.lastIndexOf(".mp4"), requestURI.lastIndexOf(".mp3"));
		if (endIndex == -1) 
		{
			//if default webm file requested such as: 541211332342978513714151.webm
			endIndex = requestURI.lastIndexOf(".webm");
		}

		if (endIndex != -1) 
		{
			if (requestURI.matches(underScoreRegex)) 
			{
				endIndex = requestURI.lastIndexOf("_");
			}
			return requestURI.substring(requestURI.lastIndexOf("/")+1, endIndex);
		}


		return null;
	}


}
