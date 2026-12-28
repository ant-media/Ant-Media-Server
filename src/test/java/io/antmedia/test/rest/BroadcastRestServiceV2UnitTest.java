package io.antmedia.test.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.apache.commons.lang3.RandomStringUtils;
import org.awaitility.Awaitility;
import org.bytedeco.ffmpeg.global.avformat;
import org.junit.Rule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.rules.TestRule;
import org.junit.rules.TestWatcher;
import org.junit.runner.Description;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.red5.server.api.IContext;
import org.red5.server.api.scope.IScope;
import org.red5.server.api.stream.IStreamCapableConnection;
import org.red5.server.scope.Scope;
import org.red5.server.stream.ClientBroadcastStream;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;
import org.springframework.test.context.ContextConfiguration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.amazonaws.event.ProgressEvent;
import com.amazonaws.event.ProgressEventType;
import com.amazonaws.event.ProgressListener;
import com.google.common.io.Files;

import io.antmedia.AntMediaApplicationAdapter;
import io.antmedia.AppSettings;
import io.antmedia.RecordType;
import io.antmedia.integration.CameraEmulator;
import io.antmedia.datastore.db.DataStore;
import io.antmedia.datastore.db.InMemoryDataStore;
import io.antmedia.datastore.db.MapDBStore;
import io.antmedia.datastore.db.RedisStore;
import io.antmedia.datastore.db.types.Broadcast;
import io.antmedia.datastore.db.types.Broadcast.PlayListItem;
import io.antmedia.datastore.db.types.BroadcastUpdate;
import io.antmedia.datastore.db.types.ConnectionEvent;
import io.antmedia.datastore.db.types.Endpoint;
import io.antmedia.datastore.db.types.StreamInfo;
import io.antmedia.datastore.db.types.Subscriber;
import io.antmedia.datastore.db.types.Token;
import io.antmedia.ipcamera.OnvifCamera;
import io.antmedia.ipcamera.onvifdiscovery.DeviceDiscovery;
import io.antmedia.muxer.HLSMuxer;
import io.antmedia.muxer.IAntMediaStreamHandler;
import io.antmedia.muxer.Mp4Muxer;
import io.antmedia.muxer.MuxAdaptor;
import io.antmedia.muxer.Muxer;
import io.antmedia.muxer.RecordMuxer;
import io.antmedia.rest.BroadcastRestService;
import io.antmedia.rest.RestServiceBase;
import io.antmedia.rest.RestServiceBase.BroadcastStatistics;
import io.antmedia.rest.RootRestService;
import io.antmedia.rest.WebRTCClientStats;
import io.antmedia.rest.model.BasicStreamInfo;
import io.antmedia.rest.model.Result;
import io.antmedia.rest.model.Version;
import io.antmedia.security.ITokenService;
import io.antmedia.settings.ServerSettings;
import io.antmedia.statistic.DashViewerStats;
import io.antmedia.statistic.HlsViewerStats;
import io.antmedia.statistic.IStatsCollector;
import io.antmedia.statistic.type.StreamMetricsHistory;
import io.antmedia.statistic.StatsCollector;
import io.antmedia.storage.StorageClient;
import io.antmedia.streamsource.PlaylistController;
import io.antmedia.streamsource.StreamFetcher;
import io.antmedia.streamsource.StreamFetcherManager;
import io.antmedia.test.StreamSchedularUnitTest;
import io.antmedia.webrtc.VideoCodec;
import io.antmedia.webrtc.api.IWebRTCAdaptor;
import io.vertx.core.Vertx;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;

@ContextConfiguration(locations = { "test.xml" })
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
@Testcontainers
public class BroadcastRestServiceV2UnitTest {


	private BroadcastRestService restServiceReal = null;

	static {
		System.setProperty("red5.deployment.type", "junit");
		System.setProperty("red5.root", ".");
		avformat.avformat_network_init();
	}

	Vertx vertx = io.vertx.core.Vertx.vertx();

	@Container
	public static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:6-alpine"))
			.withExposedPorts(6379);


	@BeforeEach
	public void before() {
		restServiceReal = new BroadcastRestService();
	}

	@AfterEach
	public void after() {
		restServiceReal = null;
		CameraEmulator.stopIfStarted();
	}

	private String redisUri() {
		return "redis://" + redis.getHost() + ":" + redis.getFirstMappedPort();
	}


	@Rule
	public TestRule watcher = new TestWatcher() {
		protected void starting(Description description) {
			System.out.println("Starting test: " + description.getMethodName());
		}

		protected void failed(Throwable e, Description description) {
			System.out.println("Failed test: " + description.getMethodName());
		}

		;

		protected void finished(Description description) {
			System.out.println("Finishing test: " + description.getMethodName());
		}

		;
	};


	@Test
	public void testUpdatePlayListItemDuration() {

		Broadcast broadcast = new Broadcast();

		List<PlayListItem> playlist = new ArrayList<PlayListItem>();
		PlayListItem item = new PlayListItem(StreamSchedularUnitTest.VALID_MP4_URL, AntMediaApplicationAdapter.VOD);
		PlayListItem item2 = new PlayListItem(StreamSchedularUnitTest.VALID_MP4_URL, AntMediaApplicationAdapter.STREAM_SOURCE);
		playlist.add(item);
		playlist.add(item2);

		broadcast.setPlayListItemList(playlist);

		BroadcastRestService.updatePlayListItemDurationsIfApplicable(broadcast.getPlayListItemList(), broadcast.getStreamId());

		assertEquals(10000, item.getDurationInMs());
		assertEquals(0, item2.getDurationInMs());
	}


	@Test
	public void testGetDuration() {

		Result result = restServiceReal.getDuration(StreamSchedularUnitTest.VALID_MP4_URL);
		assertEquals(10000, Integer.valueOf(result.getDataId()).intValue());
		assertTrue(result.isSuccess());


		result = restServiceReal.getDuration(StreamSchedularUnitTest.INVALID_MP4_URL);		
		assertEquals(-2, Integer.valueOf(result.getErrorId()).intValue());
		assertFalse(result.isSuccess());

		result = restServiceReal.getDuration(null);		
		assertFalse(result.isSuccess());

	}


	@Test
	public void testBugBroadcastStatisticNull() {
		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);

		AntMediaApplicationAdapter app = new AntMediaApplicationAdapter();

		ApplicationContext context = mock(ApplicationContext.class);

		restServiceReal.setAppCtx(context);
		restServiceReal.setApplication(app);
		restServiceReal.setScope(scope);
		restServiceReal.setDataStore(new InMemoryDataStore("testdb"));


		BroadcastStatistics broadcastStatistics = restServiceReal.getBroadcastStatistics(null);
		assertNotNull(broadcastStatistics);
		assertEquals(-1, broadcastStatistics.totalHLSWatchersCount);
		assertEquals(-1, broadcastStatistics.totalDASHWatchersCount);
		assertEquals(-1, broadcastStatistics.totalRTMPWatchersCount);
		assertEquals(-1, broadcastStatistics.totalWebRTCWatchersCount);
	}

	@Test
	public void testTotalBroadcastStatistic() {
		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);

		AntMediaApplicationAdapter app = new AntMediaApplicationAdapter();

		ApplicationContext context = mock(ApplicationContext.class);

		restServiceReal.setAppCtx(context);
		restServiceReal.setApplication(app);
		restServiceReal.setScope(scope);
		restServiceReal.setDataStore(new InMemoryDataStore("testdb"));

		IWebRTCAdaptor webrtcAdaptor = Mockito.mock(IWebRTCAdaptor.class);
		when(context.getBean(IWebRTCAdaptor.BEAN_NAME)).thenReturn(webrtcAdaptor);
		when(context.containsBean(IWebRTCAdaptor.BEAN_NAME)).thenReturn(true);

		HlsViewerStats hlsViewerStats = mock(HlsViewerStats.class);
		when(context.getBean(HlsViewerStats.BEAN_NAME)).thenReturn(hlsViewerStats);
		when(context.containsBean(HlsViewerStats.BEAN_NAME)).thenReturn(true);

		DashViewerStats dashViewerStats = mock(DashViewerStats.class);
		when(context.getBean(DashViewerStats.BEAN_NAME)).thenReturn(dashViewerStats);
		when(context.containsBean(DashViewerStats.BEAN_NAME)).thenReturn(true);

		BroadcastStatistics broadcastStatistics = restServiceReal.getBroadcastTotalStatistics();
		assertNotNull(broadcastStatistics);
		assertEquals(0, broadcastStatistics.totalHLSWatchersCount);
		assertEquals(0, broadcastStatistics.totalWebRTCWatchersCount);
		assertEquals(0, broadcastStatistics.totalDASHWatchersCount);

		when(context.containsBean(IWebRTCAdaptor.BEAN_NAME)).thenReturn(true);

	}

	@Test
	public void testEnableRecording() {
		BroadcastRestService restServiceSpy = Mockito.spy(restServiceReal);

		Mockito.doReturn(null).when(restServiceSpy).enableRecordMuxing(Mockito.anyString(), Mockito.anyBoolean(),Mockito.anyString(), anyInt());
		Mockito.doReturn(null).when(restServiceSpy).enableRecordMuxing(Mockito.anyString(), Mockito.anyBoolean(),Mockito.anyString(), anyInt());

		restServiceSpy.enableRecording("streamId", true, null, 0);
		verify(restServiceSpy).enableRecordMuxing("streamId", true,"mp4", 0);

		restServiceSpy.enableRecording("streamId", false, null, 0);
		verify(restServiceSpy).enableRecordMuxing("streamId", false,"mp4", 0);


		restServiceSpy.enableRecording("streamId", true, "webm", 0);
		verify(restServiceSpy).enableRecordMuxing("streamId", true,"webm", 0);

		restServiceSpy.enableRecording("streamId", false, "webm", 0);
		verify(restServiceSpy).enableRecordMuxing("streamId", false,"webm", 0);

		restServiceSpy.enableRecording("streamId", true, "mp4", 0);
		verify(restServiceSpy, times(2)).enableRecordMuxing("streamId", true,"mp4", 0);

		restServiceSpy.enableRecording("streamId", true, "mp4", 480);
		verify(restServiceSpy, times(1)).enableRecordMuxing("streamId", true,"mp4", 480);

	}

	@Test
	public void testWebRTCClientStats() {
		//create stream
		String streamId = RandomStringUtils.randomAlphanumeric(8);
		BroadcastRestService restServiceSpy = Mockito.spy(restServiceReal);
		//mock webrtc adaptor
		IWebRTCAdaptor webrtcAdaptor = Mockito.mock(IWebRTCAdaptor.class);

		Mockito.doReturn(webrtcAdaptor).when(restServiceSpy).getWebRTCAdaptor();

		//create random number of webrtc client stats 
		List<WebRTCClientStats> statsList = new ArrayList<>();
		int clientCount = (int)(Math.random()*999) + 70;

		for (int i = 0; i < clientCount; i++) {
			statsList.add(new WebRTCClientStats(500, 400, 40, 20, 0, 0, 0, "info", "192.168.1.1"));
		}

		Mockito.when(webrtcAdaptor.getWebRTCClientStats(Mockito.anyString())).thenReturn(statsList);

		//fetch 20 stats
		List<WebRTCClientStats> webRTCClientStatsList = restServiceSpy.getWebRTCClientStatsListV2(0, 20, streamId);

		//check 20 stats
		for(int i = 0; i< 20; i++) {
			assertEquals(statsList.get(i), webRTCClientStatsList.get(i));
		}

		//fetch 60 stats
		webRTCClientStatsList = restServiceSpy.getWebRTCClientStatsListV2(0, 60, streamId);
		//check return list 50
		assertEquals(50, webRTCClientStatsList.size());

		//check values
		for(int i = 0; i< 50; i++) {
			assertEquals(statsList.get(i), webRTCClientStatsList.get(i));
		}

		//request offset for minus value, it should return between 0 to size
		webRTCClientStatsList = restServiceSpy.getWebRTCClientStatsListV2(-10, 10, streamId);
		assertEquals(10, webRTCClientStatsList.size());
		//check values
		for(int i = 0; i< 10; i++) {
			assertEquals(statsList.get(i), webRTCClientStatsList.get(i));
		}


		webRTCClientStatsList = restServiceSpy.getWebRTCClientStatsListV2(20, 40, streamId);
		assertEquals(40, webRTCClientStatsList.size());
		//check values
		for(int i = 20; i < 60; i++) {
			assertEquals(statsList.get(i), webRTCClientStatsList.get(i-20));
		}


		webRTCClientStatsList = restServiceSpy.getWebRTCClientStatsListV2(clientCount, 40, streamId);
		assertEquals(0, webRTCClientStatsList.size());


		Mockito.doReturn(null).when(restServiceSpy).getWebRTCAdaptor();
		webRTCClientStatsList = restServiceSpy.getWebRTCClientStatsListV2(clientCount, 40, streamId);
		assertEquals(0, webRTCClientStatsList.size());

	}




	@Test
	public void testBugGetBroadcastStatistics() {
		Scope scope = mock(Scope.class);
		String scopeName = "junit";
		when(scope.getName()).thenReturn(scopeName);

		AntMediaApplicationAdapter app = mock(AntMediaApplicationAdapter.class);
		when(app.getScope()).thenReturn(scope);

		ApplicationContext context = mock(ApplicationContext.class);
		when(context.getBean(AntMediaApplicationAdapter.BEAN_NAME)).thenReturn(app);
		restServiceReal.setAppCtx(context);

		InMemoryDataStore dataStore = new InMemoryDataStore("testdb");
		dataStore.setAppSettings(new AppSettings());
		restServiceReal.setDataStore(dataStore);
		Broadcast broadcast = new Broadcast();
		broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
		broadcast.setUpdateTime(System.currentTimeMillis());
		String streamId = dataStore.save(broadcast);

		dataStore.updateHLSViewerCount(streamId, 30, broadcast.getStartTime());
		BroadcastStatistics broadcastStatistics = restServiceReal.getBroadcastStatistics(streamId);
		assertNotNull(broadcastStatistics);
		assertEquals(30, broadcastStatistics.totalHLSWatchersCount);

	}


	@Test
	public void testGetToken() {

		InMemoryDataStore datastore = mock(InMemoryDataStore.class);
		restServiceReal.setDataStore(datastore);
		String streamId = "stream " + (int)(Math.random() * 1000);


		ApplicationContext appContext = mock(ApplicationContext.class);

		when(appContext.containsBean(ITokenService.BeanName.TOKEN_SERVICE.toString())).thenReturn(false);
		restServiceReal.setAppCtx(appContext);
		Object tokenReturn = restServiceReal.getTokenV2(streamId, 123432, Token.PLAY_TOKEN, "testRoom").getEntity();
		assertTrue(tokenReturn instanceof Result);
		Result result = (Result) tokenReturn;
		//it should be false, because there is no token service in the context
		assertFalse(result.isSuccess());	

		ITokenService tokenService = mock(ITokenService.class);
		{
			when(appContext.containsBean(ITokenService.BeanName.TOKEN_SERVICE.toString())).thenReturn(true);
			when(tokenService.createToken(streamId, 123432, Token.PLAY_TOKEN, "testRoom"))
			.thenReturn(null);
			when(appContext.getBean(ITokenService.BeanName.TOKEN_SERVICE.toString())).thenReturn(tokenService);

			tokenReturn = restServiceReal.getTokenV2(streamId, 123432, Token.PLAY_TOKEN, "testRoom").getEntity();
			assertTrue(tokenReturn instanceof Result);
			result = (Result) tokenReturn;
			//it should be false, becuase getTokenV2 service returns null
			assertFalse(result.isSuccess());	
		}

		Token token = new Token();
		token.setStreamId(streamId);
		token.setExpireDate(123432);
		token.setTokenId(RandomStringUtils.randomAlphabetic(8));
		token.setType(Token.PLAY_TOKEN);

		{
			when(tokenService.createToken(streamId, 123432, Token.PLAY_TOKEN, "testRoom" ))
			.thenReturn(token);
			restServiceReal.setAppCtx(appContext);


			tokenReturn = (Object) restServiceReal.getTokenV2(streamId, 123432, Token.PLAY_TOKEN, "testRoom").getEntity();
			assertTrue(tokenReturn instanceof Result);
			result = (Result) tokenReturn;
			assertFalse(result.isSuccess());
		}

		//check create token is called
		Mockito.verify(tokenService, Mockito.times(2)).createToken(streamId, 123432, Token.PLAY_TOKEN, "testRoom");
		//check saveToken is called
		Mockito.verify(datastore).saveToken(token);

		{	
			//set stream id null and it should return false
			tokenReturn = restServiceReal.getTokenV2(null, 0, Token.PLAY_TOKEN, "testRoom").getEntity();
			assertTrue(tokenReturn instanceof Result);
			result = (Result) tokenReturn;
			assertFalse(result.isSuccess());	
		}

		{	
			//set token type null and it should return false
			tokenReturn = restServiceReal.getTokenV2(streamId, 123432, null, "testRoom").getEntity();
			assertTrue(tokenReturn instanceof Result);
			result = (Result) tokenReturn;
			assertFalse(result.isSuccess());
		}

		{
			//set token type to Publish (must be publish)
			tokenReturn = restServiceReal.getTokenV2(streamId, 123432, "Publish", "testRoom").getEntity();
			assertTrue(tokenReturn instanceof Result);
			result = (Result) tokenReturn;
			assertFalse(result.isSuccess());

		}

		{
			//set token type to Play (must be play)
			tokenReturn = restServiceReal.getTokenV2(streamId, 123432, "Play", "testRoom").getEntity();
			assertTrue(tokenReturn instanceof Result);
			result = (Result) tokenReturn;
			assertFalse(result.isSuccess());

		}

		Mockito.when(datastore.saveToken(Mockito.any())).thenReturn(true);
		tokenReturn = (Object) restServiceReal.getTokenV2(streamId, 123432, Token.PLAY_TOKEN, "testRoom").getEntity();
		assertTrue(tokenReturn instanceof Token);
		assertEquals(((Token)tokenReturn).getTokenId(), token.getTokenId());

	}

	@Test
	public void testGetJwtToken() {

		InMemoryDataStore datastore = mock(InMemoryDataStore.class);
		restServiceReal.setDataStore(datastore);
		String streamId = "stream " + (int)(Math.random() * 1000);

		AppSettings settings = mock(AppSettings.class);
		settings.setJwtStreamSecretKey("testtesttesttesttesttesttesttest");
		restServiceReal.setAppSettings(settings);

		ApplicationContext appContext = mock(ApplicationContext.class);


		when(appContext.containsBean(ITokenService.BeanName.TOKEN_SERVICE.toString())).thenReturn(false);
		restServiceReal.setAppCtx(appContext);
		Object tokenReturn = restServiceReal.getJwtTokenV2(streamId, 123432, Token.PLAY_TOKEN, "testRoom").getEntity();
		assertTrue(tokenReturn instanceof Result);
		Result result = (Result) tokenReturn;
		//it should be false, because there is no token service in the context
		assertFalse(result.isSuccess());	

		ITokenService tokenService = mock(ITokenService.class);
		{
			when(appContext.containsBean(ITokenService.BeanName.TOKEN_SERVICE.toString())).thenReturn(true);
			when(tokenService.createJwtToken(streamId, 123432, Token.PLAY_TOKEN, "testRoom"))
			.thenReturn(null);
			when(appContext.getBean(ITokenService.BeanName.TOKEN_SERVICE.toString())).thenReturn(tokenService);

			tokenReturn = restServiceReal.getJwtTokenV2(streamId, 123432, Token.PLAY_TOKEN, "testRoom").getEntity();
			assertTrue(tokenReturn instanceof Result);
			result = (Result) tokenReturn;
			//it should be false, because token service returns null
			assertFalse(result.isSuccess());	
		}

		Token token = new Token();
		token.setStreamId(streamId);
		token.setExpireDate(123432);
		token.setTokenId(RandomStringUtils.randomAlphabetic(8));
		token.setType(Token.PLAY_TOKEN);

		{
			when(tokenService.createJwtToken(streamId, 123432, Token.PLAY_TOKEN, "testRoom" ))
			.thenReturn(token);
			restServiceReal.setAppCtx(appContext);

			tokenReturn = (Object) restServiceReal.getJwtTokenV2(streamId, 123432, Token.PLAY_TOKEN, "testRoom").getEntity();
			assertTrue(tokenReturn instanceof Token);
			token = (Token) tokenReturn;
			assertEquals(((Token)tokenReturn).getTokenId(), token.getTokenId());
		}

		//check create token is called
		Mockito.verify(tokenService, Mockito.times(2)).createJwtToken(streamId, 123432, Token.PLAY_TOKEN, "testRoom");

		{	
			//set stream id null and it should return false
			tokenReturn = restServiceReal.getJwtTokenV2(null, 0, Token.PLAY_TOKEN, "testRoom").getEntity();
			assertTrue(tokenReturn instanceof Result);
			result = (Result) tokenReturn;
			assertFalse(result.isSuccess());	
		}

		{	
			//set token type null and it should return false
			tokenReturn = restServiceReal.getJwtTokenV2(streamId, 123432, null, "testRoom").getEntity();
			assertTrue(tokenReturn instanceof Result);
			result = (Result) tokenReturn;
			assertFalse(result.isSuccess());
		}

		Mockito.when(datastore.saveToken(Mockito.any())).thenReturn(true);
		tokenReturn = (Object) restServiceReal.getJwtTokenV2(streamId, 123432, Token.PLAY_TOKEN, "testRoom").getEntity();
		assertTrue(tokenReturn instanceof Token);
		assertEquals(((Token)tokenReturn).getTokenId(), token.getTokenId());

	}

	@Test
	public void testSettingsListenerHookURL() {
		AppSettings settings = mock(AppSettings.class);
		String hookURL = "http://url_hook";
		when(settings.getListenerHookURL()).thenReturn(hookURL);

		String serverName = "fually.qualified.domain.name";

		ServerSettings serverSettings = mock(ServerSettings.class);
		when(serverSettings.getServerName()).thenReturn(serverName);
		restServiceReal.setServerSettings(serverSettings);

		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);

		restServiceReal.setScope(scope);

		restServiceReal.setAppSettings(settings);

		Broadcast broadcast = new Broadcast(null, "name");
		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);
		Broadcast createBroadcast = (Broadcast) restServiceReal.createBroadcast(broadcast, false).getEntity();

		assertEquals(hookURL, createBroadcast.getListenerHookURL());

		Broadcast broadcastTmp = (Broadcast) restServiceReal.getBroadcast(createBroadcast.getStreamId()).getEntity();

		assertEquals(hookURL, broadcastTmp.getListenerHookURL());


		//this makes the test code enter getHostAddress method
		when(serverSettings.getServerName()).thenReturn(null);



		Response response = (Response) restServiceReal.createBroadcast(broadcast, false);
		//return bad request because there is already a broadcast with the same id
		assertEquals(Status.BAD_REQUEST.getStatusCode(), response.getStatus());

		//this case makes the test code get address from static field
		response = restServiceReal.createBroadcast(broadcast, false);
		//return bad request because there is already a broadcast with the same id
		assertEquals(Status.BAD_REQUEST.getStatusCode(), response.getStatus());
	}

	@Test
	public void testPreferredFetcherNode() {
		restServiceReal.setAppSettings(new AppSettings());
		restServiceReal.setServerSettings(mock(ServerSettings.class));
		Scope scope = mock(Scope.class);
		when(scope.getName()).thenReturn("scope");
		restServiceReal.setScope(scope);
		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);

		//a client that does not know the field, or sends it empty, creates as before
		Broadcast without = (Broadcast) restServiceReal.createBroadcast(new Broadcast(null, "without"), false).getEntity();
		assertNull(store.get(without.getStreamId()).getPreferredFetcherNode());
		Broadcast empty = new Broadcast(null, "empty");
		empty.setPreferredFetcherNode("");
		assertEquals("", store.get(((Broadcast) restServiceReal.createBroadcast(empty, false).getEntity()).getStreamId()).getPreferredFetcherNode());

		Broadcast pinned = new Broadcast(null, "pinned");
		pinned.setPreferredFetcherNode("10.0.0.5");
		String streamId = ((Broadcast) restServiceReal.createBroadcast(pinned, false).getEntity()).getStreamId();
		assertEquals("10.0.0.5", store.get(streamId).getPreferredFetcherNode());

		//anything but an address is refused before anything is saved
		Broadcast invalid = new Broadcast(null, "invalid");
		invalid.setPreferredFetcherNode("10.0.0.5\nforged log line");
		long saved = store.getTotalBroadcastNumber();
		Response refused = restServiceReal.createBroadcast(invalid, false);
		assertEquals(Status.BAD_REQUEST.getStatusCode(), refused.getStatus());
		assertEquals(saved, store.getTotalBroadcastNumber());

		BroadcastUpdate update = new BroadcastUpdate();
		update.setPreferredFetcherNode("10.0.0.6 ");
		assertFalse(restServiceReal.updateBroadcast(streamId, update).isSuccess());
		assertEquals("10.0.0.5", store.get(streamId).getPreferredFetcherNode());

		update.setPreferredFetcherNode("fd00::6");
		assertTrue(restServiceReal.updateBroadcast(streamId, update).isSuccess());
		assertEquals("fd00::6", store.get(streamId).getPreferredFetcherNode());

		update.setPreferredFetcherNode("10.0.0.6");
		assertTrue(restServiceReal.updateBroadcast(streamId, update).isSuccess());
		assertEquals("10.0.0.6", store.get(streamId).getPreferredFetcherNode());

		//an update without it keeps it, an empty one clears it
		BroadcastUpdate rename = new BroadcastUpdate();
		rename.setName("renamed");
		assertTrue(restServiceReal.updateBroadcast(streamId, rename).isSuccess());
		assertEquals("10.0.0.6", store.get(streamId).getPreferredFetcherNode());
		BroadcastUpdate clear = new BroadcastUpdate();
		clear.setPreferredFetcherNode("");
		assertTrue(restServiceReal.updateBroadcast(streamId, clear).isSuccess());
		assertEquals("", store.get(streamId).getPreferredFetcherNode());
	}

	private static Broadcast streamWithId(String id) throws Exception {
		Broadcast b = new Broadcast();
		b.setStreamId(id);
		return b;
	}

	private static Result findById(List<Result> results, String id) {
		return results.stream().filter(r -> id.equals(r.getDataId())).findFirst().orElse(null);
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testCreateBroadcastList() throws Exception {
		restServiceReal.setAppSettings(mock(AppSettings.class));

		ServerSettings serverSettings = mock(ServerSettings.class);
		when(serverSettings.getServerName()).thenReturn("fully.qualified.domain.name");
		restServiceReal.setServerSettings(serverSettings);

		ApplicationContext context = mock(ApplicationContext.class);
		restServiceReal.setAppCtx(context);
		when(context.containsBean(any())).thenReturn(false);

		Scope scope = mock(Scope.class);
		when(scope.getName()).thenReturn("scope");
		restServiceReal.setScope(scope);

		AntMediaApplicationAdapter appAdaptor = Mockito.spy(new AntMediaApplicationAdapter());
		ClientBroadcastStream broadcastStream = mock(ClientBroadcastStream.class);
		IStreamCapableConnection streamCapableConnection = mock(IStreamCapableConnection.class);
		when(broadcastStream.getConnection()).thenReturn(streamCapableConnection);
		Mockito.doReturn(broadcastStream).when(appAdaptor).getBroadcastStream(Mockito.any(), Mockito.anyString());
		restServiceReal.setApplication(appAdaptor);

		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);

		// empty / null list -> 400
		assertEquals(Status.BAD_REQUEST.getStatusCode(), restServiceReal.createBroadcastList(null, null).getStatus());
		assertEquals(Status.BAD_REQUEST.getStatusCode(), restServiceReal.createBroadcastList(new ArrayList<>(), null).getStatus());

		// all-new, no onDuplicate -> 200, everything created
		List<Broadcast> newOnes = new ArrayList<>();
		newOnes.add(streamWithId("stream-a"));
		newOnes.add(streamWithId("stream-b"));
		Response createdResp = restServiceReal.createBroadcastList(newOnes, null);
		assertEquals(Status.OK.getStatusCode(), createdResp.getStatus());
		List<Result> createdResults = (List<Result>) createdResp.getEntity();
		assertEquals(2, createdResults.size());
		assertTrue(createdResults.stream().allMatch(r -> r.isSuccess() && "created".equals(r.getMessage())));
		assertNotNull(store.get("stream-a"));
		assertNotNull(store.get("stream-b"));
		assertEquals(2, restServiceReal.getBroadcastList(0, 100, null, null, null, null).size());

		// fail mode with an existing id -> 400, nothing created
		List<Broadcast> withDupe = new ArrayList<>();
		withDupe.add(streamWithId("stream-a")); // exists
		withDupe.add(streamWithId("stream-c")); // new
		assertEquals(Status.BAD_REQUEST.getStatusCode(), restServiceReal.createBroadcastList(withDupe, null).getStatus());
		assertNull(store.get("stream-c"));
		assertEquals(2, restServiceReal.getBroadcastList(0, 100, null, null, null, null).size());

		// skip mode -> existing skipped, new created
		List<Broadcast> skipList = new ArrayList<>();
		skipList.add(streamWithId("stream-a")); // exists -> skipped
		skipList.add(streamWithId("stream-c")); // new -> created
		List<Result> skipResults = (List<Result>) restServiceReal.createBroadcastList(skipList, "skip").getEntity();
		assertEquals("skipped", findById(skipResults, "stream-a").getMessage());
		assertEquals("created", findById(skipResults, "stream-c").getMessage());
		assertEquals(3, restServiceReal.getBroadcastList(0, 100, null, null, null, null).size());

		// overwrite mode -> existing replaced, new created
		Broadcast renamedA = streamWithId("stream-a");
		renamedA.setName("renamed");
		List<Broadcast> overList = new ArrayList<>();
		overList.add(renamedA);                 // exists -> overridden
		overList.add(streamWithId("stream-d")); // new -> created
		List<Result> overResults = (List<Result>) restServiceReal.createBroadcastList(overList, "overwrite").getEntity();
		assertEquals("overridden", findById(overResults, "stream-a").getMessage());
		assertEquals("created", findById(overResults, "stream-d").getMessage());
		assertEquals("renamed", store.get("stream-a").getName());
		assertEquals(4, restServiceReal.getBroadcastList(0, 100, null, null, null, null).size());

		// invalid id -> failed, a valid item in the same request still processed
		List<Broadcast> mixed = new ArrayList<>();
		mixed.add(streamWithId("bad id"));   // space is not a valid stream id char
		mixed.add(streamWithId("stream-e")); // new -> created
		List<Result> mixedResults = (List<Result>) restServiceReal.createBroadcastList(mixed, null).getEntity();
		assertFalse(findById(mixedResults, "bad id").isSuccess());
		assertEquals("failed", findById(mixedResults, "bad id").getMessage());
		assertEquals("created", findById(mixedResults, "stream-e").getMessage());
		assertNull(store.get("bad id"));
		assertNotNull(store.get("stream-e"));

		// per-item validation matches POST /create: a stream source with a malformed url -> failed
		Broadcast badSource = streamWithId("bad-source");
		badSource.setType(AntMediaApplicationAdapter.STREAM_SOURCE);
		badSource.setStreamUrl("not-a-real-url");
		List<Broadcast> sourceList = new ArrayList<>();
		sourceList.add(badSource);
		List<Result> sourceResults = (List<Result>) restServiceReal.createBroadcastList(sourceList, null).getEntity();
		assertEquals("failed", findById(sourceResults, "bad-source").getMessage());
		assertNull(store.get("bad-source"));
	}

	@Test
	public void testGetStreamMetricsHistoryV2() {
		Scope scope = mock(Scope.class);
		when(scope.getName()).thenReturn("scope");
		restServiceReal.setScope(scope);

		IStatsCollector statsCollector = mock(IStatsCollector.class);
		AntMediaApplicationAdapter app = Mockito.spy(new AntMediaApplicationAdapter());
		doReturn(statsCollector).when(app).getStatsCollector();
		restServiceReal.setApplication(app);

		StreamMetricsHistory history = new StreamMetricsHistory(new long[]{1000}, new int[]{2}, new double[]{1.0},
				new int[]{0}, new int[]{0}, new int[]{0}, new double[]{0.0});
		// scope name and stream id must both reach the collector, or the stub won't match
		when(statsCollector.getStreamMetricsHistory("scope", "stream1")).thenReturn(history);

		assertSame(history, restServiceReal.getStreamMetricsHistoryV2("stream1"));

		// no stats collector -> empty history instead of an NPE
		doReturn(null).when(app).getStatsCollector();
		assertEquals(0, restServiceReal.getStreamMetricsHistoryV2("stream1").getBitrate().length);
	}


	@Test
	public void testRemoveEndpointV2()
	{
		ApplicationContext context = mock(ApplicationContext.class);
		restServiceReal.setAppCtx(context);
		when(context.containsBean(any())).thenReturn(false);

		AppSettings settings = mock(AppSettings.class);
		String serverName = "fully.qualified.domain.name";
		String serverHostAddress = "127.0.1.1";
		restServiceReal.setAppSettings(settings);

		ServerSettings serverSettings = mock(ServerSettings.class);
		when(serverSettings.getServerName()).thenReturn(serverName);
		when(serverSettings.getHostAddress()).thenReturn(serverHostAddress);
		restServiceReal.setServerSettings(serverSettings);


		Broadcast broadcast1 = new Broadcast(null, "name1");
		Broadcast broadcast2 = new Broadcast(null, "name2");
		Broadcast broadcast3 = new Broadcast(null, "name3");
		Broadcast broadcast4 = new Broadcast(null, "name4");
		DataStore store = new RedisStore(redisUri(), "testdb" + RandomStringUtils.randomNumeric(5));
		restServiceReal.setDataStore(store);

		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);
		restServiceReal.setScope(scope);

		assertFalse(restServiceReal.removeEndpoint("any_stream_not_registered", "rtmp://test.endpoint.url/server_test", 0).isSuccess());
		String streamId = null;
		// Standallone Remove RTMP Endpoint with same origin and broadcast
		{			
			Broadcast createBroadcast = (Broadcast) restServiceReal.createBroadcast(broadcast1, false).getEntity();
			streamId = createBroadcast.getStreamId();
			assertNotNull(streamId);

			String endpointURL = "rtmp://test.endpoint.url/test";

			Endpoint endpoint = new Endpoint();
			endpoint.setEndpointUrl(endpointURL);

			Result result = restServiceReal.addEndpoint(streamId, endpoint, 0);
			assertTrue(result.isSuccess());

			assertEquals(1, store.get(streamId).getEndPointList().size());

			serverHostAddress = "127.0.1.1";
			when(serverSettings.getHostAddress()).thenReturn(serverHostAddress);

			assertTrue(restServiceReal.removeEndpoint(streamId, store.get(streamId).getEndPointList().get(0).getEndpointServiceId(), 0).isSuccess());

			assertEquals(0, store.get(streamId).getEndPointList().size());
		}

		// Standallone Remove RTMP Endpoint with different origin and broadcast
		{	
			Broadcast createBroadcast = (Broadcast) restServiceReal.createBroadcast(broadcast2, false).getEntity();
			streamId = createBroadcast.getStreamId();
			assertNotNull(streamId);

			String endpointURL = "rtmp://test.endpoint.url/test";

			Endpoint endpoint = new Endpoint();
			endpoint.setEndpointUrl(endpointURL);

			Result result = restServiceReal.addEndpoint(streamId, endpoint, 0);
			assertTrue(result.isSuccess());

			assertEquals(1, store.get(streamId).getEndPointList().size());

			serverHostAddress = "55.55.55.55";
			when(serverSettings.getHostAddress()).thenReturn(serverHostAddress);

			assertTrue(restServiceReal.removeEndpoint(streamId, store.get(streamId).getEndPointList().get(0).getEndpointServiceId(), 0).isSuccess());

			assertEquals(0, store.get(streamId).getEndPointList().size());
		}

		// enable Cluster mode with same origin and broadcast
		{
			// Set Default Host Address
			serverHostAddress = "127.0.1.1";
			when(serverSettings.getHostAddress()).thenReturn(serverHostAddress);

			Broadcast createBroadcast = (Broadcast) restServiceReal.createBroadcast(broadcast3, false).getEntity();
			streamId = createBroadcast.getStreamId();
			assertNotNull(streamId);

			BroadcastRestService restServiceSpy = Mockito.spy(restServiceReal);
			MuxAdaptor muxAdaptor = Mockito.mock(MuxAdaptor.class);

			Mockito.doReturn(muxAdaptor).when(restServiceSpy).getMuxAdaptor(streamId);

			Mockito.when(muxAdaptor.stopEndpointStreaming(Mockito.anyString(), Mockito.eq(0))).thenReturn(new Result(true));


			String endpointURL = "rtmp://test.endpoint.url/test";

			Endpoint endpoint = new Endpoint();
			endpoint.setEndpointUrl(endpointURL);

			Result result = restServiceSpy.addEndpoint(streamId, endpoint, 0);
			assertTrue(result.isSuccess());

			assertEquals(1, store.get(streamId).getEndPointList().size());

			BroadcastUpdate broadcastUpdate = new BroadcastUpdate();
			broadcastUpdate.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
			broadcastUpdate.setUpdateTime(System.currentTimeMillis());
			boolean updateStatus = store.updateBroadcastFields(streamId, broadcastUpdate);
			assertTrue(updateStatus);

			when(context.containsBean(any())).thenReturn(true);
			serverHostAddress = "127.0.1.1";
			when(serverSettings.getHostAddress()).thenReturn(serverHostAddress);

			assertTrue(restServiceSpy.removeEndpoint(streamId, store.get(streamId).getEndPointList().get(0).getEndpointServiceId(), 0).isSuccess());
			assertEquals(0, store.get(streamId).getEndPointList().size());
		}

		// enable Cluster mode with different origin and broadcast
		{
			Broadcast createBroadcast = (Broadcast) restServiceReal.createBroadcast(broadcast4, false).getEntity();
			streamId = createBroadcast.getStreamId();
			assertNotNull(streamId);

			BroadcastRestService restServiceSpy = Mockito.spy(restServiceReal);
			MuxAdaptor muxAdaptor = Mockito.mock(MuxAdaptor.class);

			Mockito.doReturn(muxAdaptor).when(restServiceSpy).getMuxAdaptor(streamId);

			Mockito.when(muxAdaptor.stopEndpointStreaming(Mockito.anyString(), Mockito.eq(0))).thenReturn(new Result(true));
			String endpointURL = "rtmp://test.endpoint.url/test";

			Endpoint endpoint = new Endpoint();
			endpoint.setEndpointUrl(endpointURL);

			Result result = restServiceSpy.addEndpoint(streamId, endpoint, 0);
			assertTrue(result.isSuccess());

			assertEquals(1, store.get(streamId).getEndPointList().size());

			BroadcastUpdate broadcastUpdate = new BroadcastUpdate();
			broadcastUpdate.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
			broadcastUpdate.setUpdateTime(System.currentTimeMillis());
			boolean updateStatus = store.updateBroadcastFields(streamId, broadcastUpdate);
			assertTrue(updateStatus);

			when(context.containsBean(any())).thenReturn(true);
			serverHostAddress = "55.55.55.55";
			when(serverSettings.getHostAddress()).thenReturn(serverHostAddress);

			assertFalse(restServiceSpy.removeEndpoint(streamId, store.get(streamId).getEndPointList().get(0).getEndpointServiceId(), 0).isSuccess());
			assertEquals(1, store.get(streamId).getEndPointList().size());
		}

		{
			// Set Default Host Address
			serverHostAddress = "127.0.1.1";
			when(serverSettings.getHostAddress()).thenReturn(serverHostAddress);

			Endpoint endpoint6 = new Endpoint();
			endpoint6.setEndpointUrl("rtmp://test.endpoint.url/any_stream_test");

			assertFalse(restServiceReal.addEndpoint("Not_regsitered_stream_id", endpoint6, 0).isSuccess());

			assertEquals(1, store.get(streamId).getEndPointList().size());
		}

	}

	@Test
	public void testAddEndpointV3() {

		ApplicationContext context = mock(ApplicationContext.class);
		restServiceReal.setAppCtx(context);
		when(context.containsBean(any())).thenReturn(false);

		AppSettings settings = mock(AppSettings.class);
		String serverName = "fully.qualified.domain.name";
		String serverHostAddress = "127.0.1.1";
		restServiceReal.setAppSettings(settings);

		ServerSettings serverSettings = mock(ServerSettings.class);
		when(serverSettings.getServerName()).thenReturn(serverName);
		when(serverSettings.getHostAddress()).thenReturn(serverHostAddress);
		restServiceReal.setServerSettings(serverSettings);


		Broadcast broadcast = new Broadcast(null, "name");
		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);

		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);
		restServiceReal.setScope(scope);

		Broadcast createBroadcast = (Broadcast) restServiceReal.createBroadcast(broadcast, false).getEntity();
		String streamId = createBroadcast.getStreamId();
		assertNotNull(streamId);

		String endpointURL = "rtmp://test.endpoint.url/test";

		Endpoint endpoint = new Endpoint();
		endpoint.setEndpointUrl(endpointURL);

		Result result = restServiceReal.addEndpoint(streamId, endpoint, 0);
		assertTrue(result.isSuccess());
		assertNotNull(result.getDataId());
		String endpointServiceId = result.getDataId();

		endpoint = null;

		assertFalse(restServiceReal.addEndpoint(streamId, endpoint, 0).isSuccess());

		Broadcast broadcast2 = (Broadcast) restServiceReal.getBroadcast(streamId).getEntity();
		assertEquals(broadcast.getStreamId(), broadcast2.getStreamId());

		assertEquals(1, broadcast2.getEndPointList().size());
		Endpoint endpoint2 = broadcast2.getEndPointList().get(0);
		assertEquals(endpointURL, endpoint2.getEndpointUrl());
		assertEquals("generic", endpoint2.getType());
		assertEquals(endpointServiceId, endpoint2.getEndpointServiceId());

		// Standallone Add RTMP Endpoint with same origin and broadcast
		{
			BroadcastRestService restServiceSpy = Mockito.spy(restServiceReal);
			MuxAdaptor muxAdaptor = Mockito.mock(MuxAdaptor.class);

			Mockito.doReturn(muxAdaptor).when(restServiceSpy).getMuxAdaptor(broadcast.getStreamId());

			Mockito.when(muxAdaptor.startEndpointStreaming(Mockito.anyString(), Mockito.eq(0))).thenReturn(new Result(true));

			Endpoint endpoint3 = new Endpoint();
			endpoint3.setEndpointUrl("rtmp://test.endpoint.url/any_stream_test");

			store.updateStatus(broadcast.getStreamId(), AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
			assertTrue(restServiceSpy.addEndpoint(streamId, endpoint3, 0).isSuccess());
		}

		// Standallone Add RTMP Endpoint with different origin and broadcast
		{
			serverHostAddress = "55.55.55.55";
			when(serverSettings.getHostAddress()).thenReturn(serverHostAddress);

			BroadcastRestService restServiceSpy = Mockito.spy(restServiceReal);
			MuxAdaptor muxAdaptor = Mockito.mock(MuxAdaptor.class);

			Mockito.doReturn(muxAdaptor).when(restServiceSpy).getMuxAdaptor(broadcast.getStreamId());

			Mockito.when(muxAdaptor.startEndpointStreaming(Mockito.anyString(), Mockito.eq(0))).thenReturn(new Result(true));

			Endpoint endpoint3 = new Endpoint();
			//This is already in the endpoints list, so it won't be added.
			endpoint3.setEndpointUrl("rtmp://test.endpoint.url/any_stream_test");

			store.updateStatus(broadcast.getStreamId(), AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);

			assertFalse(restServiceSpy.addEndpoint(streamId, endpoint3, 0).isSuccess());

			Endpoint endpoint3true = new Endpoint();
			//This is not included in the endpoints list, so it should be true.
			endpoint3true.setEndpointUrl("rtmp://test.endpoint.url/any_other_stream_test");

			assertTrue(restServiceSpy.addEndpoint(streamId, endpoint3true, 0).isSuccess());
		}

		// enable Cluster mode with same origin and broadcast
		{
			when(context.containsBean(any())).thenReturn(true);
			serverHostAddress = "127.0.1.1";
			when(serverSettings.getHostAddress()).thenReturn(serverHostAddress);


			BroadcastRestService restServiceSpy = Mockito.spy(restServiceReal);
			MuxAdaptor muxAdaptor = Mockito.mock(MuxAdaptor.class);

			Mockito.doReturn(muxAdaptor).when(restServiceSpy).getMuxAdaptor(broadcast.getStreamId());

			Mockito.when(muxAdaptor.startEndpointStreaming(Mockito.anyString(), Mockito.eq(0))).thenReturn(new Result(true));

			Endpoint endpoint4 = new Endpoint();
			//This is already in the endpoints list, so it won't be added.
			endpoint4.setEndpointUrl("rtmp://test.endpoint.url/any_stream_test");

			store.updateStatus(broadcast.getStreamId(), AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);

			assertFalse(restServiceSpy.addEndpoint(streamId, endpoint4, 0).isSuccess());

			Endpoint endpoint4true = new Endpoint();
			//This is not included in the endpoints list, so it should be true.
			endpoint4true.setEndpointUrl("rtmp://test.endpoint.url/any_stream_test2");

			assertTrue(restServiceSpy.addEndpoint(streamId, endpoint4true, 0).isSuccess());
		}

		// enable Cluster mode with different origin and broadcast
		{
			when(context.containsBean(any())).thenReturn(true);
			serverHostAddress = "55.55.55.55";
			when(serverSettings.getHostAddress()).thenReturn(serverHostAddress);

			BroadcastRestService restServiceSpy = Mockito.spy(restServiceReal);
			MuxAdaptor muxAdaptor = Mockito.mock(MuxAdaptor.class);

			Mockito.doReturn(muxAdaptor).when(restServiceSpy).getMuxAdaptor(broadcast.getStreamId());

			Mockito.when(muxAdaptor.startEndpointStreaming(Mockito.anyString(), Mockito.eq(0))).thenReturn(new Result(true));

			Endpoint endpoint5 = new Endpoint();
			endpoint5.setEndpointUrl("rtmp://test.endpoint.url/any_stream_test");

			store.updateStatus(broadcast.getStreamId(), AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
			assertFalse(restServiceSpy.addEndpoint(streamId, endpoint5, 0).isSuccess());

		}

		{
			Endpoint endpoint6 = new Endpoint();
			endpoint6.setEndpointUrl("rtmp://test.endpoint.url/any_stream_test");

			assertFalse(restServiceReal.addEndpoint("Not_regsitered_stream_id", endpoint6, 0).isSuccess());
		}

	}

	@Test
	public void testDeleteBroadcast() {
		AppSettings settings = mock(AppSettings.class);
		String serverName = "fully.qualified.domain.name";
		restServiceReal.setAppSettings(settings);
		ServerSettings serverSettings = mock(ServerSettings.class);
		when(serverSettings.getServerName()).thenReturn(serverName);
		restServiceReal.setServerSettings(serverSettings);

		ApplicationContext context = mock(ApplicationContext.class);
		restServiceReal.setAppCtx(context);
		when(context.containsBean(any())).thenReturn(false);


		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);

		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);
		restServiceReal.setScope(scope);

		AntMediaApplicationAdapter appAdaptor = Mockito.spy(new AntMediaApplicationAdapter());
		ClientBroadcastStream broadcastStream = mock(ClientBroadcastStream.class);
		IStreamCapableConnection streamCapableConnection = mock(IStreamCapableConnection.class);

		when(broadcastStream.getConnection()).thenReturn(streamCapableConnection);
		Mockito.doReturn(broadcastStream).when(appAdaptor).getBroadcastStream(Mockito.any(), Mockito.anyString());

		restServiceReal.setApplication(appAdaptor);

		int streamCount = 15; 
		for (int i = 0; i < streamCount; i++) {
			Broadcast broadcast = new Broadcast(null, "name");
			Broadcast broadcastCreated = (Broadcast) restServiceReal.createBroadcast(broadcast, false).getEntity();
			assertNotNull(broadcastCreated.getStreamId());

			Broadcast broadcast2 = (Broadcast) restServiceReal.getBroadcast(broadcastCreated.getStreamId()).getEntity();
			assertNotNull(broadcast2.getStreamId());
		}

		List<Broadcast> broadcastList = restServiceReal.getBroadcastList(0, 20, null, null, null, null);
		assertEquals(streamCount, broadcastList.size());

		for (Broadcast item: broadcastList) {
			Result result = restServiceReal.deleteBroadcast(item.getStreamId(), false);
			assertTrue(result.isSuccess());
		}

		Mockito.verify(streamCapableConnection, Mockito.times(streamCount)).close();

		// Add test for Cluster
		restServiceReal.setAppCtx(context);
		when(context.containsBean(any())).thenReturn(true);


		// isCluster true / broadcast origin address == server host address / status = broadcasting
		{
			Broadcast broadcast = new Broadcast();
			broadcast.setOriginAdress("55.55.55.55");
			broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
			store.save(broadcast);

			when(restServiceReal.getServerSettings().getHostAddress()).thenReturn("55.55.55.55");

			Result result = restServiceReal.deleteBroadcast(broadcast.getStreamId(), false);
			assertTrue(result.isSuccess());
		}

		// isCluster true / broadcast origin address != server host address / status = finished
		{
			when(restServiceReal.getServerSettings().getHostAddress()).thenReturn("127.0.0.1");

			Broadcast broadcast = new Broadcast();
			broadcast.setOriginAdress("55.55.55.55");
			broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_FINISHED);
			store.save(broadcast);

			when(restServiceReal.getServerSettings().getHostAddress()).thenReturn("127.0.0.1");

			Result result = restServiceReal.deleteBroadcast(broadcast.getStreamId(), false);
			assertTrue(result.isSuccess());
		}

		// isCluster true / broadcast origin address == server host address / status = finished
		{
			when(restServiceReal.getServerSettings().getHostAddress()).thenReturn("127.0.0.1");

			Broadcast broadcast = new Broadcast();
			broadcast.setOriginAdress("55.55.55.55");
			broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_FINISHED);
			store.save(broadcast);

			when(restServiceReal.getServerSettings().getHostAddress()).thenReturn("55.55.55.55");

			Result result = restServiceReal.deleteBroadcast(broadcast.getStreamId(), null);
			assertTrue(result.isSuccess());
		}

	}

	@Test
	public void testDeleteBroadcasts() {
		AppSettings settings = mock(AppSettings.class);
		String serverName = "fully.qualified.domain.name";
		restServiceReal.setAppSettings(settings);
		ServerSettings serverSettings = mock(ServerSettings.class);
		when(serverSettings.getServerName()).thenReturn(serverName);
		restServiceReal.setServerSettings(serverSettings);

		ApplicationContext context = mock(ApplicationContext.class);
		restServiceReal.setAppCtx(context);
		when(context.containsBean(any())).thenReturn(false);


		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);

		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);
		restServiceReal.setScope(scope);

		AntMediaApplicationAdapter appAdaptor = Mockito.spy(new AntMediaApplicationAdapter());
		ClientBroadcastStream broadcastStream = mock(ClientBroadcastStream.class);
		IStreamCapableConnection streamCapableConnection = mock(IStreamCapableConnection.class);

		when(broadcastStream.getConnection()).thenReturn(streamCapableConnection);
		Mockito.doReturn(broadcastStream).when(appAdaptor).getBroadcastStream(Mockito.any(), Mockito.anyString());

		restServiceReal.setApplication(appAdaptor);

		int streamCount = 15;
		for (int i = 0; i < streamCount; i++) {
			Broadcast broadcast = new Broadcast(null, "name");
			Broadcast broadcastCreated = (Broadcast) restServiceReal.createBroadcast(broadcast, false).getEntity();
			assertNotNull(broadcastCreated.getStreamId());

			Broadcast broadcast2 = (Broadcast) restServiceReal.getBroadcast(broadcastCreated.getStreamId()).getEntity();
			assertNotNull(broadcast2.getStreamId());
		}

		List<Broadcast> broadcastList = restServiceReal.getBroadcastList(0, 20, null, null, null, null);
		assertEquals(streamCount, broadcastList.size());

		for (Broadcast item: broadcastList) {
			Result result = restServiceReal.deleteBroadcastsBulk(item.getStreamId());
			assertTrue(result.isSuccess());
		}

		Mockito.verify(streamCapableConnection, Mockito.times(streamCount)).close();

		// Add test for Cluster
		restServiceReal.setAppCtx(context);
		when(context.containsBean(any())).thenReturn(true);

		// isCluster true / broadcast origin address == server host address / status = broadcasting
		{
			Broadcast broadcast = new Broadcast();
			broadcast.setOriginAdress("55.55.55.55");
			broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
			store.save(broadcast);

			when(restServiceReal.getServerSettings().getHostAddress()).thenReturn("55.55.55.55");

			Result result = restServiceReal.deleteBroadcastsBulk(broadcast.getStreamId());
			assertTrue(result.isSuccess());
		}

		// isCluster true / broadcast origin address != server host address / status = finished
		{
			when(restServiceReal.getServerSettings().getHostAddress()).thenReturn("127.0.0.1");

			Broadcast broadcast = new Broadcast();
			broadcast.setOriginAdress("55.55.55.55");
			broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_FINISHED);
			store.save(broadcast);

			when(restServiceReal.getServerSettings().getHostAddress()).thenReturn("127.0.0.1");

			Result result = restServiceReal.deleteBroadcastsBulk(broadcast.getStreamId());
			assertTrue(result.isSuccess());
		}

		// isCluster true / broadcast origin address == server host address / status = finished
		{
			when(restServiceReal.getServerSettings().getHostAddress()).thenReturn("127.0.0.1");

			Broadcast broadcast = new Broadcast();
			broadcast.setOriginAdress("55.55.55.55");
			broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_FINISHED);
			store.save(broadcast);

			when(restServiceReal.getServerSettings().getHostAddress()).thenReturn("55.55.55.55");

			Result result = restServiceReal.deleteBroadcastsBulk(broadcast.getStreamId());
			assertTrue(result.isSuccess());
		}

		{
			Result result = restServiceReal.deleteBroadcastsBulk(null);
			assertFalse(result.isSuccess());

			result = restServiceReal.deleteBroadcastsBulk(null);
			assertFalse(result.isSuccess());
		}
		
		{
			Result result = restServiceReal.deleteBroadcastsBulk("");
			assertFalse(result.isSuccess());

			
		}

	}

	@Test
	public void testGetVersion() {
		RootRestService rootRestService = new RootRestService();
		Version version = rootRestService.getVersion();
		System.out.println("VersionName " + version.getVersionName());
		System.out.println("Expected VersionName " + AntMediaApplicationAdapter.class.getPackage().getImplementationVersion());
		assertEquals(version.getVersionName(), AntMediaApplicationAdapter.class.getPackage().getImplementationVersion());
		System.out.println("VersionType " + version.getVersionType());
		assertEquals(RestServiceBase.COMMUNITY_EDITION, version.getVersionType());
	}

	@Test
	public void testServerNameAndRtmpURL() {
		AppSettings settings = mock(AppSettings.class);
		String serverName = "fully.qualified.domain.name";

		ServerSettings serverSettings = Mockito.spy(new ServerSettings());

		when(serverSettings.getServerName()).thenReturn(serverName);
		restServiceReal.setServerSettings(serverSettings);


		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);

		restServiceReal.setScope(scope);
		restServiceReal.setAppSettings(settings);

		Broadcast broadcast = new Broadcast(null, "name");
		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);
		Broadcast createBroadcast = (Broadcast) restServiceReal.createBroadcast(broadcast, false).getEntity();

		assertEquals("rtmp://" + serverName + "/" + scopeName + "/" + broadcast.getStreamId() , createBroadcast.getRtmpURL());

		when(serverSettings.getServerName()).thenReturn(null);


		broadcast = new Broadcast(null, "name");
		Response response = restServiceReal.createBroadcast(broadcast, false);
		assertEquals(Status.OK.getStatusCode(), response.getStatus());

		assertEquals("rtmp://" + serverSettings.getHostAddress() + "/" + scopeName + "/" + broadcast.getStreamId() , broadcast.getRtmpURL());


		when(serverSettings.getServerName()).thenReturn("");


		broadcast = new Broadcast(null, "name");
		Broadcast createBroadcast3 = (Broadcast) restServiceReal.createBroadcast(broadcast, false).getEntity();


		assertEquals("rtmp://" + serverSettings.getHostAddress() + "/" + scopeName + "/" + broadcast.getStreamId() , createBroadcast3.getRtmpURL());

		// somethings has changed in travis and InetAddress.getLocalHost().getHostAddress() start to return 172.XXX.XXX.XXX and in the firs attemp it returns 127.0.0.1
		//try {
		//	assertEquals(InetAddress.getLocalHost().getHostAddress() , serverSettings.getHostAddress());
		//} catch (UnknownHostException e) {
		//	e.printStackTrace();
		//	fail(e.getMessage());
		//}
	}

	@Test
	public void testWithStreamId() {
		AppSettings settings = mock(AppSettings.class);
		when(settings.getListenerHookURL()).thenReturn(null);
		restServiceReal.setAppSettings(settings);

		ServerSettings serverSettings = Mockito.mock(ServerSettings.class);
		restServiceReal.setServerSettings(serverSettings);


		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);
		restServiceReal.setScope(scope);

		Broadcast broadcast = new Broadcast(null, "name");
		String streamId = "streamId";
		try {
			broadcast.setStreamId(streamId);
		} 
		catch (Exception e) {
			e.printStackTrace();
			fail(e.getMessage());
		}
		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);

		Broadcast createdBroadcast = (Broadcast) restServiceReal.createBroadcast(broadcast, false).getEntity();
		assertNotNull(createdBroadcast.getStreamId());
		//create broadcast method does not reset id, if stream id is set and can be usable, it uses
		assertEquals(createdBroadcast.getStreamId(), streamId);

		assertFalse(createdBroadcast.isZombi());

		//testing Create Broadcast without reset Stream ID

		Broadcast broadcastWithStreamID = new Broadcast(null, "name");
		try {
			broadcastWithStreamID.setStreamId(streamId);
		} 
		catch (Exception e) {
			e.printStackTrace();
			fail(e.getMessage());
		}

		Response response = restServiceReal.createBroadcast(broadcastWithStreamID, false);
		//becase same stream id already exist in the db
		assertEquals(Status.BAD_REQUEST.getStatusCode(), response.getStatus());

	}


	@Test
	public void testRecordFails() {

		ApplicationContext context = mock(ApplicationContext.class);
		restServiceReal.setAppCtx(context);		

		AntMediaApplicationAdapter app = new AntMediaApplicationAdapter();
		restServiceReal.setApplication(app);

		AppSettings settings = mock(AppSettings.class);
		when(settings.getListenerHookURL()).thenReturn(null);
		restServiceReal.setAppSettings(settings);

		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);

		restServiceReal.setScope(scope);

		Broadcast broadcast = new Broadcast(null, "name");
		DataStore store = Mockito.spy(new InMemoryDataStore("testdb"));
		restServiceReal.setDataStore(store);

		ServerSettings serverSettings = Mockito.mock(ServerSettings.class);
		restServiceReal.setServerSettings(serverSettings);
		broadcast.setUpdateTime(System.currentTimeMillis());
		broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
		store.save(broadcast);

		when(context.containsBean(any())).thenReturn(false);

		//Check if stream is on a standalone server

		// Start MP4 Recording && Broadcast Status: Broadcasting, mp4Enabled: 0, it should return false
		Result result = restServiceReal.enableRecordMuxing(broadcast.getStreamId(), true, "mp4", 0);
		assertFalse(result.isSuccess());
		assertEquals("mp4 recording couldn't be started",result.getMessage());

		// Stop MP4 Recording && Broadcast Status: Broadcasting, mp4Enabled: 0, it should return false
		result = restServiceReal.enableRecordMuxing(broadcast.getStreamId(), false,"mp4", 0);
		assertFalse(result.isSuccess());
		assertEquals("mp4 recording couldn't be stopped",result.getMessage());

		Broadcast broadcast2 = new Broadcast(null, "name");
		store.save(broadcast2);

		// Stop WebM Recording && Broadcast Status: created, webmEnabled: 0, it should return true
		result = restServiceReal.enableRecordMuxing(broadcast2.getStreamId(), false,"webm", 0);
		assertTrue(result.isSuccess());

		// Start WebM Recording && Broadcast Status: created, webmEnabled: 0, it should return true
		result = restServiceReal.enableRecording(broadcast2.getStreamId(), true,"webm", 0);
		assertTrue(result.isSuccess());

		// Stop WebM Recording && Broadcast Status: created, webmEnabled: 0, it should return true
		result = restServiceReal.enableRecordMuxing(broadcast2.getStreamId(), false,"webm", 0);
		assertTrue(result.isSuccess());


		Broadcast broadcast3 = new Broadcast(null, "name");
		broadcast3.setUpdateTime(System.currentTimeMillis());
		broadcast3.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
		store.save(broadcast3);

		doReturn(false).when(store).setWebMMuxing(Mockito.any(), Mockito.anyInt());
		result = restServiceReal.enableRecordMuxing(broadcast3.getStreamId(), false,"webm", 0);
		assertFalse(result.isSuccess());
		assertEquals("webm recording couldn't be stopped",result.getMessage());


		//Check if stream is on another cluster node
		broadcast3.setOriginAdress("127.0.0.1");		
		when(restServiceReal.getServerSettings().getHostAddress()).thenReturn("55.55.55.55");
		when(context.containsBean(any())).thenReturn(true);

		String type = "mp4";
		// Start MP4 Recording && Broadcast Status: Broadcasting, mp4Enabled: 0, it should return false
		result = restServiceReal.enableRecordMuxing(broadcast3.getStreamId(), true,type, 0);
		assertFalse(result.isSuccess());
		assertEquals("Please send " + type + " recording request to " + broadcast3.getOriginAdress() + " node or send request in a stopped status.",result.getMessage());

		// Stop MP4 Recording && Broadcast Status: Broadcasting, mp4Enabled: 0, it should return false
		BroadcastRestService restServiceSpy = spy(restServiceReal);
		doReturn(true).when(restServiceSpy).isAlreadyRecording(broadcast3.getStreamId(), RecordType.MP4, 0);
		result = restServiceSpy.enableRecordMuxing(broadcast3.getStreamId(), false,type, 0);		
		assertFalse(result.isSuccess());
		assertEquals("Please send " + type + " recording request to " + broadcast3.getOriginAdress() + " node or send request in a stopped status.",result.getMessage());

	}

	@Test
	public void testSrtPassphraseOverrideValidation() throws Exception {
		AppSettings settings = mock(AppSettings.class);
		restServiceReal.setAppSettings(settings);

		Scope scope = mock(Scope.class);
		when(scope.getName()).thenReturn("scope");
		restServiceReal.setScope(scope);

		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);
		restServiceReal.setServerSettings(mock(ServerSettings.class));

		Broadcast broadcast = new Broadcast();
		broadcast.setStreamId("srtStream");
		broadcast.setSrtPassphraseOverride("short");

		Response response = restServiceReal.createBroadcast(broadcast, false);
		assertEquals(Status.BAD_REQUEST.getStatusCode(), response.getStatus());
		assertFalse(((Result) response.getEntity()).isSuccess());
		assertNull(store.get("srtStream"));

		broadcast.setSrtPassphraseOverride("streampassphrase1");
		response = restServiceReal.createBroadcast(broadcast, false);
		assertEquals(Status.OK.getStatusCode(), response.getStatus());
		assertEquals("streampassphrase1", store.get("srtStream").getSrtPassphraseOverride());

		BroadcastUpdate update = new BroadcastUpdate();
		update.setSrtPassphraseOverride("a".repeat(81));
		assertFalse(restServiceReal.updateBroadcast("srtStream", update).isSuccess());
		assertEquals("streampassphrase1", store.get("srtStream").getSrtPassphraseOverride());

		update.setSrtPassphraseOverride("rotatedpassphrase1");
		assertTrue(restServiceReal.updateBroadcast("srtStream", update).isSuccess());
		assertEquals("rotatedpassphrase1", store.get("srtStream").getSrtPassphraseOverride());

		//blank clears the override so the stream falls back to the app setting
		update.setSrtPassphraseOverride("");
		assertTrue(restServiceReal.updateBroadcast("srtStream", update).isSuccess());
		assertEquals("", store.get("srtStream").getSrtPassphraseOverride());
	}

	@Test
	public void testAllInOne() {
		AppSettings settings = mock(AppSettings.class);
		when(settings.getListenerHookURL()).thenReturn(null);
		restServiceReal.setAppSettings(settings);

		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);

		restServiceReal.setScope(scope);

		Broadcast broadcast = new Broadcast(null, "name");
		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);

		ServerSettings serverSettings = Mockito.mock(ServerSettings.class);
		restServiceReal.setServerSettings(serverSettings);

		Broadcast createBroadcast = (Broadcast) restServiceReal.createBroadcast(broadcast, false).getEntity();

		assertNotNull(createBroadcast);
		assertNotNull(createBroadcast.getStreamId());
		assertNotNull(createBroadcast.getName());
		assertNotNull(createBroadcast.getStatus());
		assertNull(createBroadcast.getListenerHookURL());


		broadcast = new Broadcast();
		try {
			broadcast.setStreamId("  12345 ");
		} catch (Exception e) {
			e.printStackTrace();
			fail(e.getMessage());
		}

		createBroadcast = (Broadcast) restServiceReal.createBroadcast(broadcast, false).getEntity();
		assertEquals("12345", createBroadcast.getStreamId());


		try {
			broadcast = Mockito.spy(new Broadcast());
			broadcast.setStreamId("111");
			Mockito.doThrow(NullPointerException.class).when(broadcast).setStreamId(Mockito.anyString());
			Result result = (Result) restServiceReal.createBroadcast(broadcast, false).getEntity();
			assertFalse(result.isSuccess());

		}
		catch (Exception e) {
			fail(e.getMessage());
		}

		Broadcast createBroadcast2 = (Broadcast) restServiceReal.createBroadcast(null, false).getEntity();

		assertNotNull(createBroadcast2);
		assertNotNull(createBroadcast2.getStreamId());
		assertNull(createBroadcast2.getName());
		assertNotNull(createBroadcast2.getStatus());
		assertNull(createBroadcast2.getListenerHookURL());

		Broadcast broadcastTmp = (Broadcast) restServiceReal.getBroadcast(createBroadcast.getStreamId()).getEntity();
		assertNotNull(broadcastTmp);
		assertEquals(createBroadcast.getStatus(), broadcastTmp.getStatus());
		assertNull(broadcastTmp.getListenerHookURL());

		//update status
		BroadcastUpdate broadcastUpdate = new BroadcastUpdate();
		broadcastUpdate.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
		broadcastUpdate.setUpdateTime(System.currentTimeMillis());
		boolean updateStatus = store.updateBroadcastFields(createBroadcast.getStreamId(), broadcastUpdate);
		assertTrue(updateStatus);

		//check status
		broadcastTmp = (Broadcast) restServiceReal.getBroadcast(createBroadcast.getStreamId()).getEntity();
		assertNotNull(broadcastTmp);
		assertEquals(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING, broadcastTmp.getStatus());
		assertNull(broadcastTmp.getListenerHookURL());

		//update status again
		updateStatus = store.updateStatus(createBroadcast.getStreamId(), AntMediaApplicationAdapter.BROADCAST_STATUS_FINISHED);
		assertTrue(updateStatus);

		//check status
		broadcastTmp = (Broadcast) restServiceReal.getBroadcast(createBroadcast.getStreamId()).getEntity();
		assertNotNull(broadcastTmp);
		assertEquals( AntMediaApplicationAdapter.BROADCAST_STATUS_FINISHED, broadcastTmp.getStatus());
		assertNull(broadcastTmp.getListenerHookURL());


		Response response = restServiceReal.getBroadcast("jdkdkdkdk");
		assertNotNull(broadcastTmp);
		assertEquals(Status.NOT_FOUND.getStatusCode() ,response.getStatus());


		broadcastTmp = (Broadcast) restServiceReal.getBroadcast(createBroadcast.getStreamId()).getEntity();
		assertNotNull(broadcastTmp);
		assertEquals(AntMediaApplicationAdapter.BROADCAST_STATUS_FINISHED, broadcastTmp.getStatus());
		assertEquals(broadcastTmp.getStreamId(), createBroadcast.getStreamId());
		assertEquals(broadcastTmp.getName(), createBroadcast.getName());

		//create test broadcast for setting mp4 muxing setting
		Broadcast testBroadcast = (Broadcast) restServiceReal.createBroadcast(new Broadcast("testBroadcast"), false).getEntity();
		assertNotNull(testBroadcast.getStreamId());

		//check null case
		assertFalse(restServiceReal.enableRecordMuxing(null, true,"mp4", 0).isSuccess());

		//check that setting is saved
		assertTrue(restServiceReal.enableRecordMuxing(testBroadcast.getStreamId(), true,"mp4", 0).isSuccess());

		//check that setting is saved correctly
		assertEquals(MuxAdaptor.RECORDING_ENABLED_FOR_STREAM, ((Broadcast)restServiceReal.getBroadcast(testBroadcast.getStreamId()).getEntity()).getMp4Enabled());

	}



	@Test
	public void testEnableMp4Muxing() throws Exception 
	{
		final String scopeValue = "scope";
		final String dbName = "testdb";
		final String broadcastName = "testBroadcast";

		BroadcastRestService restServiceSpy = Mockito.spy(new BroadcastRestService());
		AppSettings settings = mock(AppSettings.class);
		when(settings.getListenerHookURL()).thenReturn(null);
		restServiceSpy.setAppSettings(settings);

		ServerSettings serverSettings = Mockito.mock(ServerSettings.class);
		restServiceSpy.setServerSettings(serverSettings);

		Scope scope = mock(Scope.class);
		when(scope.getName()).thenReturn(scopeValue);

		restServiceSpy.setScope(scope);

		DataStore store = new InMemoryDataStore(dbName);
		restServiceSpy.setDataStore(store);

		AntMediaApplicationAdapter application = mock(AntMediaApplicationAdapter.class);
		Mp4Muxer mockMp4Muxer = Mockito.mock(Mp4Muxer.class);
		HLSMuxer mockHLSMuxer = Mockito.mock(HLSMuxer.class);
		ArrayList<Muxer> mockMuxers = new ArrayList<>();
		mockMuxers.add(mockMp4Muxer);

		doReturn(true).when(restServiceSpy).isInSameNodeInCluster(Mockito.any());

		MuxAdaptor mockMuxAdaptor = Mockito.mock(MuxAdaptor.class);
		when(mockMuxAdaptor.getMuxerList()).thenReturn(mockMuxers);


		when(mockMuxAdaptor.startRecording(RecordType.MP4, 0)).thenReturn(Mockito.mock(Mp4Muxer.class));

		when(mockMuxAdaptor.stopRecording(RecordType.MP4, 0)).thenReturn(Mockito.mock(Mp4Muxer.class));

		ArrayList<MuxAdaptor> mockMuxAdaptors = new ArrayList<>();
		mockMuxAdaptors.add(mockMuxAdaptor);

		when(application.getMuxAdaptors()).thenReturn(mockMuxAdaptors);

		doReturn(application).when(restServiceSpy).getApplication();

		Response response = restServiceSpy.createBroadcast(new Broadcast(broadcastName), false);
		Broadcast testBroadcast = (Broadcast) response.getEntity();
		when(mockMuxAdaptor.getStreamId()).thenReturn(testBroadcast.getStreamId());
		when(application.getMuxAdaptor(testBroadcast.getStreamId())).thenReturn(mockMuxAdaptor);
		assertTrue(restServiceSpy.enableRecordMuxing(testBroadcast.getStreamId(), true,"mp4", 0).isSuccess());

		verify(mockMuxAdaptor,never()).startRecording(RecordType.MP4, 0);

		mockMuxers.clear();
		mockMuxers.add(mockHLSMuxer);

		//disable
		assertTrue(restServiceSpy.enableRecordMuxing(testBroadcast.getStreamId(), false, "mp4", 0).isSuccess());

		BroadcastUpdate broadcastUpdate = new BroadcastUpdate();
		broadcastUpdate.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
		broadcastUpdate.setUpdateTime(System.currentTimeMillis());

		store.updateBroadcastFields(testBroadcast.getStreamId(), broadcastUpdate);

		assertTrue(restServiceSpy.enableRecordMuxing(testBroadcast.getStreamId(), true, "mp4", 0).isSuccess());
		verify(mockMuxAdaptor).startRecording(RecordType.MP4, 0);

		when(mockMuxAdaptor.isAlreadyRecording(RecordType.MP4, 0)).thenReturn(true);
		mockMuxers.add(mockMp4Muxer);

		assertEquals(MuxAdaptor.RECORDING_ENABLED_FOR_STREAM, ((Broadcast)restServiceSpy.getBroadcast(testBroadcast.getStreamId()).getEntity()).getMp4Enabled());
		assertTrue(restServiceSpy.enableRecordMuxing(testBroadcast.getStreamId(), false, "mp4", 0).isSuccess());
		verify(mockMuxAdaptor).stopRecording(RecordType.MP4, 0);
	}

	@Test
	public void testEnableMp4MuxingWithBaseFileName() throws Exception 
	{
		final String scopeValue = "scope";

		BroadcastRestService restServiceSpy = Mockito.spy(new BroadcastRestService());
		AppSettings settings = mock(AppSettings.class);
		when(settings.getListenerHookURL()).thenReturn(null);
		restServiceSpy.setAppSettings(settings);

		ServerSettings serverSettings = Mockito.mock(ServerSettings.class);
		restServiceSpy.setServerSettings(serverSettings);

		Scope scope = mock(Scope.class);
		when(scope.getName()).thenReturn(scopeValue);
		restServiceSpy.setScope(scope);

		DataStore store = new InMemoryDataStore("testdbBaseName");
		restServiceSpy.setDataStore(store);

		AntMediaApplicationAdapter application = mock(AntMediaApplicationAdapter.class);
		MuxAdaptor mockMuxAdaptor = Mockito.mock(MuxAdaptor.class);

		doReturn(true).when(restServiceSpy).isInSameNodeInCluster(Mockito.any());
		doReturn(application).when(restServiceSpy).getApplication();

		Response response = restServiceSpy.createBroadcast(new Broadcast("baseNameTest"), false);
		Broadcast testBroadcast = (Broadcast) response.getEntity();
		when(application.getMuxAdaptor(testBroadcast.getStreamId())).thenReturn(mockMuxAdaptor);
		doReturn(mockMuxAdaptor).when(restServiceSpy).getMuxAdaptor(testBroadcast.getStreamId());

		// make the broadcast active
		testBroadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
		testBroadcast.setUpdateTime(System.currentTimeMillis());

		// expect startRecording with sanitized base file name (extension stripped)
		when(mockMuxAdaptor.startRecording(RecordType.MP4, 0, "My Clip Name"))
				.thenReturn(Mockito.mock(Mp4Muxer.class));

		Result result = restServiceSpy.enableRecordMuxing(testBroadcast.getStreamId(), true, "mp4", 0, "My Clip Name.mp4");
		assertTrue(result.isSuccess());

		verify(mockMuxAdaptor, times(1)).startRecording(RecordType.MP4, 0, "My Clip Name");
		assertEquals(MuxAdaptor.RECORDING_ENABLED_FOR_STREAM, store.get(testBroadcast.getStreamId()).getMp4Enabled());
	}

	@Test
	public void testEnableWebMMuxing() throws Exception 
	{
		final String scopeValue = "scope";

		BroadcastRestService restServiceSpy = Mockito.spy(new BroadcastRestService());
		AppSettings settings = mock(AppSettings.class);
		when(settings.getListenerHookURL()).thenReturn(null);
		restServiceSpy.setAppSettings(settings);

		ServerSettings serverSettings = Mockito.mock(ServerSettings.class);
		restServiceSpy.setServerSettings(serverSettings);

		Scope scope = mock(Scope.class);
		when(scope.getName()).thenReturn(scopeValue);

		restServiceSpy.setScope(scope);

		DataStore store = new InMemoryDataStore("test");
		restServiceSpy.setDataStore(store);

		Response response = restServiceSpy.createBroadcast(new Broadcast("test"), false);
		Broadcast testBroadcast = (Broadcast) response.getEntity();
		testBroadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
		testBroadcast.setUpdateTime(System.currentTimeMillis());
		String streamId = testBroadcast.getStreamId();

		MuxAdaptor mockMuxAdaptor = Mockito.mock(MuxAdaptor.class);
		doReturn(mockMuxAdaptor).when(restServiceSpy).getMuxAdaptor(streamId);
		doReturn(null).when(mockMuxAdaptor).startRecording(RecordType.WEBM, 0);
		when(mockMuxAdaptor.getStreamId()).thenReturn(streamId);

		doReturn(true).when(restServiceSpy).isInSameNodeInCluster(Mockito.any());

		//try to stop recording
		Result result = restServiceSpy.enableRecordMuxing(streamId, false, "webm", 0);
		//it should return false because there is no recording
		assertFalse(result.isSuccess());

		result = restServiceSpy.enableRecordMuxing(streamId, true, "webm", 0);
		assertFalse(result.isSuccess());
		doReturn(Mockito.mock(RecordMuxer.class)).when(mockMuxAdaptor).startRecording(RecordType.WEBM, 0);

		result = restServiceSpy.enableRecordMuxing(streamId, true, "webm", 0);
		assertTrue(result.isSuccess());
		assertNotNull(result.getMessage());
		verify(mockMuxAdaptor, times(2)).startRecording(RecordType.WEBM, 0);
		assertEquals(MuxAdaptor.RECORDING_ENABLED_FOR_STREAM, store.get(streamId).getWebMEnabled());

		//disable
		doReturn(Mockito.mock(RecordMuxer.class)).when(mockMuxAdaptor).stopRecording(RecordType.WEBM, 0);
		doReturn(true).when(restServiceSpy).isAlreadyRecording(streamId, RecordType.WEBM, 0);
		result = restServiceSpy.enableRecordMuxing(streamId, false, "webm", 0);
		assertTrue(result.isSuccess());
		verify(mockMuxAdaptor, times(1)).stopRecording(RecordType.WEBM, 0);
		assertEquals(MuxAdaptor.RECORDING_DISABLED_FOR_STREAM, store.get(streamId).getWebMEnabled());


		store.get(streamId).setWebMEnabled(MuxAdaptor.RECORDING_ENABLED_FOR_STREAM);
		doReturn(null).when(mockMuxAdaptor).stopRecording(RecordType.WEBM, 0);
		result = restServiceSpy.enableRecordMuxing(streamId, false, "webm", 0);
		assertFalse(result.isSuccess());

	}

	@Test
	public void testTokenOperations() {

		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);


		//create token
		Token token = new Token();
		token.setStreamId("1234");
		token.setTokenId("tokenId");
		token.setType(Token.PLAY_TOKEN);

		assertTrue(restServiceReal.getDataStore().saveToken(token));

		//get tokens of stream
		List <Token> tokens = restServiceReal.listTokensV2(token.getStreamId(), 0, 10);

		assertEquals(1, tokens.size());

		//revoke tokens
		restServiceReal.revokeTokensV2(token.getStreamId());

		//get tokens of stream
		tokens = restServiceReal.listTokensV2(token.getStreamId(), 0, 10);

		//it should be zero because all tokens are revoked
		assertEquals(0, tokens.size());


		//define a valid expire date
		long expireDate = Instant.now().getEpochSecond() + 1000;

		//create token again
		token = new Token();
		token.setStreamId("1234");
		token.setTokenId("tokenId");
		token.setType(Token.PLAY_TOKEN);
		token.setExpireDate(expireDate);

		assertTrue(restServiceReal.getDataStore().saveToken(token));

		//validate token
		Result result = restServiceReal.validateTokenV2(token);

		//token should be validated and returned
		assertTrue(result.isSuccess());

		//this should be false, because validated token is deleted after consumed
		result = restServiceReal.validateTokenV2(token);

		assertFalse(result.isSuccess());

	}

	@Test
	public void testSubscriberNone32BitSecret() {
		DataStore store = new MapDBStore(RandomStringUtils.randomAlphanumeric(6) + ".db", vertx);
		restServiceReal.setDataStore(store);

		restServiceReal.setAppSettings(new AppSettings());

		Subscriber subscriber = new Subscriber();
		subscriber.setSubscriberId("timeSubscriber");
		subscriber.setStreamId("stream1");
		subscriber.setType(Subscriber.PLAY_TYPE);
		subscriber.setB32Secret("1234567");

		//it should be false, because b32secret length is not multiple of 8 
		assertFalse(restServiceReal.addSubscriber(subscriber.getStreamId(), subscriber).isSuccess());

		//1 is not b32 character
		//b32 characters -> A–Z, followed by 2–7
		subscriber.setB32Secret("abcdabc1");
		//it returns false because 1 is not b32 character
		assertFalse(restServiceReal.addSubscriber(subscriber.getStreamId(), subscriber).isSuccess());


		subscriber.setB32Secret("abcdabcf");
		assertTrue(restServiceReal.addSubscriber(subscriber.getStreamId(), subscriber).isSuccess());
		Result result = restServiceReal.getTOTP(subscriber.getStreamId(), subscriber.getSubscriberId(), subscriber.getType());
		assertTrue(result.isSuccess());


	}

	@Test
	public void testTimeBasedSubscriberOperations() {

		DataStore store = new MapDBStore(RandomStringUtils.randomAlphanumeric(6) + ".db", vertx);

		AppSettings appSettings = new AppSettings();
		appSettings.setWriteSubscriberEventsToDatastore(true);

		store.setAppSettings(appSettings);

		restServiceReal.setDataStore(store);
		
		restServiceReal.setAppSettings(appSettings);


		//create subscribers
		Subscriber subscriber = new Subscriber();
		subscriber.setSubscriberId("timeSubscriber");
		subscriber.setStreamId("stream1");
		subscriber.setType(Subscriber.PLAY_TYPE);

		Subscriber subscriber2 = new Subscriber();
		subscriber2.setSubscriberId("timeSubscriber2");
		subscriber2.setStreamId("stream1");
		subscriber2.setType(Subscriber.PLAY_TYPE);

		assertTrue(restServiceReal.addSubscriber(subscriber.getStreamId(), subscriber).isSuccess());
		assertTrue(restServiceReal.addSubscriber(subscriber2.getStreamId(), subscriber2).isSuccess());

		//get tokens of stream
		List <Subscriber> subscribers = restServiceReal.listSubscriberV2(subscriber.getStreamId(), 0, 10);

		assertEquals(2, subscribers.size());

		List<ConnectionEvent>  connectionEvents = restServiceReal.getConnectionEvents(subscriber.getStreamId(), 0, 10, null);
		assertEquals(0, connectionEvents.size());

		ConnectionEvent event = new ConnectionEvent();
		event.setEventType(ConnectionEvent.CONNECTED_EVENT);
		event.setType(Subscriber.PLAY_TYPE);

		assertTrue(store.addSubscriberConnectionEvent(subscriber.getStreamId(), subscriber.getSubscriberId(), event));

		connectionEvents = restServiceReal.getConnectionEvents(null, 0, 10, null);
		assertEquals(0, connectionEvents.size());

		connectionEvents = restServiceReal.getConnectionEvents(subscriber.getStreamId(), 0, 10, null);
		assertEquals(1, connectionEvents.size());

		connectionEvents = restServiceReal.getConnectionEvents(subscriber.getStreamId(), 0, 10, subscriber.getSubscriberId());
		assertEquals(1, connectionEvents.size());


		// remove subscriber
		assertTrue(restServiceReal.deleteSubscriber(subscriber.getStreamId(), subscriber.getSubscriberId()).isSuccess());

		subscribers = restServiceReal.listSubscriberV2(subscriber.getStreamId(), 0, 10);

		assertEquals(1, subscribers.size());

		//revoke tokens
		restServiceReal.revokeSubscribers(subscriber.getStreamId());

		// get subscribers
		subscribers = restServiceReal.listSubscriberV2(subscriber.getStreamId(), 0, 10);

		//it should be zero because all tokens are revoked
		assertEquals(0, subscribers.size());

		store.close(true);

	}	

	@Test
	public void testIsMainTrack() {
		DataStore store = Mockito.mock(DataStore.class);
		restServiceReal.setDataStore(store);
		Broadcast broadcast = Mockito.spy(new Broadcast());

		// should return false because stream id is null
		assertFalse(RestServiceBase.isMainTrack(null, store));

		// should return false when broadcast does not exist
		when(store.get("streamId")).thenReturn(null);
		assertFalse(RestServiceBase.isMainTrack("streamId", store));

		// should return false when broadcast is not main track
		when(broadcast.getMainTrackStreamId()).thenReturn("mainTrackStreamId");
		when(store.get("streamId")).thenReturn(broadcast);
		assertFalse(RestServiceBase.isMainTrack("streamId", store));

		// should return true when broadcast is main track
		when(store.hasSubtracks("streamId")).thenReturn(true);
		assertTrue(RestServiceBase.isMainTrack("streamId", store));
	}

	@Test
	public void testStopLiveStream() {
		BroadcastRestService restService = new BroadcastRestService();
		AntMediaApplicationAdapter app = Mockito.spy(new AntMediaApplicationAdapter());

		DataStore ds = Mockito.mock(DataStore.class);
		String streamId = "test-stream";

		IScope scope = mock(IScope.class);
		when(scope.getName()).thenReturn("junit");

		Mockito.doReturn(scope).when(app).getScope();

		IContext context = mock(IContext.class);
		Mockito.doReturn(context).when(scope).getContext();

		Broadcast broadcast = new Broadcast();

		try {
			broadcast.setStreamId(streamId);
		} catch (Exception e) {
			e.printStackTrace();
		}
		broadcast.setType(AntMediaApplicationAdapter.LIVE_STREAM);

		Mockito.doReturn(broadcast).when(ds).get(streamId);

		restService.setDataStore(ds);
		restService.setApplication(app);

		restService.stopStreamingV2(streamId, true);

		Mockito.verify(app, Mockito.times(1)).getBroadcastStream(scope, streamId);
	}

	@Test
	public void testAddIPCameraViaCreateBroadcast() 
	{

		BroadcastRestService restService = Mockito.spy(restServiceReal);

		AntMediaApplicationAdapter adaptor = mock (AntMediaApplicationAdapter.class);
		Mockito.doReturn(adaptor).when(restService).getApplication();
		IScope scope = mock(IScope.class);
		when(scope.getName()).thenReturn("junit");
		Mockito.doReturn(new InMemoryDataStore("testAddIPCamera")).when(restService).getDataStore();

		Mockito.doReturn(scope).when(restService).getScope();

		ApplicationContext appContext = mock(ApplicationContext.class);
		restService.setAppCtx(appContext);
		Mockito.doReturn(new ServerSettings()).when(restService).getServerSettings();
		Mockito.doReturn(new AppSettings()).when(restService).getAppSettings();

		Broadcast broadcast = new Broadcast("testAddIPCamera", "10.2.40.64:8080", "admin", "admin",
				"rtsp://11.2.40.63:8554/live1.sdp", AntMediaApplicationAdapter.STREAM_SOURCE);
		Response createBroadcastResponse = restService.createBroadcast(broadcast, false);
		assertEquals(200, createBroadcastResponse.getStatus());

		broadcast = new Broadcast("testAddIPCamera", null, "admin", "admin",
				null, AntMediaApplicationAdapter.STREAM_SOURCE);

		createBroadcastResponse = restService.createBroadcast(broadcast, false);
		assertEquals(400, createBroadcastResponse.getStatus());

		broadcast = new Broadcast("testAddIPCamera", "10.2.40.64:8080", "admin", "admin",
				"rtsdfdfdfd-invalid-url", AntMediaApplicationAdapter.STREAM_SOURCE);

		createBroadcastResponse = restService.createBroadcast(broadcast, false);
		assertEquals(400, createBroadcastResponse.getStatus());

		createBroadcastResponse = restService.createBroadcast(null, false);
		assertEquals(200, createBroadcastResponse.getStatus());

		broadcast = new Broadcast("testAddIPCamera", "10.2.40.64:8080", "admin", "admin",
				null, AntMediaApplicationAdapter.IP_CAMERA);
		createBroadcastResponse = restService.createBroadcast(null, false);
		assertEquals(200, createBroadcastResponse.getStatus());

		broadcast = new Broadcast("testAddIPCamera", "false_ip_addr", "admin", "admin",
				null, AntMediaApplicationAdapter.IP_CAMERA);
		createBroadcastResponse = restService.createBroadcast(broadcast, false);
		assertEquals(400, createBroadcastResponse.getStatus());

		broadcast = new Broadcast("testAddIPCamera", "10.2.40.64:8080", "admin", "admin",
				"rtsdfdfdfd-invalid-url", AntMediaApplicationAdapter.IP_CAMERA);
		createBroadcastResponse = restService.createBroadcast(broadcast, false);
		assertEquals(200, createBroadcastResponse.getStatus());



	}

	@Test
	public void testAddIPCamera()  {
		Result result = new Result(false);

		Broadcast newCam = new Broadcast("testAddIPCamera", "10.2.40.64:8080", "admin", "admin",
				"rtsp://11.2.40.63:8554/live1.sdp", AntMediaApplicationAdapter.IP_CAMERA);

		BroadcastRestService streamSourceRest = Mockito.spy(restServiceReal);
		AntMediaApplicationAdapter adaptor = Mockito.spy (new AntMediaApplicationAdapter());
		StreamFetcher fetcher = mock (StreamFetcher.class);
		Result connResult = new Result(true);
		connResult.setMessage("rtsp://11.2.40.63:8554/live1.sdp");
		DataStore dataStore = new InMemoryDataStore("db");
		adaptor.setDataStore(dataStore);

		//without this the adapter builds a real StreamFetcherManager, whose context needs a vertx
		StreamFetcherManager fetcherManager = mock(StreamFetcherManager.class);
		PlaylistController playlistController = mock(PlaylistController.class);
		when(fetcherManager.getPlaylistController()).thenReturn(playlistController);
		adaptor.setStreamFetcherManager(fetcherManager);

		Mockito.doReturn(connResult).when(streamSourceRest).connectToCamera(newCam.getIpAddr(), newCam.getUsername(), newCam.getPassword());
		Mockito.doReturn(adaptor).when(streamSourceRest).getApplication();
		Mockito.doReturn(new Result(true)).when(adaptor).startStreaming(newCam);
		Mockito.doReturn(new InMemoryDataStore("testAddIPCamera")).when(streamSourceRest).getDataStore();

		Mockito.doReturn(new ServerSettings()).when(streamSourceRest).getServerSettings();
		Mockito.doReturn(new AppSettings()).when(streamSourceRest).getAppSettings();

		IScope scope = mock(IScope.class);
		when(scope.getName()).thenReturn("junit");

		Mockito.doReturn(scope).when(streamSourceRest).getScope();

		IContext icontext = mock(IContext.class);
		when(icontext.getBean(AppSettings.BEAN_NAME)).thenReturn(new AppSettings());

		Mockito.when(scope.getContext()).thenReturn(icontext);
		adaptor.setScope(scope);



		ApplicationContext appContext = mock(ApplicationContext.class);

		streamSourceRest.setAppCtx(appContext);

		StatsCollector monitorService = spy(StatsCollector.class);

		when(appContext.getBean(IStatsCollector.BEAN_NAME)).thenReturn(monitorService);

		//define CPU load above limit
		int cpuLoad = 90;
		int cpuLimit = 80;


		monitorService.setCpuLimit(cpuLimit);
		monitorService.setCpuLoad(cpuLoad);


		//try to add IP camera
		result = streamSourceRest.addStreamSource(newCam);

		//should be false because load is above limit
		assertFalse(result.isSuccess());


		//should be -3 because it is CPU Load Error Code
		assertEquals(-3, result.getErrorId());

		Result cameraErrorV2 = streamSourceRest.getCameraErrorV2(newCam.getStreamId());
		assertFalse(cameraErrorV2.isSuccess());


		//define CPU load below limit
		int cpuLoad2 = 70;
		int cpuLimit2 = 80;

		when(monitorService.getMemoryLoad()).thenReturn(20);


		monitorService.setCpuLimit(cpuLimit2);
		monitorService.setCpuLoad(cpuLoad2);

		result = streamSourceRest.addStreamSource(newCam);

		//should be true because load is below limit
		assertTrue(result.isSuccess());

		Broadcast noSpecifiedType =  new Broadcast("testAddIPCamera");
		result=streamSourceRest.addStreamSource(noSpecifiedType);
		//should be true since it wouldn't return true because there is no ip camera or stream source defined in the declaration.
		assertFalse(result.isSuccess());
		assertEquals("Auto start query needs an IP camera, stream source, or NDI source.",result.getMessage() );



		cameraErrorV2 = streamSourceRest.getCameraErrorV2("any_stream");
		assertFalse(cameraErrorV2.isSuccess());
		assertEquals("Camera is not found with streamId: any_stream", cameraErrorV2.getMessage());

		//a playlist between two items has no fetcher registered, so it gets its own answer
		when(playlistController.isRunning("any_stream")).thenReturn(true);
		cameraErrorV2 = streamSourceRest.getCameraErrorV2("any_stream");
		assertFalse(cameraErrorV2.isSuccess());
		assertTrue(cameraErrorV2.getMessage().contains("Playlist item is preparing"));

		cameraErrorV2 = streamSourceRest.getCameraErrorV2(null);
		assertFalse(cameraErrorV2.isSuccess());


	}


	@Test
	public void testGetRTSPURLWithAuthEncodesCredentials() {
		class TestRestServiceBase extends RestServiceBase {
			String getRTSPURLWithAuthForTest(String rtspURL, String username, String password) {
				return getRTSPURLWithAuth(rtspURL, username, password);
			}
		}

		TestRestServiceBase restServiceBase = new TestRestServiceBase();

		String rtspURLWithAuth = restServiceBase.getRTSPURLWithAuthForTest("rtsp://192.168.1.10:554/live1.sdp", "admin user", "p@ss:word/one?#");

		assertEquals("rtsp://admin%20user:p%40ss%3Aword%2Fone%3F%23@192.168.1.10:554/live1.sdp", rtspURLWithAuth);
	}

	@Test
	public void testStartStopStreamSource()  {

		//start ONVIF Camera emulator
		CameraEmulator.start();

		//create an IP Camera for emulator
		Broadcast newCam = new Broadcast("startStopIPCamera", "127.0.0.1:8080", "admin", "admin",
				null, AntMediaApplicationAdapter.IP_CAMERA);

		//simulate required operations
		BroadcastRestService streamSourceRest = Mockito.spy(restServiceReal);
		AntMediaApplicationAdapter adaptor = mock (AntMediaApplicationAdapter.class);
		StreamFetcher fetcher = mock (StreamFetcher.class);
		Mockito.doReturn(adaptor).when(streamSourceRest).getApplication();
		Mockito.doReturn(new Result(true)).when(adaptor).startStreaming(newCam);
		Mockito.doReturn(new Result(true)).when(adaptor).stopStreaming(newCam, false, null);
		DataStore dataStore = spy(new InMemoryDataStore("startStopStreamSource"));
		doReturn(dataStore).when(streamSourceRest).getDataStore();

		Mockito.doReturn(new ServerSettings()).when(streamSourceRest).getServerSettings();
		Mockito.doReturn(new AppSettings()).when(streamSourceRest).getAppSettings();

		IScope scope = mock(IScope.class);
		when(scope.getName()).thenReturn("junit");

		Mockito.doReturn(scope).when(streamSourceRest).getScope();

		//add IP Camera first
		assertTrue(streamSourceRest.addIPCamera(newCam).isSuccess());

		//stream URL should be defined after ONVIF operations
		//this assignment also ensures that, connection is successful to IP Camera via rest service using ONVIF operations

		assertEquals("rtsp://admin:admin@127.0.0.1:6554/test.flv", newCam.getStreamUrl());

		//stop request should trigger application adaptor stopStreaming
		assertTrue(streamSourceRest.stopStreamingV2(newCam.getStreamId(), false).isSuccess());

		//reset stream URL and check whether start rest service is able to get stream URL by connecting to camera using ONVIF
		newCam.setStreamUrl(null);


		newCam = streamSourceRest.getDataStore().get(newCam.getStreamId());

		//start again via rest service
		assertTrue(streamSourceRest.startStreamSource(newCam.getStreamId()).isSuccess());
		//stored, because the node that takes the source starts the url of the row, not the one this call found
		verify(dataStore).updateBroadcastFields(eq(newCam.getStreamId()), argThat(update -> "rtsp://admin:admin@127.0.0.1:6554/test.flv".equals(update.getStreamUrl())));
		assertTrue(streamSourceRest.stopStreamingV2(newCam.getStreamId(), false).isSuccess());


		{
			//camera validity check
			Broadcast cast = new Broadcast();
			cast.setIpAddr("ht://124323");
			assertFalse(streamSourceRest.addIPCamera(cast).isSuccess());
		}

		{
			Broadcast streamSource = new Broadcast("---start-stop", "", "", "",
					null, AntMediaApplicationAdapter.STREAM_SOURCE);
			streamSourceRest.getDataStore().save(streamSource);
			Result result = streamSourceRest.startStreamSource(streamSource.getStreamId());
			assertFalse(result.isSuccess());
		}
	}

	@Test
	public void testOnvifPTZ() {

		BroadcastRestService spyService = Mockito.spy(restServiceReal);

		String id = "invalid_?stream_id";
		assertFalse(spyService.moveIPCamera(id, null, null, null, null).isSuccess());
		assertFalse(spyService.moveIPCamera(id, null, null, null, "absolute").isSuccess());
		assertFalse(spyService.moveIPCamera(id, null, null, null, "relative").isSuccess());
		assertFalse(spyService.moveIPCamera(id, null, null, null, "continous").isSuccess());
		assertFalse(spyService.stopMove(id).isSuccess());



		id = "valid_stream_id";
		OnvifCamera onvifCamera = Mockito.mock(OnvifCamera.class);
		AntMediaApplicationAdapter application = Mockito.mock(AntMediaApplicationAdapter.class);
		Mockito.when(application.getOnvifCamera(anyString())).thenReturn(onvifCamera);


		Mockito.doReturn(application).when(spyService).getApplication();

		spyService.moveIPCamera(id, null, null, null, null).isSuccess();
		Mockito.verify(onvifCamera).moveRelative(0, 0, 0);

		spyService.moveIPCamera(id, -0.5f, 0.5f, 0.3f, null).isSuccess();
		Mockito.verify(onvifCamera).moveRelative(-0.5f, 0.5f, 0.3f);
		spyService.moveIPCamera(id, 0.3f, 0.4f, 0.2f, "absolute").isSuccess();
		Mockito.verify(onvifCamera).moveAbsolute(0.3f, 0.4f, 0.2f);
		spyService.moveIPCamera(id, 0.3f, 0.4f, 0.2f, "relative").isSuccess();
		Mockito.verify(onvifCamera).moveRelative(0.3f, 0.4f, 0.2f);
		spyService.moveIPCamera(id, 0.3f, 0.4f, 0.2f, "continuous").isSuccess();
		Mockito.verify(onvifCamera).moveContinous(0.3f, 0.4f, 0.2f);

		spyService.stopMove(id);
		Mockito.verify(onvifCamera).moveStop();


		assertFalse(spyService.moveIPCamera(id, 0.3f, 0.4f, 0.2f, "false_value").isSuccess());



	}

	@Test
	public void testConnectToCamera()  {
		//start ONVIF Camera emulator
		CameraEmulator.start();

		//create a cam broadcast
		Broadcast newCam = new Broadcast("testAddIPCamera", "127.0.0.1:8080", "admin", "admin",
				"rtsp://11.2.40.63:8554/live1.sdp", AntMediaApplicationAdapter.IP_CAMERA);

		//simulate required operations
		BroadcastRestService streamSourceRest = Mockito.spy(restServiceReal);
		AntMediaApplicationAdapter adaptor = mock (AntMediaApplicationAdapter.class);
		StreamFetcher fetcher = mock (StreamFetcher.class);

		Mockito.doReturn(adaptor).when(streamSourceRest).getApplication();
		Mockito.doReturn(new Result(true)).when(adaptor).startStreaming(newCam);
		Mockito.doReturn(new InMemoryDataStore("testConnectToCamera")).when(streamSourceRest).getDataStore();

		//try to connect to camera
		Result result =	streamSourceRest.connectToCamera(newCam.getIpAddr(), newCam.getUsername(), newCam.getPassword());

		//message should be RTSP address because it is reachable
		assertEquals("rtsp://127.0.0.1:6554/test.flv", result.getMessage());

		//set wrong IP Address
		newCam.setIpAddr("127.0.0.11:8080");

		//try to connect to camera
		result = streamSourceRest.connectToCamera(newCam.getIpAddr(), newCam.getUsername(), newCam.getPassword());

		//message should be connection error code (-1) because IP is set
		assertEquals(-1, result.getErrorId());
	}

	@Test
	public void testSearchOnvifDevices()  {

		//start ONVIF Cam emulator
		CameraEmulator.start();

		BroadcastRestService streamSourceRest = Mockito.spy(restServiceReal);

		//start ONVIF discovery
		String result[] = streamSourceRest.searchOnvifDevicesV2();

		//it should not null because discovery is performed
		assertNotNull(result);

		//*****************************************************************************
		//*****************************************************************************
		//          PAY ATTENTION
		//TODO: We should enable below assertion to make sure onvif discovery works 
		//however there is a problem in CI. We need to check it on a linux box later. 
		//assertEquals(1, result.length);
		//*****************************************************************************
		//*****************************************************************************
	}

	@Test
	public void testGetIPArray() {

		BroadcastRestService streamSourceRest = Mockito.spy(restServiceReal);
		String[] ipArray = streamSourceRest.getIPArray(null);
		assertNull(ipArray);
		ipArray = streamSourceRest.getIPArray(new ArrayList<URL>());
		assertNotNull(ipArray);

		try {
			ipArray = streamSourceRest.getIPArray(Arrays.asList(new URL("http://192.168.3.23:8080/onvif/devices")));
			assertEquals(1, ipArray.length);
		} catch (MalformedURLException e) {

			e.printStackTrace();
			fail(e.getMessage());
		}
	}

	@Test
	public void testDeviceDiscovery() {
		ExecutorService executor = Executors.newSingleThreadExecutor();
		int randomPort = (int)(Math.random()*5000) + 1024;
		int result = DeviceDiscovery.tryAddress(null, null, null, null, executor, randomPort, null);
		assertEquals(randomPort, result);

		result = DeviceDiscovery.tryAddress(null, null, null, null, executor, randomPort, null);
		assertEquals(-1, result);

		executor.shutdown();
	}

	@Test
	public void testAddStreamSource()  {

		Result result = new Result(false);

		Broadcast newCam = new Broadcast("testAddStreamSource", "10.2.40.64:8080", "admin", "admin",
				"rtsp://11.2.40.63:8554/live1.sdp", AntMediaApplicationAdapter.STREAM_SOURCE);

		BroadcastRestService streamSourceRest = Mockito.spy(restServiceReal);
		AntMediaApplicationAdapter adaptor = mock (AntMediaApplicationAdapter.class);
		StreamFetcher streamFetcher = mock(StreamFetcher.class);

		Mockito.doReturn(adaptor).when(streamSourceRest).getApplication();
		Mockito.doReturn(new InMemoryDataStore("testAddStreamSource")).when(streamSourceRest).getDataStore();
		Mockito.doReturn(new Result(true)).when(adaptor).startStreaming(Mockito.any());

		Mockito.doReturn(new ServerSettings()).when(streamSourceRest).getServerSettings();
		Mockito.doReturn(new AppSettings()).when(streamSourceRest).getAppSettings();

		IScope scope = mock(IScope.class);
		when(scope.getName()).thenReturn("junit");

		Mockito.doReturn(scope).when(streamSourceRest).getScope();

		ApplicationContext appContext = mock(ApplicationContext.class);

		streamSourceRest.setAppCtx(appContext);

		StatsCollector monitorService = new StatsCollector(); 

		when(appContext.getBean(IStatsCollector.BEAN_NAME)).thenReturn(monitorService);

		//define CPU load below limit
		int cpuLoad2 = 70;
		int cpuLimit2 = 80;

		monitorService.setCpuLoad(cpuLoad2);
		monitorService.setCpuLimit(cpuLimit2);
		monitorService.setMemoryLimit(100);

		result = streamSourceRest.addStreamSource(newCam);

		//should be true, because CPU limit is above load and other parameters defined correctly
		assertTrue(result.isSuccess());


		//Add mp4 file
		Broadcast mp4FileSteramSource = new Broadcast("testAddStreamSource", "10.2.40.64:8080", "admin", "admin",
				"http://11.2.40.63:8554/live1.mp4", AntMediaApplicationAdapter.STREAM_SOURCE);

		result = streamSourceRest.addStreamSource(mp4FileSteramSource);
		assertTrue(result.isSuccess());

		//Because InMemoryDataStore is used, change in the object is reflected here
		assertEquals(AntMediaApplicationAdapter.VOD, mp4FileSteramSource.getType());


	}

	@Test
	public void testUpdateIPCamera() {
		Result result = new Result(false);

		BroadcastRestService streamSourceRest = Mockito.spy(restServiceReal);

		AppSettings settings = mock(AppSettings.class);
		when(settings.getListenerHookURL()).thenReturn(null);
		streamSourceRest.setAppSettings(settings);

		AntMediaApplicationAdapter adaptor = mock (AntMediaApplicationAdapter.class);

		ServerSettings serverSettings = Mockito.mock(ServerSettings.class);
		streamSourceRest.setServerSettings(serverSettings);

		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);

		streamSourceRest.setScope(scope);

		Broadcast streamSource = new Broadcast("testIPcamera", "ipAddr", "username", "password",
				null, AntMediaApplicationAdapter.IP_CAMERA);

		streamSource.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);

		StreamFetcher fetcher = mock(StreamFetcher.class);

		try {
			streamSource.setStreamId("test");
		} catch (Exception e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}

		InMemoryDataStore store = new InMemoryDataStore("test");

		Mockito.doReturn(adaptor).when(streamSourceRest).getApplication();
		Mockito.doReturn(new Result(true)).when(adaptor).startStreaming(streamSource);
		Mockito.doReturn(store).when(streamSourceRest).getDataStore();
		Mockito.doReturn(new Result(true, "rtsp://test")).when(streamSourceRest).connectToCamera(Mockito.any(), Mockito.any(), Mockito.any());

		store.save(streamSource);

		// Check Stream source update working normal.

		Mockito.doReturn(true).when(streamSourceRest).checkStreamUrl(any());

		BroadcastUpdate broadcastUpdate = new BroadcastUpdate();
		broadcastUpdate.setUsername("new_user");
		result = streamSourceRest.updateBroadcast(streamSource.getStreamId(), broadcastUpdate);

		assertEquals(true, result.isSuccess());
		Mockito.verify(streamSourceRest).connectToCamera(Mockito.any(), Mockito.any(), Mockito.any());





		broadcastUpdate = new BroadcastUpdate();
		broadcastUpdate.setStreamId("test");
		broadcastUpdate.setStreamUrl("rtsp://test2");
		broadcastUpdate.setName("testIPcamera");
		broadcastUpdate.setUsername("");
		broadcastUpdate.setPassword("");
		broadcastUpdate.setIpAddr("");

		result = streamSourceRest.updateBroadcast(broadcastUpdate.getStreamId(), broadcastUpdate);

		assertEquals(true, result.isSuccess());
		Mockito.verify(streamSourceRest, Mockito.times(1)).connectToCamera(Mockito.any(), Mockito.any(), Mockito.any());

		Broadcast broadcastInDB = store.get("test");
		assertEquals("rtsp://test2", broadcastInDB.getStreamUrl());


		broadcastUpdate = new BroadcastUpdate();
		broadcastUpdate.setStreamId("test");

		broadcastUpdate.setIpAddr("new ip");
		broadcastUpdate.setUsername("new user");
		broadcastUpdate.setPassword("");
		result = streamSourceRest.updateBroadcast(broadcastUpdate.getStreamId(), broadcastUpdate);

		assertEquals(true, result.isSuccess());
		Mockito.verify(streamSourceRest, Mockito.times(2)).connectToCamera(Mockito.any(), Mockito.any(), Mockito.any());

		broadcastUpdate = new BroadcastUpdate();
		broadcastUpdate.setStreamId("test");
		broadcastUpdate.setIpAddr("");
		broadcastUpdate.setUsername("");
		broadcastUpdate.setPassword("pass");
		result = streamSourceRest.updateBroadcast(broadcastUpdate.getStreamId(), broadcastUpdate);
		assertEquals(true, result.isSuccess());
		Mockito.verify(streamSourceRest, Mockito.times(3)).connectToCamera(Mockito.any(), Mockito.any(), Mockito.any());


	}

	@Test
	public void testUpdateStreamSource() {

		Result result = new Result(false);

		BroadcastRestService streamSourceRest = Mockito.spy(restServiceReal);

		AppSettings settings = mock(AppSettings.class);
		when(settings.getListenerHookURL()).thenReturn(null);
		streamSourceRest.setAppSettings(settings);

		AntMediaApplicationAdapter adaptor = mock (AntMediaApplicationAdapter.class);

		ServerSettings serverSettings = Mockito.mock(ServerSettings.class);
		streamSourceRest.setServerSettings(serverSettings);

		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);

		streamSourceRest.setScope(scope);

		Broadcast streamSource = new Broadcast("testAddStreamSource", null, null, null,
				"rtsp://11.2.40.63:8554/live1.sdp", AntMediaApplicationAdapter.STREAM_SOURCE);

		streamSource.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);

		StreamFetcher fetcher = mock(StreamFetcher.class);

		try {
			streamSource.setStreamId("test");
		} catch (Exception e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}

		InMemoryDataStore store = new InMemoryDataStore("test");

		Mockito.doReturn(adaptor).when(streamSourceRest).getApplication();
		Mockito.doReturn(new Result(true)).when(adaptor).startStreaming(streamSource);
		Mockito.doReturn(store).when(streamSourceRest).getDataStore();

		store.save(streamSource);

		// Check Stream source update working normal.

		Mockito.doReturn(true).when(streamSourceRest).checkStreamUrl(any());

		BroadcastUpdate broadcastUpdate = new BroadcastUpdate();
		broadcastUpdate.setUpdateTime(System.currentTimeMillis());
		result = streamSourceRest.updateBroadcast(streamSource.getStreamId(), broadcastUpdate);

		assertEquals(true, result.isSuccess());

		Awaitility.await().atMost(25*250, TimeUnit.MILLISECONDS)
		.until(() -> streamSourceRest.waitStopStreaming(streamSource));

		// Test line 392 if condition

		Mockito.doReturn(false).when(streamSourceRest).checkStreamUrl(any());
		broadcastUpdate.setStreamUrl("rtsp://11.2.40.63:8554/live1.sdp");
		result = streamSourceRest.updateBroadcast(streamSource.getStreamId(), broadcastUpdate);

		assertEquals(false, result.isSuccess());

		// Test line 392 if condition

		streamSource.setStatus(null);
		broadcastUpdate = new BroadcastUpdate();
		broadcastUpdate.setStatus(null);

		Mockito.doReturn(true).when(streamSourceRest).checkStreamUrl(any());

		result = streamSourceRest.updateBroadcast(streamSource.getStreamId(), broadcastUpdate);

		assertEquals(true, result.isSuccess());

		result = streamSourceRest.updateBroadcast("not_exists" + (int)(Math.random()*10000), broadcastUpdate);

		assertEquals(false, result.isSuccess());


	}


	@Test
	public void testUpdateCamInfo()  {

		Result result = new Result(false);

		Broadcast newCam = new Broadcast("testUpdateCamInfo", "10.2.40.64:8080", "admin", "admin",
				"rtsp://11.2.40.63:8554/live1.sdp", AntMediaApplicationAdapter.IP_CAMERA);


		newCam.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_CREATED);
		try {
			newCam.setStreamId("streamId");
		} catch (Exception e) {
			e.printStackTrace();
		}

		BroadcastRestService streamSourceRest = Mockito.spy(restServiceReal);
		AntMediaApplicationAdapter adaptor = mock (AntMediaApplicationAdapter.class);
		StreamFetcher fetcher = mock (StreamFetcher.class);
		InMemoryDataStore store = new InMemoryDataStore("test");

		Result connResult = new Result(true);
		connResult.setMessage("rtsp://11.2.40.63:8554/live1.sdp");

		Mockito.doReturn(connResult).when(streamSourceRest).connectToCamera(newCam.getIpAddr(), newCam.getUsername(), newCam.getPassword());
		Mockito.doReturn(adaptor).when(streamSourceRest).getApplication();
		Mockito.doReturn(new Result(true)).when(adaptor).startStreaming(newCam);
		Mockito.doReturn(store).when(streamSourceRest).getDataStore();
		StreamFetcherManager sfm = mock (StreamFetcherManager.class);
		Mockito.doReturn(sfm).when(adaptor).getStreamFetcherManager();
		Mockito.doReturn(false).when(sfm).isStreamRunning(any());

		store.save(newCam);

		BroadcastUpdate broadcastUpdate = new BroadcastUpdate();
		broadcastUpdate.setSubFolder("testFolder");

		result = streamSourceRest.updateBroadcast(newCam.getStreamId(), broadcastUpdate);


		Broadcast broadcast = store.get(newCam.getStreamId());
		assertEquals("testFolder", broadcast.getSubFolder());


		assertTrue(result.isSuccess());

	}

	@Test
	public void testAddStreamSourceWithEndPoint()  {

		Result result = new Result(false);
		//When there is no endpoint defined
		Broadcast source = new Broadcast("test_1");
		source.setDescription("");
		source.setIs360(false);
		source.setPublicStream(false);
		source.setStreamUrl("http://test.example.com/test.m3u8");
		source.setType(AntMediaApplicationAdapter.STREAM_SOURCE);

		BroadcastRestService streamSourceRest = Mockito.spy(restServiceReal);
		AntMediaApplicationAdapter adaptor = mock (AntMediaApplicationAdapter.class);

		Mockito.doReturn(adaptor).when(streamSourceRest).getApplication();
		Mockito.doReturn(new InMemoryDataStore("testAddStreamSourceWithEndPoint")).when(streamSourceRest).getDataStore();
		StreamFetcher fetcher = mock (StreamFetcher.class);
		Mockito.when(adaptor.startStreaming(Mockito.any())).thenReturn(new Result(true));
		StreamFetcherManager sfm = mock (StreamFetcherManager.class);
		Mockito.doReturn(sfm).when(adaptor).getStreamFetcherManager();
		Mockito.doReturn(false).when(sfm).isStreamRunning(any());

		Mockito.doReturn(new ServerSettings()).when(streamSourceRest).getServerSettings();
		Mockito.doReturn(new AppSettings()).when(streamSourceRest).getAppSettings();

		IScope scope = mock(IScope.class);
		when(scope.getName()).thenReturn("junit");

		Mockito.doReturn(scope).when(streamSourceRest).getScope();


		ApplicationContext appContext = mock(ApplicationContext.class);

		streamSourceRest.setAppCtx(appContext);

		StatsCollector monitorService = new StatsCollector();

		when(appContext.getBean(IStatsCollector.BEAN_NAME)).thenReturn(monitorService);

		//define CPU load below limit
		int cpuLoad2 = 70;
		int cpuLimit2 = 80;

		monitorService.setCpuLoad(cpuLoad2);
		monitorService.setCpuLimit(cpuLimit2);
		monitorService.setMemoryLimit(100);

		result = streamSourceRest.addStreamSource(source);
		assertNull(source.getEndPointList());

		//When there is an endpoint defined
		Broadcast source2 = new Broadcast("test_2");
		source2.setDescription("");
		source2.setIs360(false);
		source2.setPublicStream(false);
		source2.setType(AntMediaApplicationAdapter.STREAM_SOURCE);
		Endpoint endpoint = new Endpoint();
		endpoint.setEndpointUrl("rtmp://127.0.0.1");

		source2.setEndPointList(Arrays.asList(endpoint));

		result = streamSourceRest.addStreamSource(source2);
		assertEquals(1, source2.getEndPointList().size());

		Broadcast source3 = new Broadcast("test_3");
		source3.setDescription("");
		source3.setIs360(false);
		source3.setPublicStream(false);
		source3.setType(AntMediaApplicationAdapter.STREAM_SOURCE);
		Endpoint endpoint2 = new Endpoint();
		endpoint2.setEndpointUrl("rtmp://127.0.0.1");

		source3.setEndPointList(Arrays.asList(endpoint, endpoint2));

		//When there is two endpoints defined
		result = streamSourceRest.addStreamSource(source3);
		assertEquals(2, source3.getEndPointList().size());


		source.setEndPointList(Arrays.asList(endpoint));
		assertEquals(1, source.getEndPointList().size());
		BroadcastUpdate broadcastUpdate = new BroadcastUpdate();
		broadcastUpdate.setEndPointList(source.getEndPointList());

		//update first source now. At the moment we have endpoint_1
		result = streamSourceRest.updateBroadcast(source.getStreamId(), broadcastUpdate);
		assertEquals(1, source.getEndPointList().size());
	}

	@Test
	public void testAddSubtrack() throws Exception  {
		String mainTrackId = RandomStringUtils.randomAlphanumeric(8);
		String subTrackId = RandomStringUtils.randomAlphanumeric(8);

		Broadcast mainTrack= new Broadcast();
		try {
			mainTrack.setStreamId(mainTrackId);
		} catch (Exception e) {
			e.printStackTrace();
		}

		Broadcast subtrack = new Broadcast();
		try {
			subtrack.setStreamId(subTrackId);
		} catch (Exception e) {
			e.printStackTrace();
		}

		BroadcastRestService broadcastRestService = new BroadcastRestService();
		broadcastRestService.setApplication(Mockito.mock(AntMediaApplicationAdapter.class));
		DataStore datastore = Mockito.spy(new InMemoryDataStore("dummy"));
		datastore.save(mainTrack);
		datastore.save(subtrack);
		broadcastRestService.setDataStore(datastore);

		assertNull(subtrack.getMainTrackStreamId());

		broadcastRestService.addSubTrack(mainTrackId, subTrackId);

		assertEquals(mainTrackId, subtrack.getMainTrackStreamId());

		Result result = broadcastRestService.addSubTrack("trackIdNotExist", "subtrackNotExist");
		assertFalse(result.isSuccess());

		result = broadcastRestService.addSubTrack("trackIdNotExist", subTrackId);
		assertFalse(result.isSuccess());

		Broadcast conferenceRoom = new Broadcast();
		conferenceRoom.setStreamId(mainTrackId);
		assertNotNull(datastore.save(conferenceRoom));

		Mockito.doReturn(false).when(datastore).updateBroadcastFields(Mockito.any(), Mockito.any());
		result = broadcastRestService.addSubTrack(mainTrackId, subTrackId);
		assertFalse(result.isSuccess());


		Mockito.doReturn(true).when(datastore).updateBroadcastFields(Mockito.any(), Mockito.any());
		result = broadcastRestService.addSubTrack(mainTrackId, subTrackId);
		assertTrue(result.isSuccess());

		conferenceRoom = datastore.get(mainTrackId);

	}

	@Test
	public void testAddSubtrackWhenThereIsALimit() throws Exception 
	{
		String mainTrackId = RandomStringUtils.randomAlphanumeric(8);
		String subTrackId = RandomStringUtils.randomAlphanumeric(8);

		BroadcastRestService broadcastRestService = new BroadcastRestService();
		broadcastRestService.setApplication(Mockito.mock(AntMediaApplicationAdapter.class));
		DataStore datastore = Mockito.spy(new InMemoryDataStore("dummy"));

		broadcastRestService.setDataStore(datastore);

		Result result = broadcastRestService.addSubTrack(mainTrackId, subTrackId);
		//it should be false because there is no main track
		assertFalse(result.isSuccess());

		Broadcast mainTrack= new Broadcast();
		mainTrack.setStreamId(mainTrackId);

		datastore.save(mainTrack);

		//it should be false because there is no subtrack
		result = broadcastRestService.addSubTrack(mainTrackId, subTrackId);
		assertFalse(result.isSuccess());

		Broadcast subtrack = new Broadcast();
		subtrack.setStreamId(subTrackId);
		subtrack.setStatus(IAntMediaStreamHandler.BROADCAST_STATUS_BROADCASTING);
		subtrack.setUpdateTime(System.currentTimeMillis());
		datastore.save(subtrack);


		//it should return because mainTrackId and subtrackId exists
		result = broadcastRestService.addSubTrack(mainTrackId, subTrackId);
		assertTrue(result.isSuccess());


		assertEquals(-1, mainTrack.getSubtracksLimit());


		//set a subtrack limit
		mainTrack.setSubtracksLimit(1);

		String subTrackId2 = RandomStringUtils.randomAlphanumeric(8);

		Broadcast subtrack2 = new Broadcast();
		subtrack2.setStreamId(subTrackId2);
		subtrack2.setStatus(IAntMediaStreamHandler.BROADCAST_STATUS_BROADCASTING);
		subtrack2.setUpdateTime(System.currentTimeMillis());
		datastore.save(subtrack2);


		result = broadcastRestService.addSubTrack(mainTrackId, subTrackId2);
		assertFalse(result.isSuccess());

		mainTrack.setSubtracksLimit(2);

		result = broadcastRestService.addSubTrack(mainTrackId, subTrackId2);
		assertTrue(result.isSuccess());


	}

	@Test
	public void testRemoveSubtrack()  
	{
		String mainTrackId = RandomStringUtils.randomAlphanumeric(8);
		String subTrackId = RandomStringUtils.randomAlphanumeric(8);

		Broadcast mainTrack= new Broadcast();
		try 
		{
			mainTrack.setStreamId(mainTrackId);
		} catch (Exception e) {
			e.printStackTrace();
		}

		Broadcast subtrack= new Broadcast();
		try {
			subtrack.setStreamId(subTrackId);
			subtrack.setMainTrackStreamId(mainTrackId);
		} catch (Exception e) {
			e.printStackTrace();
		}

		BroadcastRestService broadcastRestService = new BroadcastRestService();
		broadcastRestService.setApplication(Mockito.mock(AntMediaApplicationAdapter.class));		
		DataStore datastore = Mockito.spy(new MapDBStore("dummy", vertx));
		datastore.save(mainTrack);
		datastore.save(subtrack);
		broadcastRestService.setDataStore(datastore);


		assertEquals(mainTrackId, subtrack.getMainTrackStreamId());

		assertNotNull(subtrack.getMainTrackStreamId());

		Result result = broadcastRestService.removeSubTrack(mainTrackId, subTrackId);
		assertTrue(result.isSuccess());

		subtrack = datastore.get(subTrackId);
		assertEquals("", subtrack.getMainTrackStreamId());


		result = broadcastRestService.removeSubTrack(mainTrackId, "notExistSubTrackId");
		assertFalse(result.isSuccess());

		result = broadcastRestService.removeSubTrack("notExistMainTrackId", subTrackId);
		assertFalse(result.isSuccess());

	}

	@Test
	public void testSeektime() {
		BroadcastRestService broadcastRestService = Mockito.spy(new BroadcastRestService());
		DataStore datastore = Mockito.spy(new InMemoryDataStore("dummy"));

		String mainTrackId = RandomStringUtils.randomAlphanumeric(8);

		Broadcast mainTrack= new Broadcast();
		try 
		{
			mainTrack.setStreamId(mainTrackId);
		} catch (Exception e) {
			e.printStackTrace();
		}

		datastore.save(mainTrack);
		broadcastRestService.setDataStore(datastore);

		AntMediaApplicationAdapter adaptor = mock (AntMediaApplicationAdapter.class);

		Mockito.doReturn(adaptor).when(broadcastRestService).getApplication();
		StreamFetcherManager fetcherManager = Mockito.mock(StreamFetcherManager.class);
		PlaylistController playlistController = mock(PlaylistController.class);
		when(fetcherManager.getPlaylistController()).thenReturn(playlistController);
		Mockito.when(adaptor.getStreamFetcherManager()).thenReturn(fetcherManager);

		Result updateSeekTime = broadcastRestService.updateSeekTime("", 1000);
		assertFalse(updateSeekTime.isSuccess());
		assertEquals("Id field is blank.", updateSeekTime.getMessage());

		updateSeekTime = broadcastRestService.updateSeekTime("streamId", 1000);
		assertFalse(updateSeekTime.isSuccess());
		assertTrue(updateSeekTime.getMessage().contains("Not active stream source"));

		//a playlist between two items has no fetcher registered, so it gets its own answer
		when(playlistController.isRunning("streamId")).thenReturn(true);
		updateSeekTime = broadcastRestService.updateSeekTime("streamId", 1000);
		assertFalse(updateSeekTime.isSuccess());
		assertTrue(updateSeekTime.getMessage().contains("Playlist item is preparing"));

		//a registered fetcher is answered first, whatever the playlist says
		StreamFetcher fetcher =  Mockito.mock(StreamFetcher.class);
		Mockito.when(fetcherManager.getStreamFetcher("streamId")).thenReturn(fetcher);

		updateSeekTime = broadcastRestService.updateSeekTime("streamId", 1000);
		assertTrue(updateSeekTime.isSuccess());
		Mockito.verify(fetcher).seekTime(1000);

	}

	@Test
	public void testGetStreamInfo() {
		BroadcastRestService broadcastRestService = Mockito.spy(new BroadcastRestService());
		DataStore datastore = new RedisStore(redisUri(), "test" + RandomStringUtils.randomNumeric(5));

		broadcastRestService.setDataStore(datastore);
		StreamInfo streamInfo = new StreamInfo(true, 720, 1080, 300, true, 64, 1000, 1000, VideoCodec.H264);
		String streamId = "streamId" + (int)(Math.random()*10000);
		streamInfo.setStreamId(streamId);

		datastore.saveStreamInfo(streamInfo);

		ApplicationContext context = mock(ApplicationContext.class);
		Mockito.doReturn(context).when(broadcastRestService).getAppContext();
		when(context.containsBean(any())).thenReturn(true);

		BasicStreamInfo[] streamInfo2 = broadcastRestService.getStreamInfo(streamId);

		assertEquals(1, streamInfo2.length);
		assertEquals(64, streamInfo2[0].getAudioBitrate());
		assertEquals(300, streamInfo2[0].getVideoBitrate());
		assertEquals(1080, streamInfo2[0].getVideoWidth());
		assertEquals(720, streamInfo2[0].getVideoHeight());
		assertEquals(VideoCodec.H264, streamInfo2[0].getVideoCodec());


		when(context.containsBean(any())).thenReturn(false);
		IWebRTCAdaptor webrtcAdaptor = Mockito.mock(IWebRTCAdaptor.class);
		when(context.getBean(IWebRTCAdaptor.BEAN_NAME)).thenReturn(webrtcAdaptor);
		streamInfo2 = broadcastRestService.getStreamInfo(streamId);
		assertEquals(0, streamInfo2.length);

		Mockito.when(webrtcAdaptor.getStreamInfo(streamId)).thenReturn(Arrays.asList(streamInfo));
		streamInfo2 = broadcastRestService.getStreamInfo(streamId);
		assertEquals(1, streamInfo2.length);
		assertEquals(64, streamInfo2[0].getAudioBitrate());
		assertEquals(300, streamInfo2[0].getVideoBitrate());
		assertEquals(1080, streamInfo2[0].getVideoWidth());
		assertEquals(720, streamInfo2[0].getVideoHeight());
		assertEquals(VideoCodec.H264, streamInfo2[0].getVideoCodec());


		Mockito.when(webrtcAdaptor.getStreamInfo(streamId)).thenReturn(null);
		streamInfo2 = broadcastRestService.getStreamInfo(streamId);
		assertEquals(0, streamInfo2.length);


	}

	@Test
	public void testSendMessage()  {
		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);

		String streamId = "stream1";
		String message = "hi";

		// test the case of data channels not enabled
		AntMediaApplicationAdapter app = new AntMediaApplicationAdapter();
		AntMediaApplicationAdapter appSpy = Mockito.spy(app);

		ApplicationContext context = mock(ApplicationContext.class);

		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);
		restServiceReal.setAppCtx(context);
		restServiceReal.setApplication(appSpy);
		restServiceReal.setScope(scope);

		Result res = restServiceReal.sendMessage(message,streamId);
		assertEquals(false, res.isSuccess());

		// test the case of data channels not enabled
		AntMediaApplicationAdapter app2 = new AntMediaApplicationAdapter();
		AntMediaApplicationAdapter appSpy2 = Mockito.spy(app2);
		Mockito.doReturn(true).when(appSpy2).isDataChannelMessagingSupported();
		restServiceReal.setApplication(appSpy2);

		res = restServiceReal.sendMessage(message,streamId);
		assertEquals(false, res.isSuccess());
		assertEquals("Data channels are not enabled", res.getMessage());

		AntMediaApplicationAdapter app3 = new AntMediaApplicationAdapter();
		AntMediaApplicationAdapter appSpy3 = Mockito.spy(app3);
		Mockito.doReturn(true).when(appSpy3).isDataChannelMessagingSupported();
		Mockito.doReturn(true).when(appSpy3).isDataChannelEnabled();

		restServiceReal.setApplication(appSpy3);

		res = restServiceReal.sendMessage(message,streamId);
		assertEquals(false, res.isSuccess());
		assertEquals("Requested WebRTC stream does not exist", res.getMessage());

		AntMediaApplicationAdapter app4 = new AntMediaApplicationAdapter();
		AntMediaApplicationAdapter appSpy4 = Mockito.spy(app4);
		Mockito.doReturn(true).when(appSpy4).isDataChannelMessagingSupported();
		Mockito.doReturn(true).when(appSpy4).isDataChannelEnabled();
		Mockito.doReturn(true).when(appSpy4).doesWebRTCStreamExist(streamId);

		restServiceReal.setApplication(appSpy4);

		res = restServiceReal.sendMessage(message,streamId);

		// check if returned result is true
		assertEquals(false, res.isSuccess());
		assertEquals("Operation not completed", res.getMessage());

	}



	@Test
	public void testGetCameraProfiles() {
		//start ONVIF Camera emulator
		CameraEmulator.start();

		//create a cam broadcast
		Broadcast newCam = new Broadcast("testAddIPCamera", "127.0.0.1:8080", "admin", "admin",
				"", AntMediaApplicationAdapter.IP_CAMERA);
		try {
			newCam.setStreamId("test");
		} catch (Exception e) {
			e.printStackTrace();
		}

		//simulate required operations
		BroadcastRestService streamSourceRest = Mockito.spy(restServiceReal);
		AntMediaApplicationAdapter adaptor = Mockito.spy (new AntMediaApplicationAdapter());

		InMemoryDataStore datastore = new InMemoryDataStore("testConnectToCamera");

		Mockito.doReturn(adaptor).when(streamSourceRest).getApplication();
		Mockito.doReturn(new Result(true)).when(adaptor).startStreaming(newCam);
		Mockito.doReturn(datastore).when(streamSourceRest).getDataStore();
		Mockito.doReturn(datastore).when(adaptor).getDataStore();


		IScope scope = mock(IScope.class);
		Mockito.doReturn(scope).when(streamSourceRest).getScope();

		Mockito.doReturn(new ServerSettings()).when(streamSourceRest).getServerSettings();
		Mockito.doReturn(new AppSettings()).when(streamSourceRest).getAppSettings();

		//add IP Camera first
		assertTrue(streamSourceRest.addIPCamera(newCam).isSuccess());


		String[] profiles = streamSourceRest.getOnvifDeviceProfiles(newCam.getStreamId());

		assertEquals(2, profiles.length);

		assertNull(streamSourceRest.getOnvifDeviceProfiles("invalid id"));

	}

	@Test
	public void testBlockSubscriber(){
		BroadcastRestService streamSourceRest = Mockito.spy(restServiceReal);
		AntMediaApplicationAdapter adaptor = Mockito.spy (new AntMediaApplicationAdapter());

		InMemoryDataStore datastore = new InMemoryDataStore("testBlockSubscriber");
		String streamId = "testStream";
		String subscriber1Id = "subscriber1";
		Subscriber subscriber1 = new Subscriber();
		subscriber1.setSubscriberId(subscriber1Id);
		subscriber1.setStreamId(streamId);
		datastore.addSubscriber(streamId, subscriber1);

		Mockito.doReturn(datastore).when(streamSourceRest).getDataStore();
		Mockito.doReturn(adaptor).when(streamSourceRest).getApplication();
		Mockito.doReturn(true).when(adaptor).stopPlayingBySubscriberId(subscriber1Id, streamId);

		assertTrue(streamSourceRest.blockSubscriber(streamId, subscriber1Id, 10, Subscriber.PLAY_TYPE).isSuccess());

		Subscriber subscriberFromDB = datastore.getSubscriber(streamId, subscriber1Id);
		assertEquals(Subscriber.PLAY_TYPE, subscriberFromDB.getBlockedType());
		assertTrue(subscriberFromDB.isBlocked(Subscriber.PLAY_TYPE));
		assertTrue((subscriberFromDB.getBlockedUntilUnitTimeStampMs() - System.currentTimeMillis()) <= 10000);
		assertFalse((subscriberFromDB.getBlockedUntilUnitTimeStampMs() - System.currentTimeMillis()) > 10000);

		Mockito.verify(adaptor).stopPlayingBySubscriberId(subscriber1Id, streamId);

		String subscriber2Id = "subscriber2";
		Subscriber subscriber2 = new Subscriber();
		subscriber2.setSubscriberId(subscriber2Id);
		subscriber2.setStreamId(streamId);
		datastore.addSubscriber(streamId, subscriber2);


		assertTrue(streamSourceRest.blockSubscriber(streamId, subscriber2Id, 20, Subscriber.PUBLISH_TYPE).isSuccess());
		subscriberFromDB = datastore.getSubscriber(streamId, subscriber2Id);
		assertEquals(Subscriber.PUBLISH_TYPE, subscriberFromDB.getBlockedType());
		assertTrue(subscriberFromDB.isBlocked(Subscriber.PUBLISH_TYPE));
		assertFalse(subscriberFromDB.isBlocked(Subscriber.PLAY_TYPE));
		assertTrue((subscriberFromDB.getBlockedUntilUnitTimeStampMs() - System.currentTimeMillis()) <= 20000);
		assertFalse((subscriberFromDB.getBlockedUntilUnitTimeStampMs() - System.currentTimeMillis()) > 20000);

		Mockito.verify(adaptor).stopPublishingBySubscriberId(subscriber2Id, streamId);


		String subscriber3Id = "subscriber3";
		Subscriber subscriber3 = new Subscriber();
		subscriber3.setSubscriberId(subscriber3Id);
		subscriber3.setStreamId(streamId);
		datastore.addSubscriber(streamId, subscriber3);

		assertTrue(streamSourceRest.blockSubscriber(streamId, subscriber3Id, 20, Subscriber.PUBLISH_AND_PLAY_TYPE).isSuccess());

		subscriberFromDB = datastore.getSubscriber(streamId, subscriber3Id);
		assertEquals(Subscriber.PUBLISH_AND_PLAY_TYPE, subscriberFromDB.getBlockedType());
		assertTrue(subscriberFromDB.isBlocked(Subscriber.PUBLISH_TYPE));
		assertTrue(subscriberFromDB.isBlocked(Subscriber.PUBLISH_TYPE));
		assertTrue(subscriberFromDB.isBlocked(Subscriber.PUBLISH_AND_PLAY_TYPE));
		assertTrue((subscriberFromDB.getBlockedUntilUnitTimeStampMs() - System.currentTimeMillis()) <= 20000);
		assertFalse((subscriberFromDB.getBlockedUntilUnitTimeStampMs() - System.currentTimeMillis()) > 20000);

		Mockito.verify(adaptor).stopPublishingBySubscriberId(subscriber3Id, streamId);
		Mockito.verify(adaptor).stopPlayingBySubscriberId(subscriber3Id, streamId);

	}

	@Test
	public void testAddID3Tag() {
		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);
		BroadcastRestService restServiceSpy = Mockito.spy(restServiceReal);
		restServiceSpy.setAppSettings(new AppSettings());
		restServiceSpy.getAppSettings().setId3TagEnabled(false);
		String id3Data = "some data";
		doReturn(null).when(restServiceSpy).getMuxAdaptor("nonExistingStreamId");
		MuxAdaptor muxadaptor = mock(MuxAdaptor.class);
		doReturn(muxadaptor).when(restServiceSpy).getMuxAdaptor("existingStreamId");
		when(muxadaptor.addID3Data(id3Data)).thenReturn(true);

		assertFalse(restServiceSpy.addID3Data("existingStreamId", id3Data).isSuccess());
		restServiceSpy.getAppSettings().setId3TagEnabled(true);
		assertTrue(restServiceSpy.addID3Data("existingStreamId", id3Data).isSuccess());

		assertFalse(restServiceSpy.addID3Data("nonExistingStreamId", id3Data).isSuccess());
	}

	@Test
	public void testAddSEIData() {
		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);
		BroadcastRestService restServiceSpy = Mockito.spy(restServiceReal);
		restServiceSpy.setAppSettings(new AppSettings());

		String seiData = "some data";
		doReturn(null).when(restServiceSpy).getMuxAdaptor("nonExistingStreamId");

		MuxAdaptor muxadaptor = mock(MuxAdaptor.class);
		doReturn(muxadaptor).when(restServiceSpy).getMuxAdaptor("existingStreamId");

		when(muxadaptor.addSEIData(seiData)).thenReturn(true);

		assertTrue(restServiceSpy.addSEIData("existingStreamId", seiData).isSuccess());

		assertFalse(restServiceSpy.addSEIData("nonExistingStreamId", seiData).isSuccess());
	}

	@Test
	public void testGetTOTP() {
		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);
		BroadcastRestService restServiceSpy = Mockito.spy(restServiceReal);
		restServiceSpy.setAppSettings(new AppSettings());

		Result result = restServiceSpy.getTOTP(null, null, "play");
		assertFalse(result.isSuccess());


		String subscriberId = "sub1";
		String streamId = "stream1";
		String type = "publish";
		String secret = "secret1";


		result = restServiceSpy.getTOTP(streamId, subscriberId, "play");
		assertFalse(result.isSuccess());

		restServiceSpy.getAppSettings().setTimeTokenSecretForPlay(secret);
		result = restServiceSpy.getTOTP(streamId, subscriberId, "play");
		assertTrue(result.isSuccess());

		String totp = result.getDataId();


		restServiceSpy.getAppSettings().setTimeTokenSecretForPublish(secret);
		result = restServiceSpy.getTOTP(streamId, subscriberId, "publish");
		assertTrue(result.isSuccess());
		String totp2 = result.getDataId();
		//value of TOTP is checked in integration tests in enterprise side

		assertNotEquals(totp, totp2);


		Subscriber subscriber = new Subscriber();
		subscriber.setType(Subscriber.PUBLISH_TYPE);
		subscriber.setStreamId(streamId);
		subscriber.setSubscriberId(subscriberId);


		store.addSubscriber(streamId, subscriber);

		result = restServiceSpy.getTOTP(streamId, subscriberId, "publish");
		assertTrue(result.isSuccess());
		String totp3 = result.getDataId();

		assertEquals(totp2, totp3);


		subscriber.setB32Secret("abcdabcd");
		store.addSubscriber(streamId, subscriber);

		result = restServiceSpy.getTOTP(streamId, subscriberId, "publish");
		assertTrue(result.isSuccess());
		String totp4 = result.getDataId();

		assertNotEquals(totp4, totp3);

	}

	@Test
	public void testCheckURL() {
		assertTrue(restServiceReal.checkStreamUrl("rtsps://something"));
		assertFalse(restServiceReal.checkStreamUrl("dummy://something"));
	}


	@Test
	public void testDeleteBroadcastWithSubtracks() {
		AppSettings settings = new AppSettings();
		String serverName = "fully.qualified.domain.name";
		restServiceReal.setAppSettings(settings);
		ServerSettings serverSettings = mock(ServerSettings.class);
		when(serverSettings.getServerName()).thenReturn(serverName);
		restServiceReal.setServerSettings(serverSettings);

		ApplicationContext context = mock(ApplicationContext.class);
		restServiceReal.setAppCtx(context);
		when(context.containsBean(any())).thenReturn(false);

		DataStore store = Mockito.spy(new InMemoryDataStore("testdb"));
		restServiceReal.setDataStore(store);

		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);
		restServiceReal.setScope(scope);

		AntMediaApplicationAdapter appAdaptor = Mockito.mock(AntMediaApplicationAdapter.class);
		Mockito.when(appAdaptor.stopStreaming(any(), anyBoolean(), any())).thenReturn(new Result(true));

		restServiceReal.setApplication(appAdaptor);

		Broadcast mainTrack = new Broadcast();
		try {
			mainTrack.setStreamId("mainTrack");
		} catch (Exception e) {
			e.printStackTrace();
		}
		mainTrack.setStatus(IAntMediaStreamHandler.BROADCAST_STATUS_BROADCASTING);
		mainTrack.setUpdateTime(System.currentTimeMillis());

		Broadcast subtrack1 = new Broadcast();
		try {
			subtrack1.setStreamId("subtrack1");
		} catch (Exception e) {
			e.printStackTrace();
		}
		subtrack1.setMainTrackStreamId(mainTrack.getStreamId());
		subtrack1.setStatus(IAntMediaStreamHandler.BROADCAST_STATUS_BROADCASTING);
		subtrack1.setUpdateTime(System.currentTimeMillis());


		Broadcast subtrack2 = new Broadcast();
		try {
			subtrack2.setStreamId("subtrack2");
		} catch (Exception e) {
			e.printStackTrace();
		}
		subtrack2.setMainTrackStreamId(mainTrack.getStreamId());
		subtrack2.setStatus(IAntMediaStreamHandler.BROADCAST_STATUS_BROADCASTING);
		subtrack2.setUpdateTime(System.currentTimeMillis());

		Broadcast subtrack3 = new Broadcast();
		try {
			subtrack3.setStreamId("subtrack3");
		} catch (Exception e) {
			e.printStackTrace();
		}
		subtrack3.setMainTrackStreamId(mainTrack.getStreamId());
		subtrack3.setStatus(IAntMediaStreamHandler.BROADCAST_STATUS_FINISHED);
		subtrack3.setUpdateTime(System.currentTimeMillis() - 50000);


		store.save(mainTrack);
		store.save(subtrack1);
		store.save(subtrack2);
		store.save(subtrack3);

		assertNotNull(store.get(mainTrack.getStreamId()));
		assertNotNull(store.get(subtrack1.getStreamId()));
		assertNotNull(store.get(subtrack2.getStreamId()));
		assertNotNull(store.get(subtrack3.getStreamId()));

		Result result = restServiceReal.deleteBroadcast(mainTrack.getStreamId(), true);
		assertTrue(result.isSuccess());

		verify(appAdaptor).stopStreaming(eq(mainTrack), anyBoolean(), any());

		assertNull(store.get(mainTrack.getStreamId()));
		assertNull(store.get(subtrack1.getStreamId()));
		assertNull(store.get(subtrack2.getStreamId()));
		assertNull(store.get(subtrack3.getStreamId()));


		store.save(mainTrack);
		store.save(subtrack1);
		store.save(subtrack2);

		Mockito.doReturn(false).when(store).delete(subtrack1.getStreamId());
		Mockito.doReturn(Arrays.asList(subtrack1)).when(store).getSubtracks(anyString(), anyInt(), anyInt(), anyString());

		result = restServiceReal.deleteBroadcast(mainTrack.getStreamId(), true);
		assertFalse(result.isSuccess());

		assertNull(store.get(mainTrack.getStreamId()));
		assertNotNull(store.get(subtrack1.getStreamId()));

		{
			store.save(mainTrack);
			store.save(subtrack1);

			Mockito.doReturn(false).when(store).delete(subtrack1.getStreamId());
			Mockito.doReturn(null).when(store).get(subtrack1.getStreamId());

			result = restServiceReal.deleteBroadcast(mainTrack.getStreamId(), true);
			//it's true because get returns null -> Mockito.doReturn(null).when(store).get(subtrack1.getStreamId());
			assertTrue(result.isSuccess());

			assertNull(store.get(mainTrack.getStreamId()));

		}

	}
	@Test
	public void testNotifyLiveStreamEndedDelete() throws Exception {
		// if broadcast is streaming and the broadcast object is deleted from the server we should notify liveStreamEnded Webhook

		String streamId = "test";
		restServiceReal = spy(restServiceReal);
		Broadcast broadcast = spy(new Broadcast());
		broadcast.setStreamId(streamId);
		broadcast.setName("name");
		broadcast.setCategory("category");
		broadcast.setMetaData("meta");
		broadcast.setMainTrackStreamId("track");
		Mockito.doReturn(IAntMediaStreamHandler.BROADCAST_STATUS_CREATED).when(broadcast).getStatus();
		DataStore dataStore = mock(DataStore.class);
		doReturn(broadcast).when(dataStore).get(streamId);
		restServiceReal.setDataStore(dataStore);
		restServiceReal.setApplication(mock(AntMediaApplicationAdapter.class));

		restServiceReal.createBroadcast(broadcast,false);
		assertNotNull(restServiceReal.getBroadcast(streamId));
		when(restServiceReal.getApplication().stopStreaming(any(),anyBoolean(),any())).thenReturn(new Result(true));

		restServiceReal.deleteBroadcast(streamId,false);
		verify(restServiceReal.getApplication(),Mockito.times(0)).notifyLiveStreamEnded(broadcast,null);


		Mockito.doReturn(IAntMediaStreamHandler.BROADCAST_STATUS_BROADCASTING).when(broadcast).getStatus();
		restServiceReal.createBroadcast(broadcast,false);

		restServiceReal.deleteBroadcast(streamId,false);
		verify(restServiceReal.getApplication()).notifyLiveStreamEnded(broadcast,null);

		AntMediaApplicationAdapter adapter = spy(new AntMediaApplicationAdapter());
		doReturn("test").when(adapter).getListenerHookURL(any());
		doNothing().when(adapter).notifyHook(anyString(),anyString(),anyString(),anyString(),anyString(),anyString(),anyString(),anyString(),anyString(),any(),any());

		adapter.setVertx(vertx);
		adapter.notifyLiveStreamEnded(broadcast,"test");
		verify(adapter).notifyHook(anyString(),anyString(),anyString(),anyString(),anyString(),anyString(),any(),any(),anyString(),any(),any());
	}
  @Test
	public void validateStreamURL(){
		class TestRestBase extends RestServiceBase {
			public void testValidateStreamUrl() {
				assertTrue(RootRestService.validateStreamURL("srt://127.0.0.1:4200/streamid?LiveApp/stream1"));
				assertTrue(RootRestService.validateStreamURL("rtsp://test.antmedia.io"));
				assertTrue(RootRestService.validateStreamURL("rtmp://test.antmedia.io/LiveApp/test"));
				assertFalse(RootRestService.validateStreamURL("srt:"));
				assertFalse(RootRestService.validateStreamURL("srt"));
				assertFalse(RootRestService.validateStreamURL("test"));
				assertTrue(RootRestService.validateStreamURL("rtmps://test.antmedia.io"));
			}
		}
		TestRestBase testRestBase = new TestRestBase();
		testRestBase.testValidateStreamUrl();
	}
	@Test
	public void testDeleteLocalHLSFiles() throws IOException {
		
		File file = new File("webapps/scope/streams/test.m3u8");
		file.getParentFile().mkdirs();
		if (file.exists()) {
			file.delete();
		}
		restServiceReal.deleteLocalHLSFiles(file);
		
		file.createNewFile();
		restServiceReal.deleteLocalHLSFiles(file);
		
		assertFalse(file.exists());
		
		
		restServiceReal.deleteLocalHLSFiles(file);
	}
	
	@Test
	public void testUploadToS3() {
		StorageClient storageClient = Mockito.mock(StorageClient.class);
		restServiceReal.uploadToS3(true, "streamId_480p", "streamId.mp4", new AppSettings(), storageClient);
		
		ArgumentCaptor<ProgressListener> progressListener = ArgumentCaptor.forClass(ProgressListener.class);
		verify(storageClient, times(1)).save(any(), any(), anyBoolean(), progressListener.capture());
		
		ProgressListener listener = progressListener.getValue();
		
		ProgressEvent progressEvent = new ProgressEvent(ProgressEventType.TRANSFER_COMPLETED_EVENT);
		listener.progressChanged(progressEvent);
		
		verify(storageClient, times(1)).deleteMultipleFiles(any(), any());
		
		
		progressEvent = new ProgressEvent(ProgressEventType.TRANSFER_FAILED_EVENT);
		listener.progressChanged(progressEvent);
		
		progressEvent = new ProgressEvent(ProgressEventType.TRANSFER_STARTED_EVENT);
		listener.progressChanged(progressEvent);
		
		
		restServiceReal.uploadToS3(false, "streamId_480p", "streamId.mp4", new AppSettings(), storageClient);
		verify(storageClient, times(2)).save(any(), any(), anyBoolean(), progressListener.capture());
		listener = progressListener.getValue();
		progressEvent = new ProgressEvent(ProgressEventType.TRANSFER_COMPLETED_EVENT);
		listener.progressChanged(progressEvent);
		
		verify(storageClient, times(1)).deleteMultipleFiles(any(), any());

		
	}
	
	@Test
	public void testConvertHLStoMP4() throws Exception 
	{
		AppSettings settings = new AppSettings();
		String serverName = "fully.qualified.domain.name";
		restServiceReal.setAppSettings(settings);
		ServerSettings serverSettings = mock(ServerSettings.class);
		when(serverSettings.getServerName()).thenReturn(serverName);
		restServiceReal.setServerSettings(serverSettings);

		ApplicationContext context = mock(ApplicationContext.class);
		restServiceReal.setAppCtx(context);
		when(context.containsBean(any())).thenReturn(false);

		DataStore store = Mockito.spy(new InMemoryDataStore("testdb"));
		restServiceReal.setDataStore(store);

		Scope scope = mock(Scope.class);
		String scopeName = "scope";
		when(scope.getName()).thenReturn(scopeName);
		restServiceReal.setScope(scope);

		AntMediaApplicationAdapter appAdaptor = Mockito.mock(AntMediaApplicationAdapter.class);
		Mockito.when(appAdaptor.stopStreaming(any(), anyBoolean(), any())).thenReturn(new Result(true));

		restServiceReal.setApplication(appAdaptor);

		String streamId = null;
		Response response = restServiceReal.convertHLStoMP4(streamId, false, false);
		Result result = (Result) response.getEntity();
		assertFalse(result.isSuccess());
		
		Broadcast broadcast = new Broadcast();
		broadcast.setStreamId("stream1");
		store.save(broadcast);
		
		
		streamId = "stream1";
		response = restServiceReal.convertHLStoMP4(streamId, false, false);
		result = (Result) response.getEntity();
		assertFalse(result.isSuccess());
		
		Broadcast broadcast2 = new Broadcast();
		broadcast2.setStreamId("stream2");
		broadcast2.setSubFolder("subfolder");
		store.save(broadcast2);
		
		streamId = "stream2.m3u8";
		response = restServiceReal.convertHLStoMP4(streamId, false, false);
		result = (Result) response.getEntity();
		assertFalse(result.isSuccess());
		
		File file = new File("src/test/resources/test.m3u8");
		File fileTarget = new File("webapps/scope/streams/test.m3u8");
		Files.copy(file, fileTarget);
		
		file = new File("src/test/resources/test_0p0045.ts");
		fileTarget = new File("webapps/scope/streams/test_0p0045.ts");
		Files.copy(file, fileTarget);
		
		file = new File("src/test/resources/test_0p0046.ts");
		fileTarget = new File("webapps/scope/streams/test_0p0046.ts");
		Files.copy(file, fileTarget);
		
		file = new File("src/test/resources/test_0p0047.ts");
		fileTarget = new File("webapps/scope/streams/test_0p0047.ts");
		Files.copy(file, fileTarget);
		
		file = new File("src/test/resources/test_0p0048.ts");
		fileTarget = new File("webapps/scope/streams/test_0p0048.ts");
		Files.copy(file, fileTarget);
		
		file = new File("src/test/resources/test_0p0049.ts");
		fileTarget = new File("webapps/scope/streams/test_0p0049.ts");
		Files.copy(file, fileTarget);
		
		
		streamId = "test.m3u8";
		
		StorageClient storageClient = Mockito.mock(StorageClient.class);
		when(appAdaptor.getStorageClient()).thenReturn(storageClient);
		
		response = restServiceReal.convertHLStoMP4(streamId, false, false);
		result = (Result) response.getEntity();
		assertTrue(result.isSuccess());
		
		
		response = restServiceReal.convertHLStoMP4(streamId, true, true);
		//cast to File
		File f = (File)response.getEntity();
		
		
	}

	@Test
	public void testAddSubscriberTotpExpiryValidation() {
		DataStore store = new InMemoryDataStore("testdb");
		restServiceReal.setDataStore(store);
		
		AppSettings appSettings = new AppSettings();
		restServiceReal.setAppSettings(appSettings);

		String streamId = "stream1";
		String subscriberId = "subscriber1";

		// Test 1: Valid custom TOTP expiry period within bounds
		Subscriber subscriber1 = new Subscriber();
		subscriber1.setSubscriberId(subscriberId + "_valid");
		subscriber1.setStreamId(streamId);
		subscriber1.setType(Subscriber.PLAY_TYPE);
		// Use reflection to set the value directly to bypass validation in setter
		try {
			java.lang.reflect.Field field = Subscriber.class.getDeclaredField("totpExpiryPeriodSeconds");
			field.setAccessible(true);
			field.set(subscriber1, 60); // Valid value between 10 and 1000
		} catch (Exception e) {
			fail("Failed to set TOTP expiry period via reflection: " + e.getMessage());
		}

		Result result = restServiceReal.addSubscriber(streamId, subscriber1);
		assertTrue(result.isSuccess(), "Should succeed with valid TOTP expiry period");

		// Test 2: Custom TOTP expiry period below minimum (should fail)
		Subscriber subscriber2 = new Subscriber();
		subscriber2.setSubscriberId(subscriberId + "_below_min");
		subscriber2.setStreamId(streamId);
		subscriber2.setType(Subscriber.PLAY_TYPE);
		// Use reflection to set invalid value
		try {
			java.lang.reflect.Field field = Subscriber.class.getDeclaredField("totpExpiryPeriodSeconds");
			field.setAccessible(true);
			field.set(subscriber2, 5); // Below minimum of 10
		} catch (Exception e) {
			fail("Failed to set TOTP expiry period via reflection: " + e.getMessage());
		}

		result = restServiceReal.addSubscriber(streamId, subscriber2);
		assertFalse(result.isSuccess(), "Should fail with TOTP expiry period below minimum");
		assertTrue(result.getMessage().contains("must be between 10"), 
			"Error message should mention minimum value");

		// Test 3: Custom TOTP expiry period above maximum (should fail)
		Subscriber subscriber3 = new Subscriber();
		subscriber3.setSubscriberId(subscriberId + "_above_max");
		subscriber3.setStreamId(streamId);
		subscriber3.setType(Subscriber.PLAY_TYPE);
		// Use reflection to set invalid value
		try {
			java.lang.reflect.Field field = Subscriber.class.getDeclaredField("totpExpiryPeriodSeconds");
			field.setAccessible(true);
			field.set(subscriber3, 1500); // Above maximum of 1000
		} catch (Exception e) {
			fail("Failed to set TOTP expiry period via reflection: " + e.getMessage());
		}

		result = restServiceReal.addSubscriber(streamId, subscriber3);
		assertTrue(result.isSuccess(), "Should pass because TOTP expiry period  is integer max");
		

		// Test 4: No custom TOTP expiry period (should succeed - uses default)
		Subscriber subscriber4 = new Subscriber();
		subscriber4.setSubscriberId(subscriberId + "_no_custom");
		subscriber4.setStreamId(streamId);
		subscriber4.setType(Subscriber.PLAY_TYPE);
		// No custom expiry period set (null) - this is the default

		result = restServiceReal.addSubscriber(streamId, subscriber4);
		assertTrue(result.isSuccess(), "Should succeed without custom TOTP expiry period");

		// Test 5: Edge case - exactly at minimum boundary
		Subscriber subscriber5 = new Subscriber();
		subscriber5.setSubscriberId(subscriberId + "_min_boundary");
		subscriber5.setStreamId(streamId);
		subscriber5.setType(Subscriber.PLAY_TYPE);
		// Use reflection to set boundary value
		try {
			java.lang.reflect.Field field = Subscriber.class.getDeclaredField("totpExpiryPeriodSeconds");
			field.setAccessible(true);
			field.set(subscriber5, 10); // Exactly at minimum
		} catch (Exception e) {
			fail("Failed to set TOTP expiry period via reflection: " + e.getMessage());
		}

		result = restServiceReal.addSubscriber(streamId, subscriber5);
		assertTrue(result.isSuccess(), "Should succeed with TOTP expiry period at minimum boundary");

		// Test 6: Edge case - exactly at maximum boundary
		Subscriber subscriber6 = new Subscriber();
		subscriber6.setSubscriberId(subscriberId + "_max_boundary");
		subscriber6.setStreamId(streamId);
		subscriber6.setType(Subscriber.PLAY_TYPE);
		// Use reflection to set boundary value
		try {
			java.lang.reflect.Field field = Subscriber.class.getDeclaredField("totpExpiryPeriodSeconds");
			field.setAccessible(true);
			field.set(subscriber6, 1000); // Exactly at maximum
		} catch (Exception e) {
			fail("Failed to set TOTP expiry period via reflection: " + e.getMessage());
		}

		result = restServiceReal.addSubscriber(streamId, subscriber6);
		assertTrue(result.isSuccess(), "Should succeed with TOTP expiry period at maximum boundary");

		// Test 7: Zero value (should fail)
		Subscriber subscriber7 = new Subscriber();
		subscriber7.setSubscriberId(subscriberId + "_zero");
		subscriber7.setStreamId(streamId);
		subscriber7.setType(Subscriber.PLAY_TYPE);
		// Use reflection to set invalid value
		try {
			java.lang.reflect.Field field = Subscriber.class.getDeclaredField("totpExpiryPeriodSeconds");
			field.setAccessible(true);
			field.set(subscriber7, 0); // Zero value
		} catch (Exception e) {
			fail("Failed to set TOTP expiry period via reflection: " + e.getMessage());
		}

		result = restServiceReal.addSubscriber(streamId, subscriber7);
		assertFalse(result.isSuccess(), "Should fail with zero TOTP expiry period");
		assertTrue(result.getMessage().contains("must be between 10"), 
			"Error message should mention minimum value");

		// Test 8: Negative value (should fail)
		Subscriber subscriber8 = new Subscriber();
		subscriber8.setSubscriberId(subscriberId + "_negative");
		subscriber8.setStreamId(streamId);
		subscriber8.setType(Subscriber.PLAY_TYPE);
		// Use reflection to set invalid value
		try {
			java.lang.reflect.Field field = Subscriber.class.getDeclaredField("totpExpiryPeriodSeconds");
			field.setAccessible(true);
			field.set(subscriber8, -5); // Negative value
		} catch (Exception e) {
			fail("Failed to set TOTP expiry period via reflection: " + e.getMessage());
		}

		result = restServiceReal.addSubscriber(streamId, subscriber8);
		assertFalse(result.isSuccess(), "Should fail with negative TOTP expiry period");
		assertTrue(result.getMessage().contains("must be between 10"), 
			"Error message should mention minimum value");
	}

}
