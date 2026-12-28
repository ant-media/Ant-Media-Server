package io.antmedia.test.statistic;


import org.junit.jupiter.api.Tag;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.red5.server.api.scope.IScope;

import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.awaitility.Awaitility;
import org.springframework.context.ApplicationContext;

import io.antmedia.datastore.db.DataStoreFactory;
import io.antmedia.AntMediaApplicationAdapter;
import io.antmedia.AppSettings;
import io.antmedia.datastore.db.DataStore;
import io.antmedia.datastore.db.InMemoryDataStore;
import io.antmedia.datastore.db.types.Broadcast;
import io.antmedia.datastore.db.types.BroadcastUpdate;
import io.antmedia.datastore.db.types.ConnectionEvent;
import io.antmedia.datastore.db.types.Subscriber;
import io.antmedia.muxer.IAntMediaStreamHandler;
import io.antmedia.settings.ServerSettings;
import io.antmedia.statistic.HlsViewerStats;
import io.antmedia.statistic.ViewerStats;
import io.vertx.core.Context;
import io.vertx.core.Vertx;


@Tag("fast")
public class HlsViewerStatsTest {
	
	static Vertx vertx;	
	
	
	@BeforeAll
	public static void beforeClass() {
		vertx = io.vertx.core.Vertx.vertx();
	}
	
	@AfterAll
	public static void afterClass() {
		vertx.close();
	}
	
	@Test
	public void testUpdateSubscriberIfRequires() {
		HlsViewerStats viewerStats = new HlsViewerStats();
		
		viewerStats.setVertx(vertx);
		DataStore dataStore = Mockito.spy(new InMemoryDataStore("datastore"));
		viewerStats.setDataStore(dataStore);
		viewerStats.setServerSettings(new ServerSettings());
		
		String streamId = String.valueOf((Math.random() * 999999));

		Broadcast broadcast = new Broadcast();

		try {
			broadcast.setStreamId(streamId);
		} catch (Exception e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}	
		
		String subscriberId = "subscriberId";
		String sessionId = String.valueOf((Math.random() * 999999));
		viewerStats.registerNewViewer(streamId, sessionId, subscriberId);
		Mockito.verify(dataStore, timeout(2000)).addSubscriber(any(), any());
		
		viewerStats.registerNewViewer(streamId, sessionId, subscriberId);
		Mockito.verify(dataStore,  after(2000).times(1)).addSubscriber(any(), any());

		
		
		
	}

	@Test
	public void testHLSViewerCount() {
		HlsViewerStats viewerStats = new HlsViewerStats();
			
		viewerStats.setVertx(vertx);
		DataStore dataStore = new InMemoryDataStore("datastore");
		viewerStats.setDataStore(dataStore);
		
		String streamId = String.valueOf((Math.random() * 999999));

		Broadcast broadcast = new Broadcast();

		try {
			broadcast.setStreamId(streamId);
		} catch (Exception e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}

		for (int i = 0; i < 100; i++) {
			String sessionId = String.valueOf((Math.random() * 999999));
			viewerStats.registerNewViewer(streamId, sessionId, null);
		}

		Awaitility.await().atMost(10, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).until(
				()->viewerStats.getViewerCount(streamId) == 100 );
		
		int viewerCount = viewerStats.getViewerCount(streamId);
		assertEquals(100, viewerCount);

		assertEquals(0, viewerStats.getViewerCount("no_streamid"));

		//Add same session ID
		for (int i = 0; i < 10; i++) {
			String sessionId = "sameSessionID";
			viewerStats.registerNewViewer(streamId, sessionId, null);
		}

		Awaitility.await().atMost(10, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).until(
				()->viewerStats.getViewerCount(streamId) == 101 );

		viewerCount = viewerStats.getViewerCount(streamId);
		assertEquals(101, viewerCount);

	}

	@Test
	public void testViewerCountExcludingEdges() {
		HlsViewerStats viewerStats = spy(new HlsViewerStats());
		viewerStats.setVertx(vertx);
		viewerStats.setDataStore(new InMemoryDataStore("datastore"));

		String streamId = "stream" + ThreadLocalRandom.current().nextInt(999999);
		viewerStats.registerNewViewer(streamId, "player", null);
		viewerStats.registerNewViewer(streamId, "edge", null);
		viewerStats.registerEdgeSession("edge");

		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() -> viewerStats.getTotalViewerCount() == 2);
		assertEquals(1, viewerStats.getTotalViewerCountExcludingEdges());

		// an edge mark expires like a viewer: a later plain session with that id counts again
		doReturn(-1).when(viewerStats).getTimeoutMS();
		viewerStats.updateViewerCountProcess(ViewerStats.HLS_TYPE);
		viewerStats.registerNewViewer(streamId, "edge", null);
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() -> viewerStats.getTotalViewerCountExcludingEdges() == 1);
	}

	@Test
	public void testSubscriberEvents() {
		HlsViewerStats viewerStats = new HlsViewerStats();
		
		viewerStats.setVertx(vertx);

		DataStore dataStore = new InMemoryDataStore("datastore");
		AppSettings appSettings = new AppSettings();
		appSettings.setWriteSubscriberEventsToDatastore(true);
		
		dataStore.setAppSettings(appSettings);

		viewerStats.setDataStore(dataStore);
		
		String streamId = "stream1";
		
		viewerStats.setServerSettings(new ServerSettings());

		
		viewerStats.resetViewerMap(streamId, ViewerStats.HLS_TYPE);
		
		// create a subscriber play
		Subscriber subscriberPlay = new Subscriber();
		subscriberPlay.setStreamId(streamId);
		subscriberPlay.setSubscriberId("subscriber1");
		subscriberPlay.setB32Secret("6qsp6qhndryqs56zjmvs37i6gqtjsdvc");
		subscriberPlay.setType(Subscriber.PLAY_TYPE);
		dataStore.addSubscriber(subscriberPlay.getStreamId(), subscriberPlay);
		
		String sessionId = String.valueOf((Math.random() * 999999));
		// check if viewer is added
		viewerStats.registerNewViewer(streamId, sessionId, subscriberPlay.getSubscriberId());
		Awaitility.await().atMost(15, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).until(
				()-> {
				boolean eventExist = false;
				Subscriber subData = dataStore.getSubscriber(streamId, subscriberPlay.getSubscriberId());
				
				List<ConnectionEvent> events = dataStore.getConnectionEvents(streamId, subscriberPlay.getSubscriberId(), 0, 50);
				
				if(events.size() == 1) {
					ConnectionEvent event2 = events.get(0);
					eventExist = ConnectionEvent.CONNECTED_EVENT == event2.getEventType();
				}

				return subData.isConnected() && subData.getCurrentConcurrentConnections() == 1 && eventExist; }
		);
	
		viewerStats.resetViewerMap(streamId, ViewerStats.HLS_TYPE);
		Map<String, String> map = viewerStats.getSessionId2subscriberId();
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(map::isEmpty);
		
	}
	
	@Test
	public void testMigrateViewerEntry() {
		HlsViewerStats viewerStats = new HlsViewerStats();
		viewerStats.setVertx(vertx);
		viewerStats.setDataStore(new InMemoryDataStore("datastore"));
		viewerStats.setServerSettings(new ServerSettings());

		String streamId = String.valueOf((Math.random() * 999999));
		String subscriberId = "subscriber1";

		viewerStats.registerNewViewer(streamId, "fingerprint", subscriberId);
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(
				() -> viewerStats.getSessionId2subscriberId().containsKey("fingerprint"));

		//same client coming back with its cookie, it must not be counted a second time
		viewerStats.migrateViewerEntry(streamId, "fingerprint", "viewerId");
		viewerStats.registerNewViewer(streamId, "viewerId", subscriberId);
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(
				() -> viewerStats.getSessionId2subscriberId().containsKey("viewerId"));

		assertEquals(1, viewerStats.getViewerCount(streamId));
		assertEquals(1, viewerStats.getIncreaseCounterMap(streamId));
		assertFalse(viewerStats.getSessionId2subscriberId().containsKey("fingerprint"));
	}

	@Test
	public void testResetViewerMapClearsIncreaseCounter() {
		HlsViewerStats viewerStats = new HlsViewerStats();
		viewerStats.setVertx(vertx);
		viewerStats.setDataStore(new InMemoryDataStore("datastore"));
		viewerStats.setServerSettings(new ServerSettings());

		String streamId = String.valueOf((Math.random() * 999999));

		viewerStats.registerNewViewer(streamId, "sessionId", null);
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(
				() -> viewerStats.getIncreaseCounterMap(streamId) == 1);

		//pending increment must not leak into the next session with the same stream id
		viewerStats.resetViewerMap(streamId, ViewerStats.HLS_TYPE);
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(
				() -> viewerStats.getIncreaseCounterMap(streamId) == 0);
	}

	@Test
	public void testLateViewerAfterCloseNotCountedInNextSession() {
		HlsViewerStats viewerStats = new HlsViewerStats();
		viewerStats.setVertx(vertx);
		DataStore dataStore = new InMemoryDataStore("datastore");
		dataStore.setAppSettings(new AppSettings());
		viewerStats.setDataStore(dataStore);

		Broadcast broadcast = new Broadcast();
		broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
		broadcast.setStartTime(System.currentTimeMillis());
		broadcast.setUpdateTime(System.currentTimeMillis());
		String streamId = dataStore.save(broadcast);

		viewerStats.registerNewViewer(streamId, "viewerA", null);
		//the viewer entry is written after the pending counter, so waiting on it covers both
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() -> viewerStats.getViewerCount(streamId) == 1);
		assertEquals(1, viewerStats.getIncreaseCounterMap(streamId));
		viewerStats.updateViewerCountProcess(ViewerStats.HLS_TYPE);
		assertEquals(1, dataStore.get(streamId).getHlsViewerCount());

		//the stream closes
		writeStatus(dataStore, streamId, AntMediaApplicationAdapter.BROADCAST_STATUS_FINISHED, null);
		viewerStats.resetViewerMap(streamId, ViewerStats.HLS_TYPE);
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(
				() -> viewerStats.getViewerCount(streamId) == 0 && viewerStats.getIncreaseCounterMap(streamId) == 0);

		//the old player fetches the leftover playlist after the close
		viewerStats.registerNewViewer(streamId, "viewerA", null);
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() -> viewerStats.getViewerCount(streamId) == 1);
		assertEquals(1, viewerStats.getIncreaseCounterMap(streamId));

		//the stream restarts strictly after the late request
		long lateRequestTime = System.currentTimeMillis();
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() -> System.currentTimeMillis() > lateRequestTime);
		writeStatus(dataStore, streamId, AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING, System.currentTimeMillis());

		//the late viewer belongs to the closed session
		viewerStats.updateViewerCountProcess(ViewerStats.HLS_TYPE);
		assertEquals(0, dataStore.get(streamId).getHlsViewerCount());
		viewerStats.updateViewerCountProcess(ViewerStats.HLS_TYPE);
		assertEquals(0, dataStore.get(streamId).getHlsViewerCount());

		//a viewer of the new session is counted
		viewerStats.registerNewViewer(streamId, "viewerB", null);
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() -> viewerStats.getViewerCount(streamId) == 1);
		viewerStats.updateViewerCountProcess(ViewerStats.HLS_TYPE);
		assertEquals(1, dataStore.get(streamId).getHlsViewerCount());
		assertEquals(0, viewerStats.getIncreaseCounterMap(streamId));
	}

	@Test
	public void testStaleFlushRejectedAfterRestart() {
		HlsViewerStats viewerStats = new HlsViewerStats();
		viewerStats.setVertx(vertx);
		DataStore dataStore = Mockito.spy(new InMemoryDataStore("datastore"));
		dataStore.setAppSettings(new AppSettings());
		viewerStats.setDataStore(dataStore);

		Broadcast broadcast = new Broadcast();
		broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
		broadcast.setStartTime(System.currentTimeMillis() - 5000);
		broadcast.setUpdateTime(System.currentTimeMillis());
		String streamId = dataStore.save(broadcast);

		viewerStats.registerNewViewer(streamId, "v1", null);
		viewerStats.registerNewViewer(streamId, "v2", null);
		viewerStats.registerNewViewer(streamId, "v3", null);
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() -> viewerStats.getViewerCount(streamId) == 3);
		assertEquals(3, viewerStats.getIncreaseCounterMap(streamId));

		//the stream closes and restarts while the first count write is in flight
		AtomicBoolean restarted = new AtomicBoolean();
		doAnswer(invocation -> {
			if (restarted.compareAndSet(false, true)) {
				writeStatus(dataStore, streamId, AntMediaApplicationAdapter.BROADCAST_STATUS_FINISHED, null);
				writeStatus(dataStore, streamId, AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING, System.currentTimeMillis());
			}
			return invocation.callRealMethod();
		}).when(dataStore).updateHLSViewerCount(anyString(), anyInt(), anyLong());

		//the count of the old session must not land on the new one
		viewerStats.updateViewerCountProcess(ViewerStats.HLS_TYPE);
		assertTrue(restarted.get());
		assertEquals(0, dataStore.get(streamId).getHlsViewerCount());
		assertTrue(viewerStats.getIncreaseCounterMap(streamId) >= 0);

		//the reset of the close runs after the update
		viewerStats.resetViewerMap(streamId, ViewerStats.HLS_TYPE);
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() -> viewerStats.getViewerCount(streamId) == 0);
		assertTrue(viewerStats.getIncreaseCounterMap(streamId) >= 0);

		//a viewer of the new session is counted
		viewerStats.registerNewViewer(streamId, "newViewer", null);
		Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() -> viewerStats.getViewerCount(streamId) == 1);
		assertEquals(1, viewerStats.getIncreaseCounterMap(streamId));
		viewerStats.updateViewerCountProcess(ViewerStats.HLS_TYPE);
		assertEquals(1, dataStore.get(streamId).getHlsViewerCount());
		assertEquals(0, viewerStats.getIncreaseCounterMap(streamId));
	}

	@Test
	public void testGetTimeout() {
		AppSettings settings = mock(AppSettings.class);
		when(settings.getHlsTime()).thenReturn("");
		
		int defaultValue = HlsViewerStats.DEFAULT_TIME_PERIOD_FOR_VIEWER_COUNT;
		assertEquals(defaultValue, HlsViewerStats.getTimeoutMSFromSettings(settings, defaultValue, HlsViewerStats.HLS_TYPE));
		
		when(settings.getHlsTime()).thenReturn("2");
		
		assertEquals(20000, HlsViewerStats.getTimeoutMSFromSettings(settings, defaultValue, HlsViewerStats.HLS_TYPE));
		
	}
	
	@Test
	public void testSetApplicationContextSubscribers() {
		ApplicationContext context = mock(ApplicationContext.class);

		try {

			DataStoreFactory dsf = new DataStoreFactory();
			dsf.setDbType("memorydb");
			dsf.setDbName("datastore");
			when(context.getBean(DataStoreFactory.BEAN_NAME)).thenReturn(dsf);

			when(context.containsBean(AppSettings.BEAN_NAME)).thenReturn(true);
			
			when(context.getBean(IAntMediaStreamHandler.VERTX_BEAN_NAME)).thenReturn(vertx);

			AppSettings settings = new AppSettings();

			//set hls time to 1
			settings.setHlsTime("1");
			settings.setWriteSubscriberEventsToDatastore(true);
			
			when(context.getBean(AppSettings.BEAN_NAME)).thenReturn(settings);
			when(context.getBean(ServerSettings.BEAN_NAME)).thenReturn(new ServerSettings());
			AntMediaApplicationAdapter adapter = Mockito.mock(AntMediaApplicationAdapter.class);
			when(context.getBean(AntMediaApplicationAdapter.BEAN_NAME)).thenReturn(adapter);
			
			when(adapter.getScope()).thenReturn(Mockito.mock(IScope.class));
			
			HlsViewerStats viewerStats = Mockito.spy(new HlsViewerStats());
			
			viewerStats.setTimePeriodMS(1000);
			viewerStats.setApplicationContext(context);
			
			Broadcast broadcast = new Broadcast();
			broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
			broadcast.setName("name");
			broadcast.setUpdateTime(System.currentTimeMillis());
			
			doReturn(true).when(viewerStats).isStreaming(Mockito.any());			

			dsf.setWriteStatsToDatastore(true);
			dsf.setApplicationContext(context);
			String streamId = dsf.getDataStore().save(broadcast);

			assertEquals(1000, viewerStats.getTimePeriodMS());
			assertEquals(10000, viewerStats.getTimeoutMS());

			String sessionId = "sessionId" + (int)(Math.random() * 10000);
			
			// create a subscriber play
			Subscriber subscriberPlay = new Subscriber();
			subscriberPlay.setStreamId(streamId);
			subscriberPlay.setSubscriberId("subscriber1");
			subscriberPlay.setB32Secret("6qsp6qhndryqs56zjmvs37i6gqtjsdvc");
			subscriberPlay.setType(Subscriber.PLAY_TYPE);
			dsf.getDataStore().addSubscriber(subscriberPlay.getStreamId(), subscriberPlay);
			
			Subscriber subscriberPlay2 = new Subscriber();
			subscriberPlay2.setStreamId(streamId);
			subscriberPlay2.setSubscriberId("subscriber2");
			subscriberPlay2.setB32Secret("6qsp6qhndryqs56zjmvs37i6gqtjsdvc");
			subscriberPlay2.setType(Subscriber.PLAY_TYPE);
			dsf.getDataStore().addSubscriber(subscriberPlay2.getStreamId(), subscriberPlay2);			
			
			Subscriber subscriberPlay3 = new Subscriber();
			subscriberPlay3.setStreamId(streamId);
			subscriberPlay3.setSubscriberId("subscriber3");
			subscriberPlay3.setB32Secret("6qsp6qhndryqs56zjmvs37i6gqtjsdvc");
			subscriberPlay3.setType(Subscriber.PLAY_TYPE);
			dsf.getDataStore().addSubscriber(subscriberPlay3.getStreamId(), subscriberPlay3);				
			
			
			viewerStats.registerNewViewer(streamId, sessionId, subscriberPlay.getSubscriberId());
			
			Awaitility.await().atMost(10, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).until(
					()->viewerStats.getViewerCount(streamId) == 1 );

			Awaitility.await().atMost(10, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).until(
					()->viewerStats.getIncreaseCounterMap(streamId) == 1 );
			
			Awaitility.await().atMost(10, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).until(
					()->viewerStats.getTotalViewerCount() == 1 );
			
			//Viewer timeout increase
			viewerStats.registerNewViewer(streamId, sessionId, subscriberPlay2.getSubscriberId());
			
			Awaitility.await().atMost(15, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).until(
					()-> {
					boolean eventExist = false;
					Subscriber subData = dsf.getDataStore().getSubscriber(streamId, subscriberPlay.getSubscriberId());
					
					List<ConnectionEvent> events =  dsf.getDataStore().getConnectionEvents(streamId, subscriberPlay.getSubscriberId(), 0, 50);
					
					if(events.size() == 1) {
						ConnectionEvent event = events.get(0);
						eventExist = ConnectionEvent.CONNECTED_EVENT == event.getEventType();
					}

					return subData.isConnected() && subData.getCurrentConcurrentConnections() == 1 && eventExist; 
			});
			
			// Check viewer is online
			Awaitility.await().atMost(20, TimeUnit.SECONDS).until(
					()-> {
						refreshUpdateTime(dsf.getDataStore(), streamId);
						return dsf.getDataStore().get(streamId).getHlsViewerCount() == 1;
					});
			
			// Wait some time for detect disconnect
			Awaitility.await().atMost(20, TimeUnit.SECONDS).until(
					()-> {
						refreshUpdateTime(dsf.getDataStore(), streamId);
						return dsf.getDataStore().get(streamId).getHlsViewerCount() == 0;
					});
			
			assertEquals(0, viewerStats.getViewerCount(streamId));
			assertEquals(0, viewerStats.getIncreaseCounterMap(streamId));
			assertEquals(0, viewerStats.getTotalViewerCount());
			
			// a disconnection event should be added 
			Subscriber subData = dsf.getDataStore().getSubscriber(streamId, subscriberPlay2.getSubscriberId());
			
			List<ConnectionEvent> events =  dsf.getDataStore().getConnectionEvents(streamId, subscriberPlay2.getSubscriberId(), 0, 50);
			
			assertEquals(2, events.size());
			ConnectionEvent eventDis = events.get(1);
			assertTrue(ConnectionEvent.DISCONNECTED_EVENT == eventDis.getEventType());
		
			
			// Broadcast finished test
			broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_FINISHED);
			dsf.getDataStore().save(broadcast);
			doReturn(false).when(viewerStats).isStreaming(Mockito.any());			

			
			Awaitility.await().atMost(20, TimeUnit.SECONDS).until(
					()-> dsf.getDataStore().save(broadcast).equals(streamId));
			
			
			viewerStats.registerNewViewer(streamId, sessionId, subscriberPlay3.getSubscriberId());
			
			Awaitility.await().atMost(20, TimeUnit.SECONDS).until(
					()-> viewerStats.getViewerCount(streamId) == 1);
			
			assertEquals(1, viewerStats.getViewerCount(streamId));
			assertEquals(1, viewerStats.getIncreaseCounterMap(streamId));
			assertEquals(1, viewerStats.getTotalViewerCount());
			
			// Wait some time for detect disconnect
			Awaitility.await().atMost(20, TimeUnit.SECONDS).until(
					()-> dsf.getDataStore().get(streamId).getHlsViewerCount() == 0);
			
			// Check Viewer 
			Awaitility.await().atMost(10, TimeUnit.SECONDS).until(
					()-> viewerStats.getViewerCount(streamId) == 0);
			
			Awaitility.await().atMost(10, TimeUnit.SECONDS).until(
					()-> viewerStats.getIncreaseCounterMap(streamId) == 0);
			
			Awaitility.await().atMost(10, TimeUnit.SECONDS).until(
					()-> viewerStats.getTotalViewerCount() == 0);
			
			Subscriber subData2 = dsf.getDataStore().getSubscriber(streamId, subscriberPlay3.getSubscriberId());
			
			List<ConnectionEvent> events2 =  dsf.getDataStore().getConnectionEvents(streamId, subscriberPlay3.getSubscriberId(), 0, 50);
			
			assertEquals(2, events2.size());
			ConnectionEvent eventDis2 = events.get(1);
			assertTrue(ConnectionEvent.DISCONNECTED_EVENT == eventDis2.getEventType());			
			
		} catch (Exception e) {
			e.printStackTrace();
			fail(e.getMessage());
		}
		
	}	

	@Test
	public void testSetApplicationContext() {
		ApplicationContext context = mock(ApplicationContext.class);

		try {

			DataStoreFactory dsf = new DataStoreFactory();
			dsf.setDbType("memorydb");
			dsf.setDbName("datastore");
			when(context.getBean(DataStoreFactory.BEAN_NAME)).thenReturn(dsf);

			when(context.containsBean(AppSettings.BEAN_NAME)).thenReturn(true);
			
			when(context.getBean(IAntMediaStreamHandler.VERTX_BEAN_NAME)).thenReturn(vertx);

			AppSettings settings = new AppSettings();

			//set hls time to 1
			settings.setHlsTime("1");
			
			when(context.getBean(AppSettings.BEAN_NAME)).thenReturn(settings);
			when(context.getBean(ServerSettings.BEAN_NAME)).thenReturn(new ServerSettings());
			AntMediaApplicationAdapter adapter = Mockito.mock(AntMediaApplicationAdapter.class);
			when(context.getBean(AntMediaApplicationAdapter.BEAN_NAME)).thenReturn(adapter);
			
			when(adapter.getScope()).thenReturn(Mockito.mock(IScope.class));
			
			HlsViewerStats viewerStats = Mockito.spy(new HlsViewerStats());
			
			viewerStats.setTimePeriodMS(1000);
			viewerStats.setApplicationContext(context);
			
			Broadcast broadcast = new Broadcast();
			broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_BROADCASTING);
			broadcast.setName("name");
			broadcast.setUpdateTime(System.currentTimeMillis());
			
			doReturn(true).when(viewerStats).isStreaming(Mockito.any());			

			
			dsf.setWriteStatsToDatastore(true);
			dsf.setApplicationContext(context);
			String streamId = dsf.getDataStore().save(broadcast);

			assertEquals(1000, viewerStats.getTimePeriodMS());
			assertEquals(10000, viewerStats.getTimeoutMS());

			String sessionId = "sessionId" + (int)(Math.random() * 10000);

			viewerStats.registerNewViewer(streamId, sessionId, null);
			
			Awaitility.await().atMost(10, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).until(
					()->viewerStats.getViewerCount(streamId) == 1 );

			Awaitility.await().atMost(10, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).until(
					()->viewerStats.getIncreaseCounterMap(streamId) == 1 );
			
			Awaitility.await().atMost(10, TimeUnit.SECONDS).pollInterval(1, TimeUnit.SECONDS).until(
					()->viewerStats.getTotalViewerCount() == 1 );
			
			//Viewer timeout increase
			viewerStats.registerNewViewer(streamId, sessionId, null);
			
			// Check viewer is online
			Awaitility.await().atMost(20, TimeUnit.SECONDS).until(
					()-> {
						refreshUpdateTime(dsf.getDataStore(), streamId);
						return dsf.getDataStore().get(streamId).getHlsViewerCount() == 1;
					});
			
			// Wait some time for detect disconnect
			Awaitility.await().atMost(20, TimeUnit.SECONDS).until(
					()-> {
						refreshUpdateTime(dsf.getDataStore(), streamId);
						return dsf.getDataStore().get(streamId).getHlsViewerCount() == 0;
					});
			
			assertEquals(0, viewerStats.getViewerCount(streamId));
			assertEquals(0, viewerStats.getIncreaseCounterMap(streamId));
			assertEquals(0, viewerStats.getTotalViewerCount());
			
			// Broadcast finished test
			broadcast.setStatus(AntMediaApplicationAdapter.BROADCAST_STATUS_FINISHED);
			dsf.getDataStore().save(broadcast);
			
			doReturn(false).when(viewerStats).isStreaming(Mockito.any());			

			Awaitility.await().atMost(20, TimeUnit.SECONDS).until(
					()-> dsf.getDataStore().save(broadcast).equals(streamId));
			
			
			viewerStats.registerNewViewer(streamId, sessionId, null);
			
			Awaitility.await().atMost(20, TimeUnit.SECONDS).until(
					()-> viewerStats.getViewerCount(streamId) == 1);
			
			assertEquals(1, viewerStats.getViewerCount(streamId));
			assertEquals(1, viewerStats.getIncreaseCounterMap(streamId));
			assertEquals(1, viewerStats.getTotalViewerCount());
			
			// Wait some time for detect disconnect
			Awaitility.await().atMost(20, TimeUnit.SECONDS).until(
					()-> dsf.getDataStore().get(streamId).getHlsViewerCount() == 0);
			
			// Check Viewer 
			Awaitility.await().atMost(10, TimeUnit.SECONDS).until(
					()-> viewerStats.getViewerCount(streamId) == 0);
			
			Awaitility.await().atMost(10, TimeUnit.SECONDS).until(
					()-> viewerStats.getIncreaseCounterMap(streamId) == 0);
			
			Awaitility.await().atMost(10, TimeUnit.SECONDS).until(
					()-> viewerStats.getTotalViewerCount() == 0);
			
			
		} catch (Exception e) {
			e.printStackTrace();
			fail(e.getMessage());
		}
		
		
	}

	@Test
	public void testPeriodicUpdateRunsOnStatsContext() {
		ApplicationContext context = mock(ApplicationContext.class);
		when(context.getBean(IAntMediaStreamHandler.VERTX_BEAN_NAME)).thenReturn(vertx);
		when(context.getBean(AppSettings.BEAN_NAME)).thenReturn(new AppSettings());
		when(context.getBean(ServerSettings.BEAN_NAME)).thenReturn(new ServerSettings());
		AntMediaApplicationAdapter adapter = mock(AntMediaApplicationAdapter.class);
		when(context.getBean(AntMediaApplicationAdapter.BEAN_NAME)).thenReturn(adapter);
		when(adapter.getScope()).thenReturn(mock(IScope.class));

		DataStore dataStore = Mockito.spy(new InMemoryDataStore("datastore"));
		dataStore.setAppSettings(new AppSettings());
		HlsViewerStats viewerStats = new HlsViewerStats();
		viewerStats.setDataStore(dataStore);
		viewerStats.setApplicationContext(context);

		String streamId = dataStore.save(new Broadcast());
		AtomicReference<Context> registerContext = new AtomicReference<>();
		AtomicReference<Context> updateContext = new AtomicReference<>();
		doAnswer(invocation -> {
			registerContext.set(Vertx.currentContext());
			return invocation.callRealMethod();
		}).when(dataStore).getSubscriber(streamId, "subscriber1");
		doAnswer(invocation -> {
			updateContext.set(Vertx.currentContext());
			return invocation.callRealMethod();
		}).when(dataStore).get(streamId);

		viewerStats.registerNewViewer(streamId, "sessionId", "subscriber1");

		//the update period is 10 seconds
		Awaitility.await().atMost(20, TimeUnit.SECONDS).until(() -> registerContext.get() != null && updateContext.get() != null);
		assertThat(updateContext.get()).isSameAs(registerContext.get());
	}

	// a live publisher keeps updateTime fresh, Broadcast.getStatus() needs it to report broadcasting
	private static void refreshUpdateTime(DataStore dataStore, String streamId) {
		BroadcastUpdate update = new BroadcastUpdate();
		update.setUpdateTime(System.currentTimeMillis());
		dataStore.updateBroadcastFields(streamId, update);
	}

	// what a close (startTime null) or a publish start writes to the datastore
	private static void writeStatus(DataStore dataStore, String streamId, String status, Long startTime) {
		BroadcastUpdate update = new BroadcastUpdate();
		update.setStatus(status);
		update.setStartTime(startTime);
		update.setUpdateTime(System.currentTimeMillis());
		update.setHlsViewerCount(0);
		update.setDashViewerCount(0);
		dataStore.updateBroadcastFields(streamId, update);
	}

}
